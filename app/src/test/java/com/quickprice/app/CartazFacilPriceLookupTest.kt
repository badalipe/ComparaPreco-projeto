package com.quickprice.app

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CartazFacilPriceLookupTest {

    @Test
    fun `parser reconhece o EAN informado na linha do Cartaz Facil`() {
        val html = """
            <table>
              <tr class="trValor">
                <td>4207</td>
                <td><b class="text-success">7894900011517</b></td>
                <td><small>Refrigerante Coca-Cola 2 L</small></td>
              </tr>
            </table>
        """.trimIndent()

        val product = CartazFacilHtmlParser.parseProducts(html).single()

        assertEquals("4207", product.id)
        assertEquals("7894900011517", product.code)
        assertEquals("Refrigerante Coca-Cola 2 L", product.description)
    }

    @Test
    fun `correspondencia exacta vem primeiro e IDs repetidos sao eliminados`() {
        val exact = CartazProduct("42", "7894900011517", "Coca-Cola 2 L")
        val duplicateIdButWrongCode = CartazProduct("42", "789490001151", "Coca-Cola 2 L")
        val otherExact = CartazProduct("43", "7894900011517", "Coca-Cola 2 L - outra filial")
        val unrelated = CartazProduct("44", "789490001151", "Coca-Cola embalagem diferente")

        val ordered = orderPriceCandidates(
            listOf(duplicateIdButWrongCode, unrelated, exact, otherExact),
            "7894900011517"
        )

        assertEquals(listOf(exact, otherExact, unrelated), ordered)
    }

    @Test
    fun `parser extrai preco cheio e preco Plus de uma opcao com dois valores`() {
        // Textos reais da plataforma do Redemarket (Heineken, 2026-12-06).
        val html = """
            <select>
              <option>04/12/2026 - 4 | Valores: 5,99 | 5,69</option>
              <option>04/12/2026 - 4 | Valores: 6,39 | 5,69</option>
              <option>04/12/2026 - 1 | Valores: 5,69</option>
            </select>
        """.trimIndent()

        val prices = CartazFacilHtmlParser.parsePrices(html)

        assertEquals(3, prices.size)
        assertEquals(BigDecimal("5.99"), prices[0].amount)
        assertEquals("5,99", prices[0].display)
        assertEquals(BigDecimal("5.69"), prices[0].plus?.amount)
        assertEquals("5,69", prices[0].plus?.display)
        assertEquals("04/12/2026", prices[0].effectiveDate)
        assertEquals(BigDecimal("6.39"), prices[1].amount)
        assertEquals(BigDecimal("5.69"), prices[1].plus?.amount)
        assertEquals(BigDecimal("5.69"), prices[2].amount)
        assertEquals(null, prices[2].plus)
    }

    @Test
    fun `parser extrai valor e data de uma opcao de preco`() {
        val html = """
            <select>
              <option>Selecione</option>
              <option>Valores: R$ 12,99 - 21/11/2026</option>
            </select>
        """.trimIndent()

        val prices = CartazFacilHtmlParser.parsePrices(html)

        assertEquals(1, prices.size)
        assertEquals(BigDecimal("12.99"), prices.single().amount)
        assertEquals("12,99", prices.single().display)
        assertEquals("21/11/2026", prices.single().effectiveDate)
        assertTrue(prices.single().amount > BigDecimal.ZERO)
    }

    @Test
    fun `variante zero a esquerda cobre 12 e 13 digitos e ignora o resto`() {
        // Caso real (2026-12-12): impresso 0736532037916, scanner leu
        // 736532037916 e os dois mercados deram "Não encontrado".
        assertEquals("0736532037916", varianteZeroEsquerda("736532037916"))
        assertEquals("736532037916", varianteZeroEsquerda("0736532037916"))
        // EAN-13 comum, sem zero inicial: sem variante.
        assertNull(varianteZeroEsquerda("7894900011517"))
        // Código interno curto e EAN-8: sem variante.
        assertNull(varianteZeroEsquerda("6231"))
        assertNull(varianteZeroEsquerda("78910001"))
        // Não numérico e vazio: sem variante.
        assertNull(varianteZeroEsquerda("tomate kg"))
        assertNull(varianteZeroEsquerda(""))
    }
}
