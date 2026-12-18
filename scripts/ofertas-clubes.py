#!/usr/bin/env python3
"""Robô de ofertas dos clubes (Clube Carlão + Rede Market Plus, Mercafacil).

Somente leitura: entra com a conta do Felipe (credenciais vindas de variáveis
de ambiente/segredos, nunca do código), lê as ofertas via GraphQL e gera
ofertas-clubes.json no contrato de docs/ofertas-clubes.md. Nunca ativa
oferta, nunca registra senha ou token em log.

Variáveis de ambiente:
  CLUBE_CARLAO_USER / CLUBE_CARLAO_PASS
  REDE_MARKET_PLUS_USER / REDE_MARKET_PLUS_PASS
"""
import json
import os
import sys
import urllib.request
from datetime import datetime, timezone, timedelta

GATEWAY = "https://fed-gateway.mercafacil.com/graphql"
USER_AGENT = "okhttp/4.9.2"  # UA do app; o padrão leva 403 do Cloudflare
SAIDA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "ofertas-clubes.json")

CLUBES = [
    {
        "id": "carlao",
        "nome": "Clube Carlão",
        "accountid": "6aa1974fe25116aeb5fbb702",  # ID público da rede (APK/hotsite)
        "env_user": "CLUBE_CARLAO_USER",
        "env_pass": "CLUBE_CARLAO_PASS",
        "com_ean": True,  # fragmento da build do Carlão traz trigger/target com EAN
        "unidade_erp": "105",  # Loja 02 - Avenida, Parati (filial do Felipe)
    },
    {
        "id": "redemarket",
        "nome": "Rede Market Plus",
        "accountid": "6391d43fcf121d45e309c3fb",  # ID público da rede (APK)
        "env_user": "REDE_MARKET_PLUS_USER",
        "env_pass": "REDE_MARKET_PLUS_PASS",
        "com_ean": False,
        "unidade_erp": "7",  # Rede Market - Patitiba, Parati (filial 07)
    },
]

LOGIN = """
mutation Login($username: String!, $password: String!) {
  login(username: $username, password: $password) { accessToken }
}
"""

FRAGMENTO_BASE = """
fragment AppSaleFragment on AppSale {
  id name price discounted_price discount_percentage cashback_percentage cashback_absolute type take pay image_url sku end_date
}
"""
FRAGMENTO_EAN = """
fragment AppSaleFragment on AppSale {
  id name price discounted_price discount_percentage cashback_percentage cashback_absolute type take pay image_url sku end_date
  trigger_products { sku ean eans }
  target_products { sku ean eans }
}
"""

GET_UNITS = """
query GetUnits {
  units { _id name id_erp address_components { city_name } }
}
"""

APP_SALES = """
query AppSales($page: Int!, $pageSize: Int!, $unit: String,
               $personalized: Boolean, $activatable: Boolean,
               $isFlash: Boolean, $ignoreCache: Boolean,
               $offersScheduleId: ID, $campaignId: ID) {
  appSales(page: $page, pageSize: $pageSize, unit: $unit,
           personalized: $personalized, activatable: $activatable,
           isFlash: $isFlash, ignoreCache: $ignoreCache,
           offersScheduleId: $offersScheduleId, campaignId: $campaignId) {
    records
    page
    appSales { ...AppSaleFragment }
  }
}
"""

# Diagnóstico público (sem login): encarte/banners ativos na unidade.
# Só contagens no log; nunca conteúdo pessoal.
CURRENT_FLYER = """
query CurrentFlyer($unit: String!) {
  currentFlyer(unit: $unit) { _id title flyerPage { image } }
}
"""
CLUB_BANNERS = """
query ClubBanners($unit: String) {
  appBanners(unit: $unit) {
    _id
    action {
      __typename
      ... on ActionViewSales { offersScheduleId }
      ... on ActionViewCampaignSales { campaignId }
    }
  }
}
"""


def graphql(accountid, query, variables, token=None):
    headers = {
        "Content-Type": "application/json",
        "User-Agent": USER_AGENT,
        "accountid": accountid,
    }
    if token:
        headers["authorization"] = "Bearer " + token
    body = json.dumps({"query": query, "variables": variables}).encode()
    req = urllib.request.Request(GATEWAY, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            corpo = resp.read()
    except Exception as exc:  # IncompleteRead traz o corpo parcial
        corpo = getattr(exc, "partial", None)
        if not corpo:
            raise
    payload = json.loads(corpo.decode())
    if payload.get("errors"):
        # Só a mensagem do servidor; nunca variáveis (contêm a senha no login).
        msgs = "; ".join(str(e.get("message", "erro")) for e in payload["errors"])
        raise RuntimeError(msgs)
    return payload["data"]


def numero(valor):
    if valor is None:
        return None
    try:
        return round(float(str(valor).replace(",", ".")), 2)
    except ValueError:
        return None


def ean_de(oferta):
    for campo in ("target_products", "trigger_products"):
        for prod in oferta.get(campo) or []:
            for chave in ("ean", "eans"):
                v = prod.get(chave)
                if isinstance(v, list):
                    v = v[0] if v else None
                if v and str(v).strip().isdigit() and len(str(v).strip()) >= 8:
                    return str(v).strip()
    sku = str(oferta.get("sku") or "").strip()
    if sku.isdigit() and len(sku) in (12, 13, 14):  # sku que já é código de barras
        return sku
    return None


def validade_de(oferta):
    bruto = str(oferta.get("end_date") or "").strip()
    if len(bruto) >= 10 and bruto[4] == "-" and bruto[7] == "-":
        return bruto[:10]
    return None


def listar_unidades(clube, token):
    """AppSales exige a unidade (loja): sem ela o servidor responde
    "Invalid unit". GetUnits lista as lojas da rede; preferimos a filial
    do Felipe (id_erp), depois qualquer loja de Paraty, depois a primeira.
    """
    dados = graphql(clube["accountid"], GET_UNITS, {}, token=token)
    unidades = [u for u in (dados.get("units") or []) if u.get("_id")]
    # fora lojas de teste/e-commerce duplicadas
    unidades = [u for u in unidades
                if str(u.get("id_erp") or "").isdigit()
                and str(u.get("name") or "").strip().lower() != "testes"] or unidades
    if not unidades:
        raise RuntimeError("nenhuma unidade retornada por GetUnits")
    for u in unidades:
        if str(u.get("id_erp")) == clube.get("unidade_erp"):
            escolhida = u
            break
    else:
        escolhida = next(
            (u for u in unidades
             if "parat" in str((u.get("address_components") or {}).get("city_name") or "").lower()),
            unidades[0])
    print(f"{clube['nome']}: unidade {escolhida.get('name', '').strip()}")
    # preferida primeiro; as demais servem de varredura se ela voltar 0
    # (a loja selecionada no app do Felipe pode ser outra).
    return [escolhida] + [u for u in unidades if u["_id"] != escolhida["_id"]]


def ids_de_banners(clube, campo):
    """IDs de agenda/campanha dos banners públicos (sem login, sem unit:
    com unit a lista pública volta vazia). Só os IDs, nada pessoal."""
    try:
        dados = graphql(clube["accountid"], CLUB_BANNERS, {"unit": None})
    except Exception as exc:
        print(f"{clube['nome']}: banners falharam ({exc})", file=sys.stderr)
        return []
    ids = []
    for b in dados.get("appBanners") or []:
        ident = (b.get("action") or {}).get(campo)
        if ident and ident not in ids:
            ids.append(ident)
    print(f"{clube['nome']}: banners com {campo}: {len(ids)}")
    return ids


def ler_ofertas(clube):
    usuario = os.environ.get(clube["env_user"], "").strip()
    # strip também na senha: segredo colado com espaço/quebra no fim
    # (comum ao copiar no celular) gerava "Invalid password" no Plus,
    # enquanto no app a mesma senha entrava.
    senha = os.environ.get(clube["env_pass"], "").strip()
    if not usuario or not senha:
        raise RuntimeError(f"segredos {clube['env_user']}/{clube['env_pass']} não definidos")
    dados = graphql(clube["accountid"], LOGIN, {"username": usuario, "password": senha})
    token = dados["login"]["accessToken"]
    unidades = listar_unidades(clube, token)
    unidade = str(unidades[0]["id_erp"])  # unit espera id_erp, nao _id (com _id volta 0 silencioso)
    fragmento = FRAGMENTO_EAN if clube["com_ean"] else FRAGMENTO_BASE
    ofertas, vistos = [], set()

    def coletar(rotulo, personalized, activatable,
                offers_schedule_id=None, campaign_id=None,
                unidade_alvo=None, is_flash=None, ignore_cache=None):
        """Uma variante de filtro do AppSales; loga só a contagem.

        O app separa ofertas gerais (personalized=false) das
        personalizadas (personalized=true) — omitir o parâmetro pode
        filtrar tudo se o padrão do servidor for personalizadas.
        """
        pagina, tamanho, achadas = 1, 50, 0
        while pagina <= 20:  # teto de segurança: 1000 ofertas/variante
            dados = graphql(
                clube["accountid"], APP_SALES + fragmento,
                {"page": pagina, "pageSize": tamanho,
                 "unit": unidade if unidade_alvo is None else unidade_alvo,
                 "personalized": personalized, "activatable": activatable,
                 "isFlash": is_flash, "ignoreCache": ignore_cache,
                 "offersScheduleId": offers_schedule_id,
                 "campaignId": campaign_id},
                token=token,
            )
            bloco = dados.get("appSales") or {}
            lote = bloco.get("appSales") or []
            for o in lote:
                nome = str(o.get("name") or "").strip()
                if not nome:
                    continue
                chave = (str(o.get("sku") or ""), nome.lower())
                if chave in vistos:
                    continue
                vistos.add(chave)
                achadas += 1
                ofertas.append({
                    "nome": nome,
                    "preco": numero(o.get("price")),
                    "precoClube": numero(o.get("discounted_price")),
                    # Ofertas de cashback/leve-pague vêm sem preço de clube
                    # (Stella/Spaten/Brahma 18/12): sem estes campos o cartão
                    # ficava só com nome e validade.
                    "cashbackPercentual": numero(o.get("cashback_percentage")),
                    "cashbackValor": numero(o.get("cashback_absolute")),
                    "descontoPercentual": numero(o.get("discount_percentage")),
                    "tipo": o.get("type") or None,
                    "leve": o.get("take"),
                    "pague": o.get("pay"),
                    "fotoUrl": o.get("image_url") or None,
                    "ean": ean_de(o),
                    "validade": validade_de(o),
                })
            total = bloco.get("records") or 0
            if not lote or pagina * tamanho >= total:
                break
            pagina += 1
        print(f"{clube['nome']}: AppSales {rotulo} -> {achadas} novas "
              f"(total {len(ofertas)})")
        return achadas

    coletar("gerais (personalized=false)", False, None)
    coletar("personalizadas (personalized=true)", True, None)
    if not ofertas:
        # Banners públicos apontam campanhas/agendas de ofertas; no app,
        # tocar no banner lista as ofertas com offersScheduleId/campaignId.
        for rotulo, campo in (("agenda do banner", "offersScheduleId"),
                              ("campanha do banner", "campaignId")):
            for ident in ids_de_banners(clube, campo):
                if campo == "offersScheduleId":
                    coletar(rotulo, False, None, offers_schedule_id=ident)
                else:
                    coletar(rotulo, False, None, campaign_id=ident)
    if not ofertas:
        # Último recurso: talvez o padrão exija activatable explícito.
        coletar("gerais ativáveis (activatable=true)", False, True)
        coletar("gerais não-ativáveis (activatable=false)", False, False)
        coletar("sem filtro personalized", None, None)
    if not ofertas:
        # Varredura: sem unidade, flash/cache e todas as lojas da rede
        # (só nome da loja + contagem no log). A loja do app pode ser
        # outra; se alguma tiver oferta, coletamos dela.
        for rotulo, kw in (("sem unidade", {"unidade_alvo": None}),
                           ("isFlash=false", {"is_flash": False}),
                           ("isFlash=true", {"is_flash": True}),
                           ("ignoreCache", {"ignore_cache": True})):
            try:
                if rotulo == "sem unidade":
                    coletar(rotulo, False, None, unidade_alvo="")
                else:
                    coletar(rotulo, False, None, **kw)
            except Exception as exc:
                print(f"{clube['nome']}: {rotulo} falhou ({exc})")
            if ofertas:
                break
    if not ofertas:
        for u in unidades[1:]:
            nome_loja = str(u.get("name") or "").strip()
            try:
                achadas = coletar(f"loja {nome_loja}", False, None,
                                  unidade_alvo=str(u["id_erp"]))
                if not achadas:
                    coletar(f"loja {nome_loja} personalizadas", True, None,
                            unidade_alvo=str(u["id_erp"]))
            except Exception as exc:
                print(f"{clube['nome']}: loja {nome_loja} falhou ({exc})")
            if ofertas:
                break
    if not ofertas:
        diagnostico_publico(clube, unidade)
    return ofertas


def diagnostico_publico(clube, unidade):
    """Sem ofertas: encarte/banners ativos ajudam a separar 'clube sem
    oferta hoje' de 'filtro errado'. Consultas públicas, só contagens."""
    try:
        dados = graphql(clube["accountid"], CURRENT_FLYER, {"unit": unidade})
        encartes = dados.get("currentFlyer") or []
        if isinstance(encartes, dict):
            encartes = [encartes]
        paginas = sum(len(e.get("flyerPage") or []) for e in encartes)
        print(f"{clube['nome']}: CurrentFlyer -> {len(encartes)} encarte(s), "
              f"{paginas} página(s)")
    except Exception as exc:
        print(f"{clube['nome']}: CurrentFlyer falhou ({exc})", file=sys.stderr)
    try:
        dados = graphql(clube["accountid"], CLUB_BANNERS, {"unit": None})
        banners = dados.get("appBanners") or []
        tipos = {}
        for b in banners:
            tipo = str((b.get("action") or {}).get("__typename") or "?")
            tipos[tipo] = tipos.get(tipo, 0) + 1
        print(f"{clube['nome']}: ClubBanners -> {len(banners)} banner(s) {tipos}")
    except Exception as exc:
        print(f"{clube['nome']}: ClubBanners falhou ({exc})", file=sys.stderr)


def main():
    anterior = {}
    try:
        with open(SAIDA, encoding="utf-8") as f:
            anterior = {c["id"]: c for c in json.load(f).get("clubes", [])}
    except Exception:
        pass

    clubes, sucesso = [], 0
    for clube in CLUBES:
        try:
            ofertas = ler_ofertas(clube)
            sucesso += 1
            print(f"{clube['nome']}: {len(ofertas)} ofertas")
            clubes.append({"id": clube["id"], "nome": clube["nome"], "ofertas": ofertas})
        except Exception as exc:  # mantém a lista anterior desse clube
            print(f"{clube['nome']}: FALHA ({exc}); mantendo lista anterior", file=sys.stderr)
            clubes.append(anterior.get(
                clube["id"], {"id": clube["id"], "nome": clube["nome"], "ofertas": []}))

    if sucesso == 0:
        print("Nenhum clube lido; ofertas-clubes.json não foi alterado.", file=sys.stderr)
        return 1

    agora = datetime.now(timezone(timedelta(hours=-3))).isoformat(timespec="seconds")
    novo = {"atualizadoEm": agora, "clubes": clubes}
    with open(SAIDA, "w", encoding="utf-8") as f:
        json.dump(novo, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"ofertas-clubes.json gerado em {agora}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
