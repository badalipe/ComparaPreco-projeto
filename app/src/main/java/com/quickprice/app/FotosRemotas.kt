package com.quickprice.app

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fotos verificadas por EAN (v2.47): lista pronta fotos.json publicada
 * no repo (auditoria periódica confere OFF/OPF fora do app e publica
 * EAN -> URL da foto). O app baixa ao abrir, guarda a última cópia boa
 * e usa como PENÚLTIMO recurso — depois das fontes ao vivo
 * (aprendida/OFF/OPF/BeepScan) e antes da foto ilustrativa de
 * hortifruti. Não é aprendida como foto do aparelho: se a lista mudar,
 * a foto muda junto; foto real das fontes continua ganhando.
 * Mesmo desenho do ofertas-clubes.json (robô fora, app só baixa).
 */
object FotosRemotas {

    private const val URL_FOTOS =
        "https://raw.githubusercontent.com/badalipe/ComparaPreco-projeto/main/fotos.json"
    private const val PREFS = "fotos_remotas"
    private const val CHAVE_CACHE = "fotos_json"

    @Volatile private var fotos: Map<String, String> = emptyMap()
    @Volatile private var carregando = false

    /** URL verificada para o EAN, ou null. Só lê a cópia já baixada. */
    fun urlPara(ean: String): String? = fotos[ean]?.takeIf { it.startsWith("http") }

    /** Baixa a lista em segundo plano (chamar ao abrir o app). Sem rede
     *  ou arquivo indisponível, vale a última cópia boa guardada. */
    fun atualizar(context: Context) {
        if (carregando) return
        carregando = true
        val appContext = context.applicationContext
        Thread {
            try {
                val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                // Cópia guardada primeiro: já vale nesta abertura mesmo
                // se a rede demorar ou falhar.
                prefs.getString(CHAVE_CACHE, null)?.let { parse(it)?.let { m -> fotos = m } }
                var json: String? = null
                try {
                    val client = OkHttpClient.Builder()
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .build()
                    val req = Request.Builder().url(URL_FOTOS)
                        .header("Cache-Control", "no-cache")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) json = resp.body?.string()
                    }
                } catch (_: Exception) {
                    json = null
                }
                if (!json.isNullOrBlank()) {
                    parse(json!!)?.let { mapa ->
                        fotos = mapa
                        prefs.edit().putString(CHAVE_CACHE, json).apply()
                    }
                }
            } finally {
                carregando = false
            }
        }.start()
    }

    private fun parse(json: String): Map<String, String>? {
        return try {
            val obj = JSONObject(json).optJSONObject("fotos") ?: return null
            val mapa = mutableMapOf<String, String>()
            val chaves = obj.keys()
            while (chaves.hasNext()) {
                val ean = chaves.next()
                val url = obj.optString(ean).trim()
                if (ean.isNotEmpty() && url.startsWith("http")) mapa[ean] = url
            }
            if (mapa.isEmpty()) null else mapa
        } catch (_: Exception) {
            null
        }
    }
}
