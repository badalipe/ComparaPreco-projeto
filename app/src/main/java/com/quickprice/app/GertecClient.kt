package com.quickprice.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.math.BigDecimal
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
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
    // display sem o "R$": a UI sempre prefixa "R$ " (igual ao Cartaz,
    // cujo display é só o número) — senão aparece "R$ R$ 49,99".
    val display = priceText.replace("R$", "").trim()
    return GertecParsed(description = description, amount = amount, display = display)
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
 *
 * Dois cuidados que a v2.16 corrige (o queijo Rohden não voltou pelo
 * Gertec na v2.14 mesmo no Wi-Fi da loja):
 * 1) O Wi-Fi da loja pode não ter internet: o Android então usa o
 *    4G/5G como rota padrão e o socket iria pelo celular, que não
 *    alcança o servidor interno. Por isso o socket é amarrado
 *    (bind) à rede Wi-Fi explicitamente, e não se usa só a rede
 *    ativa.
 * 2) O servidor pode mandar a resposta sem quebra de linha: o
 *    readLine() antigo travava até o timeout. A leitura agora
 *    acumula bytes até a resposta estar completa.
 */
internal object GertecClient {

    /** Consulta o preço de um EAN no servidor Gertec. Null = sem
     *  resposta válida (fora da loja, sem Wi-Fi, produto ausente ou
     *  qualquer falha) — o chamador cai no Cartaz Fácil. */
    fun lookupPrice(context: Context, barcode: String): PriceLookupResult? {
        val ean = barcode.trim()
        if (ean.isEmpty()) return null
        if (isCoolingDown()) return null
        return try {
            when (val outcome = query(context, ean)) {
                is GertecOutcome.Found -> outcome.result
                // "#nfound" é resposta válida (produto não existe lá):
                // não é falha de transporte, não dispara o cooldown.
                // Antes de desistir, tenta a variante com/sem zero à
                // esquerda (scanner lê EAN-13 com zero inicial como
                // 12 dígitos; o servidor pode ter a outra forma).
                GertecOutcome.NotFound -> {
                    val variante = varianteZeroEsquerda(ean) ?: return null
                    when (val segunda = query(context, variante)) {
                        is GertecOutcome.Found -> segunda.result
                        GertecOutcome.NotFound -> null
                        GertecOutcome.TransportFailure -> {
                            lastTransportFailureMs = System.currentTimeMillis()
                            null
                        }
                        GertecOutcome.SemWifi -> null
                    }
                }
                GertecOutcome.TransportFailure -> {
                    lastTransportFailureMs = System.currentTimeMillis()
                    null
                }
                // Sem Wi-Fi = fora da loja: nao e falha, sem cooldown —
                // senao testar no 4G bloqueava o terminal por 5 min ao
                // entrar na loja (caso Chamyto, 20/12/2026).
                GertecOutcome.SemWifi -> null
            }
        } catch (_: Exception) {
            // Última rede de segurança: nada escapa para o chamador.
            lastTransportFailureMs = System.currentTimeMillis()
            null
        }
    }

    /** A rede Wi-Fi conectada, mesmo que não seja a rota padrão
     *  (Wi-Fi sem internet: o Android usa o 4G/5G por padrão, mas o
     *  servidor interno só existe no Wi-Fi). Null = sem Wi-Fi. */
    private fun findWifiNetwork(context: Context): Network? = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching null
        manager.allNetworks.firstOrNull { network ->
            manager.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }.getOrNull()

    @Volatile
    private var lastTransportFailureMs: Long = 0

    private fun isCoolingDown(): Boolean =
        System.currentTimeMillis() - lastTransportFailureMs < COOLDOWN_MS

    private fun query(context: Context, ean: String): GertecOutcome {
        val wifi = findWifiNetwork(context) ?: return GertecOutcome.SemWifi
        var socket: Socket? = null
        return try {
            socket = Socket()
            // Amarra o socket ao Wi-Fi: sem isso, num Wi-Fi sem
            // internet o Android mandaria a conexão pelo 4G/5G e o
            // servidor interno (10.10.56.103) seria inalcançável.
            wifi.bindSocket(socket)
            socket.connect(InetSocketAddress(HOST, PORT), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
            // Não espera o greeting: o servidor manda "#ok#alwayslive"
            // ao conectar e a resposta vem colada nele.
            val out = socket.getOutputStream()
            out.write(("#$ean\n").toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val raw = readResponse(socket)
                ?: return GertecOutcome.TransportFailure
            val cleaned = cleanGertecResponse(raw)
            if (cleaned == "#nfound") return GertecOutcome.NotFound
            val parsed = parseGertecResponse(raw) ?: return GertecOutcome.TransportFailure
            GertecOutcome.Found(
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
                    ),
                    viaGertec = true
                )
            )
        } catch (_: IOException) {
            GertecOutcome.TransportFailure
        } finally {
            runCatching { socket?.close() }
        }
    }

    /** Lê a resposta do servidor sem depender de quebra de linha:
     *  acumula bytes até a resposta estar completa ("#nfound" ou
     *  "#descricao|R$ preco") ou até o prazo (2 s) acabar. O servidor
     *  pode mandar tudo sem "\n" — o readLine() antigo travava até o
     *  timeout e a consulta caía no Cartaz.
     *
     *  Quando a resposta já é interpretável, espera mais 150 ms por
     *  bytes restantes: uma resposta partida no meio do preço
     *  ("R$ 4" de "R$ 49,99") também é interpretável, e aceitá-la
     *  mostraria o preço errado. */
    private fun readResponse(socket: Socket): String? {
        val input = socket.getInputStream()
        val buffer = ByteArray(1024)
        val acc = StringBuilder()
        val deadline = System.currentTimeMillis() + READ_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            socket.soTimeout = (deadline - System.currentTimeMillis())
                .toInt().coerceAtLeast(1)
            val read = try {
                input.read(buffer)
            } catch (_: SocketTimeoutException) {
                break
            } catch (_: IOException) {
                return null
            }
            if (read == -1) break
            if (read > 0) {
                acc.append(String(buffer, 0, read, StandardCharsets.UTF_8))
                val text = acc.toString()
                val cleaned = cleanGertecResponse(text)
                if (cleaned == "#nfound") return text
                if (parseGertecResponse(text) != null) {
                    // Resposta completa — confirma que não há mais
                    // bytes a caminho antes de aceitar.
                    socket.soTimeout = SETTLE_MS
                    val extra = try {
                        input.read(buffer)
                    } catch (_: SocketTimeoutException) {
                        return text
                    } catch (_: IOException) {
                        return text
                    }
                    if (extra <= 0) return text
                    acc.append(String(buffer, 0, extra, StandardCharsets.UTF_8))
                    val text2 = acc.toString()
                    if (cleanGertecResponse(text2) == "#nfound") return text2
                    return if (parseGertecResponse(text2) != null) text2 else text
                }
            }
        }
        // Prazo esgotado: vale o que chegou, se for uma resposta completa.
        val text = acc.toString()
        val cleaned = cleanGertecResponse(text)
        if (cleaned == "#nfound") return text
        return if (parseGertecResponse(text) != null) text else null
    }

    private sealed interface GertecOutcome {
        data class Found(val result: PriceLookupResult) : GertecOutcome
        data object NotFound : GertecOutcome
        data object TransportFailure : GertecOutcome
        data object SemWifi : GertecOutcome
    }

    // Constantes do servidor (membros do object — `companion` não
    // existe em object standalone e quebrava a compilação).
    private const val HOST = "10.10.56.103"
    private const val PORT = 6500
    private const val CONNECT_TIMEOUT_MS = 2000
    private const val READ_TIMEOUT_MS = 2000
    // Espera extra após uma resposta interpretável, para confirmar
    // que ela não chegou partida no meio do preço.
    private const val SETTLE_MS = 150
    // Após uma falha de transporte (timeout, sem rota, resposta
    // inválida), não tenta de novo por 5 minutos: fora da loja
    // cada consulta pagaria 2 s de timeout à toa.
    private const val COOLDOWN_MS = 30 * 1000L
}
