package com.quickprice.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/** Resultado já interpretado de uma linha do servidor Gertec. */
internal data class GertecParsed(
    val description: String,
    val amount: BigDecimal,
    val display: String
)

/** Remove os tokens do greeting que o servidor cola na resposta
 *  (ex.: "#ok#alwayslive#IOG CHAMYTO 1+1 130G|R$ 5,99"). */
internal fun cleanGertecResponse(raw: String): String =
    raw.replace("#ok", "").replace("#alwayslive", "").replace("#live?", "").trim()

/** Interpreta uma linha do servidor Gertec (protocolo TC501).
 *  Formatos reais observados em campo (2026-12-06, Redemarket):
 *  "#IOG CHAMYTO 1+1 130G|R$ 5,99" (produto com preço),
 *  "#ok#alwayslive#IOG CHAMYTO 1+1 130G|R$ 5,99" (greeting colado),
 *  "#nfound" (produto não existe no servidor).
 *  Devolve null para "#nfound" e para qualquer resposta que não tenha
 *  o formato "#descricao|R$ preco" — o chamador cai no Cartaz Fácil. */
internal fun parseGertecResponse(raw: String): GertecParsed? {
    val cleaned = cleanGertecResponse(raw)
    if (cleaned == "#nfound") return null
    if (!cleaned.startsWith("#") || !cleaned.contains("|")) return null
    val separator = cleaned.lastIndexOf("|")
    val description = cleaned.substring(1, separator).trim()
    val priceText = cleaned.substring(separator + 1).trim()
    if (description.isEmpty() || priceText.isEmpty()) return null
    // Preço no formato brasileiro: "R$ 1.234,56" -> 1234.56.
    val amount = priceText.replace("R$", "").replace(" ", "").replace(".", "")
        .replace(",", ".").toBigDecimalOrNull() ?: return null
    return GertecParsed(description = description, amount = amount, display = priceText)
}

/**
 * Consulta direta ao servidor do terminal de consulta de preço do
 * Redemarket (Gertec Busca Preço, protocolo TC501 sobre TCP puro,
 * sem HTTP e sem login): conecta em 10.10.56.103:6500, manda
 * "#<EAN>" e o servidor responde "#<descricao>|R$ <preco>" ou
 * "#nfound". Confirmado em campo com nmap + netcat em 2026-12-06.
 *
 * O servidor só existe dentro da rede da loja, então esta fonte só
 * vale no Wi-Fi — fora da loja o app continua no Cartaz Fácil.
 * Nunca lança exceção para fora: qualquer falha devolve null e o
 * chamador usa o Cartaz, sem mudar o comportamento atual.
 */
internal object GertecClient {

    /** Consulta o preço de um EAN no servidor Gertec. Null = sem
     *  resposta válida (fora da loja, sem Wi-Fi, produto ausente ou
     *  qualquer falha) — o chamador cai no Cartaz Fácil. */
    fun lookupPrice(context: Context, barcode: String): PriceLookupResult? {
        val ean = barcode.trim()
        if (ean.isEmpty()) return null
        if (!isOnWifi(context)) return null
        if (isCoolingDown()) return null
        return try {
            when (val outcome = query(ean)) {
                is GertecOutcome.Found -> outcome.result
                // "#nfound" é resposta válida (produto não existe lá):
                // não é falha de transporte, não dispara o cooldown.
                GertecOutcome.NotFound -> null
                GertecOutcome.TransportFailure -> {
                    lastTransportFailureMs = System.currentTimeMillis()
                    null
                }
            }
        } catch (_: Exception) {
            // Última rede de segurança: nada escapa para o chamador.
            lastTransportFailureMs = System.currentTimeMillis()
            null
        }
    }

    /** Só tenta no Wi-Fi: fora da loja o servidor é inalcançável e
     *  cada tentativa custaria 2 s de timeout em toda consulta. */
    private fun isOnWifi(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    @Volatile
    private var lastTransportFailureMs: Long = 0

    private fun isCoolingDown(): Boolean =
        System.currentTimeMillis() - lastTransportFailureMs < COOLDOWN_MS

    private fun query(ean: String): GertecOutcome {
        var socket: Socket? = null
        return try {
            socket = Socket()
            socket.connect(InetSocketAddress(HOST, PORT), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            // Não espera o greeting: o servidor manda "#ok#alwayslive"
            // ao conectar e a resposta vem colada nele na mesma linha.
            val out = socket.getOutputStream()
            out.write(("#$ean\n").toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)
            )
            // O servidor pode mandar o greeting ("#ok#alwayslive") numa
            // linha própria antes da resposta, ou colado nela na mesma
            // linha: lê até achar uma linha com resposta interpretável
            // (no máximo 3; o timeout de leitura limita a espera).
            // Linhas só com greeting ou keepalive ("#live?") são ignoradas.
            repeat(3) {
                val line = reader.readLine() ?: return GertecOutcome.TransportFailure
                val cleaned = cleanGertecResponse(line)
                if (cleaned.isEmpty()) return@repeat
                if (cleaned == "#nfound") return GertecOutcome.NotFound
                val parsed = parseGertecResponse(line) ?: return@repeat
                return GertecOutcome.Found(
                    PriceLookupResult(
                        barcode = ean,
                        product = CartazProduct(
                            id = "gertec:$ean",
                            code = ean,
                            description = parsed.description
                        ),
                        price = CartazPrice(
                            amount = parsed.amount,
                            display = parsed.display,
                            effectiveDate = null
                        )
                    )
                )
            }
            return GertecOutcome.TransportFailure
        } catch (_: IOException) {
            GertecOutcome.TransportFailure
        } finally {
            runCatching { socket?.close() }
        }
    }

    private sealed interface GertecOutcome {
        data class Found(val result: PriceLookupResult) : GertecOutcome
        data object NotFound : GertecOutcome
        data object TransportFailure : GertecOutcome
    }

    // Constantes do servidor (membros do object — `companion` não
    // existe em object standalone e quebrava a compilação).
    private const val HOST = "10.10.56.103"
    private const val PORT = 6500
    private const val CONNECT_TIMEOUT_MS = 2000
    private const val READ_TIMEOUT_MS = 2000
    // Após uma falha de transporte (timeout, sem rota, resposta
    // inválida), não tenta de novo por 5 minutos: fora da loja
    // cada consulta pagaria 2 s de timeout à toa.
    private const val COOLDOWN_MS = 5 * 60 * 1000L
}
