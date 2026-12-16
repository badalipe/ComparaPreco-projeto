package com.quickprice.app

import android.content.Context

/**
 * Memória de falhas de imagem (correção 5 da análise do APK V18).
 *
 * Problema: quando OpenFoodFacts + BeepScan não achavam foto, nada era
 * gravado. Na próxima abertura da lista (ou no próximo scan do mesmo
 * produto) o app pagava a cadeia inteira de novo — até 2,5 s por item
 * na lista, e 2,5 s no detalhe — para descobrir de novo que não há foto.
 *
 * Solução: grava a falha em SharedPreferences com carimbo de tempo.
 * Enquanto a falha for recente, a busca nem é tentada. O TTL é de 2 h
 * (v2.42; era 24 h): falha pode ser só rede lenta da loja, e 24 h
 * escondia foto existente o dia todo (Frimesa, 15-16/12). 2 h ainda
 * evita repagar a busca a cada scan no mesmo turno.
 * Quando a busca passa a dar certo, a falha é apagada.
 * v2.42: na primeira execução de cada versão nova, todas as marcas
 * são apagadas — marca gravada por bug de versão antiga (prazo curto
 * desistindo com a fonte pendente) não pode sobreviver à atualização.
 *
 * As chaves são as mesmas nas duas telas, para a falha aprendida no
 * detalhe valer na lista e vice-versa.
 */
object ImagemFalha {

    /** Validade da memória de falha: 2 horas. */
    const val TTL_MS = 2L * 60L * 60L * 1000L

    private const val CHAVE_VERSAO = "versao_limpeza"

    /** Apaga todas as marcas uma vez por versão do app. */
    fun limparSeVersaoMudou(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(CHAVE_VERSAO, 0) != BuildConfig.VERSION_CODE) {
            prefs.edit().clear()
                .putInt(CHAVE_VERSAO, BuildConfig.VERSION_CODE).apply()
        }
    }

    private const val PREFS = "imagem_falha"

    /** Chave por código de barras / código interno do produto. */
    fun chaveCodigo(codigo: String): String = "codigo:$codigo"

    /** Chave por descrição normalizada do produto. */
    fun chaveDescricao(normDesc: String): String = "desc:$normDesc"

    /** True se essa chave falhou há menos de [TTL_MS]. */
    fun foiFalhaRecente(context: Context, chave: String): Boolean {
        if (chave.isBlank()) return false
        val ts = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(chave, 0L)
        if (ts == 0L) return false
        return System.currentTimeMillis() - ts < TTL_MS
    }

    /** Grava a falha agora (sobrescreve uma falha antiga). */
    fun registrarFalha(context: Context, chave: String) {
        if (chave.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putLong(chave, System.currentTimeMillis()).apply()
        // Teto: se o mapa crescer demais, apaga as falhas já vencidas
        // para ele não crescer sem limite.
        if (prefs.all.size > 200) {
            val agora = System.currentTimeMillis()
            val ed = prefs.edit()
            prefs.all.forEach { (k, v) ->
                if (v is Long && agora - v >= TTL_MS) ed.remove(k)
            }
            ed.apply()
        }
    }

    /** Apaga a falha (quando a busca passa a encontrar a foto). */
    fun limparFalha(context: Context, chave: String) {
        if (chave.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(chave).apply()
    }
}
