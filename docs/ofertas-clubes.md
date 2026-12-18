# Ofertas dos clubes — contrato do JSON

A tela **Ofertas dos clubes** do ComparaPreco (v2.40+) baixa um único arquivo:

```
https://raw.githubusercontent.com/badalipe/ComparaPreco-projeto/main/ofertas-clubes.json
```

Quem escreve esse arquivo é um robô **fora** do aplicativo: ele entra no
Clube Carlão e no Rede Market Plus (plataforma Mercafacil) com a conta do
Felipe guardada num cofre de segredos, **somente leitura** (nunca ativa
oferta), e publica a lista pronta. O aplicativo não tem login de clube,
nenhuma credencial de clube vai dentro do APK e nenhum usuário precisa de
conta nos clubes. Atualizar a lista é só republicar o JSON — nenhum APK
novo é necessário para os dados aparecerem.

## Formato

```json
{
  "atualizadoEm": "2026-12-15T12:00:00-03:00",
  "clubes": [
    {
      "id": "carlao",
      "nome": "Clube Carlão",
      "ofertas": [
        {
          "nome": "Leite Integral 1L",
          "preco": 7.99,
          "precoClube": 6.99,
          "fotoUrl": "https://new-cdn.mercafacil.com/.../foto.jpg",
          "ean": "7891234567890",
          "validade": "2026-12-17"
        }
      ]
    },
    {
      "id": "redemarket",
      "nome": "Rede Market Plus",
      "ofertas": []
    }
  ]
}
```

## Regras

- `atualizadoEm`: ISO 8601 com fuso, ou `null` enquanto nada foi publicado.
- `clubes[].id`: `"carlao"` ou `"redemarket"` (fixos). `nome` é o rótulo
  exibido; se faltar, o app usa o nome padrão do `id`.
- `ofertas[].nome`: obrigatório; oferta sem nome é ignorada pelo app.
- `preco` e `precoClube`: números em reais (ex.: `7.99`), ou `null`/ausente
  quando desconhecido. O app mostra o preço cheio riscado quando há
  `precoClube`, e o preço de clube em destaque.
- `cashbackPercentual`/`cashbackValor`/`descontoPercentual`: números ou
  `null`. Ofertas de cashback vêm sem `precoClube` (e às vezes sem `preco`);
  o app mostra "X% de cashback no clube". `leve`/`pague`: inteiros ou
  `null` (leve/pague). `tipo`: texto do servidor ou `null`.
- `fotoUrl`: URL pública da foto, ou `null`/ausente (o app mostra o
  placeholder).
- `ean`: código de barras como texto, ou `null`/ausente. Com EAN, tocar na
  oferta abre a comparação normal dos dois mercados para esse produto.
- `validade`: data ISO `AAAA-MM-DD` (aceita também data-hora ISO completa),
  ou `null`/ausente. O app mostra "Válido até dd/MM".
- Clube sem ofertas: manter o clube com `"ofertas": []`. Se nenhum clube
  tiver oferta, a tela mostra o estado "em breve / sem ofertas no momento".
- O app guarda a última cópia boa no aparelho e a usa quando está sem rede.
