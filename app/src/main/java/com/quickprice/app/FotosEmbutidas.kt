package com.quickprice.app

import android.content.Context
import android.util.Base64
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Banco de fotos offline do aparelho (v2.62, pedido do Felipe).
 *
 * Duas camadas, nesta ordem:
 *  1. EMbutidas: as fotos verificadas da auditoria (fotos.json) vão
 *     dentro do APK em assets/fotos_embutidas.txt (EAN + JPEG 200px em
 *     base64, ~2 MB no total). Aparecem na hora do bip, antes do
 *     preço, e funcionam sem internet. A cada versão nova o arquivo é
 *     regenerado com as fotos novas/atualizadas — por isso a pasta de
 *     extração leva o hash do arquivo no nome: versão nova, pasta nova,
 *     foto atualizada ganha da antiga.
 *  2. BANCO DO APARELHO: foto que não estava embutida e foi achada na
 *     internet (OFF/OPF/BeepScan/lista remota) é baixada e guardada em
 *     filesDir/fotos_banco/<ean>.jpg. Fica offline para sempre,
 *     sobrevive à atualização do app (dados preservados) e não depende
 *     do cache do Coil, que pode ser despejado.
 *
 * Foto nova de EAN que ainda não tem nenhuma das duas continua vindo
 * da internet como antes (fontes ao vivo + fotos.json remoto) — e aí
 * entra para o banco do aparelho na primeira vez que aparece.
 */
object FotosEmbutidas {

    private const val ASSET = "fotos_embutidas.txt"

    @Volatile private var mapa: Map<String, String>? = null
    @Volatile private var pastaEmbutidas: String = "fotos_embutidas"
    private val trava = Any()

    /** Carrega o índice em segundo plano ao abrir o app, para o
     *  primeiro bip já achar a foto sem esperar a leitura do asset. */
    fun preparar(context: Context) {
        if (mapa != null) return
        val appContext = context.applicationContext
        Thread { carregar(appContext) }.start()
    }

    private fun carregar(context: Context): Map<String, String> {
        mapa?.let { return it }
        synchronized(trava) {
            mapa?.let { return it }
            val lido = mutableMapOf<String, String>()
            try {
                context.assets.open(ASSET).bufferedReader().useLines { linhas ->
                    for (linha in linhas) {
                        if (linha.startsWith("#")) {
                            // "#fotos-embutidas v2.62 279 <hash>"
                            linha.split(" ").lastOrNull()?.let {
                                if (it.isNotBlank()) pastaEmbutidas = "fotos_embutidas_$it"
                            }
                            continue
                        }
                        val tab = linha.indexOf('\t')
                        if (tab > 0) lido[linha.substring(0, tab)] = linha.substring(tab + 1)
                    }
                }
            } catch (_: Exception) {
                // Asset ausente/ilegível: banco do aparelho e internet
                // continuam funcionando como antes.
            }
            mapa = lido
            return lido
        }
    }

    /**
     * Caminho local (file://) da foto do EAN — embutida primeiro,
     * banco do aparelho depois — ou null se não houver nenhuma.
     * Extrai a embutida para arquivo na primeira vez (JPEG pequeno).
     */
    fun caminhoPara(context: Context, ean: String): String? {
        if (ean.isBlank()) return null
        val appContext = context.applicationContext
        val base64 = carregar(appContext)[ean]
        if (base64 != null) {
            val arquivo = File(File(appContext.filesDir, pastaEmbutidas), "$ean.jpg")
            if (arquivo.isFile && arquivo.length() > 0) return "file://${arquivo.absolutePath}"
            return try {
                arquivo.parentFile?.mkdirs()
                arquivo.writeBytes(Base64.decode(base64, Base64.DEFAULT))
                "file://${arquivo.absolutePath}"
            } catch (_: Exception) {
                null
            }
        }
        val banco = File(File(appContext.filesDir, "fotos_banco"), "$ean.jpg")
        return if (banco.isFile && banco.length() > 0) "file://${banco.absolutePath}" else null
    }

    /**
     * Guarda no banco do aparelho uma foto achada na internet, para as
     * próximas consultas virem offline. Só baixa se ainda não houver
     * foto local (embutida ou banco) e só aceita imagem de verdade
     * (magic bytes JPEG/PNG/WebP, teto de 2 MB). Falha em silêncio:
     * a foto já está na tela pela URL, o banco é só para depois.
     */
    fun salvarNoBanco(context: Context, ean: String, url: String?) {
        if (ean.isBlank() || url.isNullOrBlank()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val appContext = context.applicationContext
        Thread {
            try {
                if (caminhoPara(appContext, ean) != null) return@Thread
                val conexao = URL(url).openConnection() as HttpURLConnection
                conexao.connectTimeout = 8000
                conexao.readTimeout = 12000
                conexao.setRequestProperty("User-Agent", "ComparaPreco (banco de fotos)")
                val dados = conexao.inputStream.use { it.readBytes() }
                if (dados.isEmpty() || dados.size > 2_000_000 || !ehImagem(dados)) return@Thread
                val arquivo = File(File(appContext.filesDir, "fotos_banco"), "$ean.jpg")
                arquivo.parentFile?.mkdirs()
                val temporario = File(arquivo.parentFile, "$ean.tmp")
                temporario.writeBytes(dados)
                if (!temporario.renameTo(arquivo)) {
                    arquivo.writeBytes(dados)
                    temporario.delete()
                }
            } catch (_: Exception) {
                // Sem rede ou URL quebrada: tenta de novo numa próxima
                // consulta em que a foto aparecer.
            }
        }.start()
    }

    private fun ehImagem(d: ByteArray): Boolean {
        if (d.size < 12) return false
        val jpeg = d[0] == 0xFF.toByte() && d[1] == 0xD8.toByte()
        val png = d[0] == 0x89.toByte() && d[1] == 0x50.toByte() &&
            d[2] == 0x4E.toByte() && d[3] == 0x47.toByte()
        val webp = String(d, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(d, 8, 4, Charsets.US_ASCII) == "WEBP"
        return jpeg || png || webp
    }
}
