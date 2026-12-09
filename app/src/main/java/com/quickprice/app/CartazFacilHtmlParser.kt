package com.quickprice.app

import java.math.BigDecimal
import java.net.URI
import org.jsoup.Jsoup

internal data class CartazProduct(
    val id: String,
    val code: String,
    val description: String,
    val imageUrl: String? = null
)

internal data class CartazPrice(
    val amount: BigDecimal,
    val display: String,
    val effectiveDate: String?,
    /** Preço Plus (clube de fidelidade) quando a opção traz dois
     *  valores: "Valores: 5,99 | 5,69" — o primeiro é o cheio, o
     *  segundo é o Plus. Null quando a opção só tem um valor. */
    val plus: CartazPrice? = null,
    /** Preço ELO (cartão de crédito ELO, 20% off) quando há um registro
     *  scanntech DESCONTO VARIAVEL com o preço ELO embutido:
     *  "Valores: 1 | 20 | 6,99 | 5,59 | FORMA DE PAGAMENTO: ELO
     *  CREDITO TOTAL - OUT-DEZ 2026" — o 3º campo é a base, o 4º é o
     *  preço ELO. Só é preenchido quando a base do registro é igual ao
     *  preço cheio atual (registro atualizado); base diferente (ex.:
     *  Melitta 29,99 ≠ 25,99) deixa o ELO nulo — sem exibição, sem erro. */
    val elo: CartazPrice? = null
)

internal object CartazFacilHtmlParser {
    // Grupo 1 = preço cheio; grupo 2 (opcional) = preço Plus, após "|".
    // Textos reais (Redemarket, Heineken, 2026-12-06):
    // "04/12/2026 - 4 | Valores: 5,99 | 5,69" -> cheio 5,99, Plus 5,69.
    // "04/12/2026 - 1 | Valores: 5,69" -> só 5,69, sem Plus.
    private val pricePattern = Regex("(?i)Valores:\\s*(?:R\\$\\s*)?([0-9][0-9.]*,[0-9]{2})(?:\\s*\\|\\s*(?:R\\$\\s*)?([0-9][0-9.]*,[0-9]{2}))?")
    // Registro ELO (scanntech DESCONTO VARIAVEL, dinâmica 84): o preço
    // ELO vem embutido no texto da opção, não como valor separado:
    // "01/11/2026 - 84 | Valores: 1 | 20 | 6,99 | 5,59 | FORMA DE
    // PAGAMENTO: ELO CREDITO TOTAL - OUT-DEZ 2026" -> grupo 1 = base
    // (cheio), grupo 2 = preço ELO. O "20" é o desconto de 20%.
    private val eloPattern = Regex("(?i)Valores:\\s*\\d+\\s*\\|\\s*\\d+\\s*\\|\\s*([0-9][0-9.]*,[0-9]{2})\\s*\\|\\s*([0-9][0-9.]*,[0-9]{2})")
    private val datePattern = Regex("\\b([0-3]\\d/[01]\\d/20\\d{2})\\b")
    private val emptyFamilySuffix = Regex("\\s*\\|\\s*-\\s*Familia:\\s*$", RegexOption.IGNORE_CASE)

    fun parseProducts(html: String): List<CartazProduct> {
        val document = Jsoup.parse(html, "https://rmarket.cartazfacil.pro/")
        return document.select("tr.trValor").mapNotNull { row ->
            val cells = row.select("td")
            if (cells.size < 3) return@mapNotNull null

            val id = cells[0].text().trim().takeWhile { it.isDigit() }
            if (id.isEmpty()) return@mapNotNull null

            val codeCell = cells[1]
            val code = codeCell.selectFirst("b.text-success")?.text()?.trim()
                ?: codeCell.text().split(Regex("\\s+")).lastOrNull { token -> token.all { it.isDigit() } }.orEmpty()
            val rawDescription = cells[2].selectFirst("small")?.text()?.trim()
                ?: cells[2].text().trim()
            val description = rawDescription.replace(emptyFamilySuffix, "").trim()
            val imageUrl = row.select("img[src]")
                .mapNotNull { it.attr("abs:src").takeIf(::isTrustedImageUrl) }
                .firstOrNull()

            if (description.isEmpty()) return@mapNotNull null
            CartazProduct(id = id, code = code, description = description, imageUrl = imageUrl)
        }
    }

    private fun isTrustedImageUrl(candidate: String): Boolean = runCatching {
        val uri = URI(candidate)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("simplus-img.s3.us-east-2.amazonaws.com", ignoreCase = true)
    }.getOrDefault(false)

    fun parsePrices(html: String): List<CartazPrice> {
        val document = Jsoup.parse(html)
        val options = document.select("option")
        // Registros ELO: a opção menciona ELO e traz base e preço ELO
        // embutidos (ver eloPattern). Não é uma opção de preço normal,
        // então não entra na lista — só serve para anexar o ELO ao preço
        // cheio vigente, quando o registro está atualizado.
        val eloRegistros = options.mapNotNull { option ->
            val text = option.text().trim()
            if (!text.contains("ELO", ignoreCase = true)) return@mapNotNull null
            val match = eloPattern.find(text) ?: return@mapNotNull null
            val base = match.groupValues[1].replace(".", "").replace(",", ".").toBigDecimalOrNull()
                ?: return@mapNotNull null
            val eloAmount = match.groupValues[2].replace(".", "").replace(",", ".").toBigDecimalOrNull()
                ?: return@mapNotNull null
            Triple(base, eloAmount, match.groupValues[2])
        }
        val precos = options.mapNotNull { option ->
            val text = option.text().trim()
            // Opção ELO não é preço normal: pula (o ELO já foi extraído
            // acima). Sem isso, um registro futuro sem o prefixo "1 | 20"
            // seria lido como cheio + Plus e o ELO viraria Plus.
            if (text.contains("ELO", ignoreCase = true)) return@mapNotNull null
            val match = pricePattern.find(text) ?: return@mapNotNull null
            val display = match.groupValues[1]
            val amount = display.replace(".", "").replace(",", ".").toBigDecimalOrNull()
                ?: return@mapNotNull null
            val effectiveDate = datePattern.find(text)?.groupValues?.get(1)
            val plusDisplay = match.groupValues.getOrNull(2).orEmpty()
            // Segundo valor malformado não descarta a opção: o preço
            // cheio continua válido, só fica sem Plus.
            val plus = plusDisplay.takeIf { it.isNotEmpty() }?.let {
                it.replace(".", "").replace(",", ".").toBigDecimalOrNull()?.let { plusAmount ->
                    CartazPrice(amount = plusAmount, display = it, effectiveDate = effectiveDate)
                }
            }
            CartazPrice(amount = amount, display = display, effectiveDate = effectiveDate, plus = plus)
        }
        if (precos.isEmpty()) return precos
        // Regra do Felipe (2026-12-08): o ELO só aparece quando o registro
        // está atualizado — a base do registro tem que ser o preço cheio
        // atual. Club Social: base 6,99 = cheio 6,99, mostra ELO 5,59.
        // Melitta: base 29,99 ≠ cheio 25,99, não mostra. Um registro com
        // ELO acima da base não é desconto válido e também não mostra.
        val primeiro = precos[0]
        val elo = eloRegistros.firstOrNull { (base, eloAmount, _) ->
            base == primeiro.amount && eloAmount < base
        }?.let { (_, eloAmount, eloDisplay) ->
            CartazPrice(amount = eloAmount, display = eloDisplay, effectiveDate = primeiro.effectiveDate)
        } ?: return precos
        return listOf(primeiro.copy(elo = elo)) + precos.drop(1)
    }
}
