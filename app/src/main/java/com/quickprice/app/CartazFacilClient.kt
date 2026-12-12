package com.quickprice.app

import java.io.IOException
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import org.jsoup.Jsoup

internal data class PriceLookupResult(
    val barcode: String,
    val product: CartazProduct,
    val price: CartazPrice,
    /** Veio do terminal Gertec (só o preço cheio): o Plus, quando há, é
     *  buscado em background e anexado depois, sem segurar a exibição. */
    val viaGertec: Boolean = false
)

internal open class CartazFacilException(message: String) : Exception(message)
internal open class CartazLoginException(message: String) : CartazFacilException(message)
/** Usuário/senha recusados pelo site (só nesse caso a senha salva deve ser apagada). */
internal class CartazBadCredentialsException(message: String) : CartazLoginException(message)
internal class ProductNotFoundException : CartazFacilException("Produto não encontrado.")
internal class AmbiguousProductException : CartazFacilException("O código encontrou mais de um produto. Confira no sistema.")
internal class PriceNotFoundException(val product: CartazProduct? = null) : CartazFacilException("O produto foi encontrado, mas não há valor disponível.")
internal class CartazTransientException(message: String) : CartazFacilException(message)

/** Prioriza o código exacto e remove IDs repetidos sem descartar uma correspondência exacta. */
internal fun orderPriceCandidates(products: List<CartazProduct>, barcode: String): List<CartazProduct> =
    products.sortedByDescending { it.code == barcode }.distinctBy { it.id }

/** Variante com/sem zero à esquerda de um código de barras: o scanner
 *  lê um EAN-13 começando com zero (ex.: 0736532037916) como UPC-A de
 *  12 dígitos (736532037916), e o cadastro do mercado pode estar na
 *  outra forma — buscar só a forma lida dava "Não encontrado" nos dois
 *  mercados (caso do Felipe, 2026-12-12). 12 dígitos → tenta também
 *  "0"+código; 13 dígitos começando com "0" → tenta também sem o zero.
 *  Qualquer outro tamanho (código interno curto, EAN-8) não tem
 *  variante: devolve null e a busca segue como antes. */
internal fun varianteZeroEsquerda(codigo: String): String? {
    if (codigo.isEmpty() || !codigo.all { it.isDigit() }) return null
    return when {
        codigo.length == 12 -> "0$codigo"
        codigo.length == 13 && codigo.startsWith("0") -> codigo.substring(1)
        else -> null
    }
}

internal class CartazFacilClient(
    private val userAgent: String,
    private val baseUrl: String = BASE_URL
) {
    private val cookieManager = CookieManager(null, CookiePolicy.ACCEPT_ALL)
    private var authenticated = false

    @Throws(CartazFacilException::class)
    fun login(username: String, password: String) {
        if (username.isBlank() || password.isBlank()) {
            throw CartazLoginException("Informe o usuário e a senha.")
        }

        val loginPage = request("/index.php", "GET", referer = null, ajax = false)
        if (loginPage.statusCode !in 200..299) {
            throw CartazLoginException("Não foi possível conectar ao sistema.")
        }

        val form = Jsoup.parse(loginPage.body, baseUrl).selectFirst("form")
            ?: throw CartazLoginException("O sistema não respondeu como esperado. Tente novamente.")
        val fields = linkedMapOf<String, String>()
        form.select("input[type=hidden][name]").forEach { input ->
            fields[input.attr("name")] = input.attr("value")
        }
        fields["usuario"] = username
        fields["senha"] = password
        fields["tipo_login"] = "cf"

        val action = form.absUrl("action").ifBlank { "$baseUrl/index.php" }
        val body = fields.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }.toByteArray(StandardCharsets.UTF_8)
        val response = request(action, "POST", body, loginPage.finalUrl, ajax = false)
        val responseText = Jsoup.parse(response.body).text()
        val path = URL(response.finalUrl).path.lowercase(Locale.ROOT)
        if (!(path.endsWith("/home.php") || path.endsWith("/unitario.php")) ||
            responseText.contains("Os dados não conferem", ignoreCase = true)
        ) {
            authenticated = false
            throw CartazBadCredentialsException("Acesso recusado. Confira o usuário e a senha.")
        }

        val unitarioPage = request("/unitario.php", "GET", referer = response.finalUrl, ajax = false)
        val unitarioPath = URL(unitarioPage.finalUrl).path.lowercase(Locale.ROOT)
        authenticated = unitarioPage.statusCode in 200..299 &&
            unitarioPath.endsWith("/unitario.php")
        if (!authenticated) {
            throw CartazLoginException("Não foi possível abrir a consulta de preços.")
        }
    }

    @Throws(CartazFacilException::class)
    /** Busca produtos por código de barras ou nome (para a pesquisa por nome do app). */
    fun searchProducts(term: String, timeoutMs: Int = TIMEOUT_MS): List<CartazProduct> {
        if (!authenticated) throw CartazLoginException("Faça o login antes de consultar preços.")
        val clean = term.trim()
        if (clean.isEmpty()) return emptyList()
        val searchPath = "/inc/buscaProduto.php?buscaProd=${encode(clean)}&sessao="
        val search = request(searchPath, "POST", ByteArray(0), "$baseUrl/unitario.php", ajax = true, timeoutMs = timeoutMs)
        requireAuthenticatedResponse(search)
        return CartazFacilHtmlParser.parseProducts(search.body)
    }

    fun lookupPrice(barcode: String, timeoutMs: Int = TIMEOUT_MS): PriceLookupResult {
        val cleanBarcode = barcode.trim()
        try {
            return lookupPriceOnce(cleanBarcode, timeoutMs)
        } catch (e: ProductNotFoundException) {
            return tentarVarianteZero(cleanBarcode, timeoutMs, e)
        } catch (e: PriceNotFoundException) {
            return tentarVarianteZero(cleanBarcode, timeoutMs, e)
        }
    }

    /** Segunda tentativa da MESMA consulta por código, na variante
     *  com/sem zero à esquerda (ver varianteZeroEsquerda), antes de
     *  declarar não encontrado. Se a variante também falhar, relança
     *  o erro que carrega o produto achado (quando há um), para o
     *  fallback por nome continuar tendo a descrição para trabalhar;
     *  sem produto em nenhum dos dois, vale o erro original. */
    private fun tentarVarianteZero(
        codigo: String,
        timeoutMs: Int,
        original: CartazFacilException
    ): PriceLookupResult {
        val variante = varianteZeroEsquerda(codigo) ?: throw original
        try {
            return lookupPriceOnce(variante, timeoutMs)
        } catch (e: ProductNotFoundException) {
            throw original
        } catch (e: PriceNotFoundException) {
            throw if (original is PriceNotFoundException && original.product != null) original else e
        }
    }

    private fun lookupPriceOnce(cleanBarcode: String, timeoutMs: Int): PriceLookupResult {
        if (!authenticated) throw CartazLoginException("Faça o login antes de consultar preços.")
        if (cleanBarcode.isEmpty()) throw CartazFacilException("O leitor não retornou um código de barras.")

        // A opção Todas Sessões usa uma sessão vazia na requisição que retorna os produtos.
        val searchPath = "/inc/buscaProduto.php?buscaProd=${encode(cleanBarcode)}&sessao="
        val search = request(searchPath, "POST", ByteArray(0), "$baseUrl/unitario.php", ajax = true, timeoutMs = timeoutMs)
        requireAuthenticatedResponse(search)
        val products = CartazFacilHtmlParser.parseProducts(search.body)
        if (products.isEmpty()) throw ProductNotFoundException()
        // O Cartaz Fácil pode devolver duplicatas/variações do EAN. Uma delas pode não ter
        // preço; tenta as correspondências seguintes em vez de parar na primeira.
        val candidates = orderPriceCandidates(products, cleanBarcode).take(MAX_PRICE_CANDIDATES)
        for (product in candidates) {
            val found = lookupPriceForProduct(product, cleanBarcode, timeoutMs) ?: continue
            return found
        }
        // Nenhum dos candidatos tinha preço: o erro carrega o primeiro
        // produto achado por EAN, para o fallback por nome (P6) tentar
        // outro cadastro do mesmo produto com preço.
        throw PriceNotFoundException(candidates.firstOrNull())
    }

    /** Preço de um produto já conhecido (usado pelo fallback por nome):
     *  devolve null quando o produto não tem valor; 404 (registro antigo)
     *  também vira null em vez de erro. */
    fun lookupPriceForProduct(product: CartazProduct, barcode: String = product.code, timeoutMs: Int = TIMEOUT_MS): PriceLookupResult? {
        if (!authenticated) throw CartazLoginException("Faça o login antes de consultar preços.")
        val valuesPath = "/inc/filtro_select.php?ref=valorProd&id_produto=${encode(product.id)}"
        val values = request(valuesPath, "GET", referer = "$baseUrl/unitario.php", ajax = true, timeoutMs = timeoutMs)
        // Alguns resultados antigos deixam de existir na consulta de valores.
        if (values.statusCode == 404) return null
        requireAuthenticatedResponse(values)
        val price = CartazFacilHtmlParser.parsePrices(values.body).firstOrNull() ?: return null
        return PriceLookupResult(barcode, product, price)
    }

    private fun requireAuthenticatedResponse(response: HttpResponse) {
        val path = URL(response.finalUrl).path.lowercase(Locale.ROOT)
        val containsLoginForm = Jsoup.parse(response.body)
            .selectFirst("form input#usuario, form input#senha[type=password]") != null
        if (path.endsWith("/index.php") || containsLoginForm) {
            authenticated = false
            throw CartazLoginException("A sessão expirou. Entre novamente.")
        }
        if (response.statusCode in 500..599) {
            throw CartazTransientException("Falha temporária do servidor (HTTP ${response.statusCode}).")
        }
        if (response.statusCode !in 200..299) {
            throw CartazFacilException("O sistema respondeu com HTTP ${response.statusCode}.")
        }
    }

    private fun request(
        pathOrUrl: String,
        method: String,
        body: ByteArray? = null,
        referer: String?,
        ajax: Boolean,
        timeoutMs: Int = TIMEOUT_MS
    ): HttpResponse {
        var currentUrl = if (pathOrUrl.startsWith("http")) pathOrUrl else baseUrl.trimEnd('/') + pathOrUrl
        var currentMethod = method.uppercase(Locale.ROOT)
        var currentBody = body

        repeat(MAX_REDIRECTS + 1) {
            val url = URL(sanitizeUrl(currentUrl))
            val requestBody = currentBody
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = currentMethod
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
                setRequestProperty("Accept", if (ajax) "text/html, */*; q=0.01" else "text/html,application/xhtml+xml")
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                if (ajax) setRequestProperty("X-Requested-With", "XMLHttpRequest")

                cookieManager.get(safeUri(url), emptyMap()).forEach { (name, values) ->
                    if (name.equals("Cookie", ignoreCase = true) && values.isNotEmpty()) {
                        setRequestProperty("Cookie", values.joinToString("; "))
                    }
                }

                if (requestBody != null) {
                    doOutput = true
                    setFixedLengthStreamingMode(requestBody.size)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
            }

            if (requestBody != null) {
                connection.outputStream.use { it.write(requestBody) }
            }

            val status = connection.responseCode
            cookieManager.put(safeUri(url), connection.headerFields)
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IOException("O sistema retornou uma resposta inválida.")
                val nextUrl = URL(url, location)
                val allowedHost = URL(baseUrl).host
                // O Cartaz redireciona sessão expirada para o login (às vezes
                // no domínio raiz) e a proteção do servidor pode redirecionar
                // para verificação; segue redirects dentro do mesmo domínio
                // (cartazfacil.pro) e só recusa outros destinos. Sem isso, a
                // expiração de sessão virava "Resposta inesperada" em vez de
                // cair no relogin automático do consultarSeguro.
                val dominio = allowedHost.split(".").takeLast(2).joinToString(".")
                val mesmoDominio = nextUrl.host.equals(dominio, ignoreCase = true) ||
                    nextUrl.host.endsWith(".$dominio", ignoreCase = true)
                if (!nextUrl.protocol.equals("https", ignoreCase = true) || !mesmoDominio) {
                    connection.disconnect()
                    // Um redirect recusado numa consulta autenticada é, na
                    // prática, a sessão expirada: o Cartaz manda o login
                    // para outro endereço (http ou outro host). Tratar como
                    // expiração faz o consultarSeguro relogar e repetir a
                    // consulta, em vez de mostrar o erro e parar — foi o
                    // caso da Chandelle 360g no Carlão, que voltou a dar
                    // "resposta inesperada" na v2.4 mesmo depois do PR #5.
                    throw CartazLoginException("A sessão expirou. Entre novamente.")
                }
                if (status == HttpURLConnection.HTTP_SEE_OTHER ||
                    ((status == HttpURLConnection.HTTP_MOVED_PERM || status == HttpURLConnection.HTTP_MOVED_TEMP) && currentMethod == "POST")
                ) {
                    currentMethod = "GET"
                    currentBody = null
                }
                currentUrl = nextUrl.toString()
                connection.disconnect()
                return@repeat
            }

            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val responseBody = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val finalUrl = connection.url.toString()
            connection.disconnect()
            return HttpResponse(status, finalUrl, responseBody)
        }
        throw IOException("O sistema demorou demais para responder.")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** O servidor às vezes devolve URLs com espaço ou acento (ex.:
     *  redirect de sessão expirada com mensagem, como
     *  "index.php?mensagem=Sessão expirada"). java.net.URL aceita, mas
     *  toURI() explode com "Illegal character in query" e o erro cru
     *  aparecia no cartão do produto, sem retry e sem fallback por nome.
     *  Codifica o que é ilegal numa URI (espaço vira %20, acento vira
     *  %XX em UTF-8), sem tocar nos %XX que já estão certos — o mesmo
     *  que um navegador faz. */
    private fun sanitizeUrl(raw: String): String {
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%' && i + 2 < raw.length && isHex(raw[i + 1]) && isHex(raw[i + 2])) {
                out.append(c).append(raw[i + 1]).append(raw[i + 2])
                i += 3
            } else if ((c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') ||
                c in "-._~:/?#[]@!$&'()*+,;="
            ) {
                out.append(c)
                i++
            } else {
                for (b in c.toString().toByteArray(StandardCharsets.UTF_8)) {
                    out.append('%').append(String.format("%02X", b.toInt() and 0xFF))
                }
                i++
            }
        }
        return out.toString()
    }

    private fun isHex(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** Última rede de segurança: se mesmo higienizada a URL não virar
     *  URI, vira erro transitório (com retry e fallback por nome) em
     *  vez de estourar a mensagem técnica crua na tela. */
    private fun safeUri(url: URL): URI = try {
        url.toURI()
    } catch (e: URISyntaxException) {
        throw CartazTransientException("O sistema respondeu de forma inesperada. Tente novamente.")
    }

    private data class HttpResponse(val statusCode: Int, val finalUrl: String, val body: String)

    companion object {
        private const val BASE_URL = "https://rmarket.cartazfacil.pro"
        private const val TIMEOUT_MS = 8_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_PRICE_CANDIDATES = 4
    }
}
