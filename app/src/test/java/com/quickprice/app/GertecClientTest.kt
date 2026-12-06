package com.quickprice.app

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GertecClientTest {

    @Test
    fun `resposta simples com descricao e preco`() {
        val parsed = parseGertecResponse("#IOG CHAMYTO 1+1 130G|R$ 5,99")

        assertEquals("IOG CHAMYTO 1+1 130G", parsed?.description)
        assertEquals(BigDecimal("5.99"), parsed?.amount)
        assertEquals("R$ 5,99", parsed?.display)
    }

    @Test
    fun `greeting colado na resposta e ignorado`() {
        val parsed = parseGertecResponse("#ok#alwayslive#IOG CHAMYTO 1+1 130G|R$ 5,99")

        assertEquals("IOG CHAMYTO 1+1 130G", parsed?.description)
        assertEquals(BigDecimal("5.99"), parsed?.amount)
        assertEquals("R$ 5,99", parsed?.display)
    }

    @Test
    fun `nfound e null`() {
        assertNull(parseGertecResponse("#nfound"))
    }

    @Test
    fun `nfound com greeting colado e null`() {
        assertNull(parseGertecResponse("#ok#alwayslive#nfound"))
    }

    @Test
    fun `preco com dezenas e centavos`() {
        val parsed = parseGertecResponse("#ARROZ TIO JOAO 5KG|R$ 31,99")

        assertEquals("ARROZ TIO JOAO 5KG", parsed?.description)
        assertEquals(BigDecimal("31.99"), parsed?.amount)
        assertEquals("R$ 31,99", parsed?.display)
    }

    @Test
    fun `preco com milhar usa ponto como separador de milhar`() {
        val parsed = parseGertecResponse("#ACUCAR UNIAO 1KG|R$ 1.234,56")

        assertEquals("ACUCAR UNIAO 1KG", parsed?.description)
        assertEquals(BigDecimal("1234.56"), parsed?.amount)
        assertEquals("R$ 1.234,56", parsed?.display)
    }

    @Test
    fun `resposta sem separador e null`() {
        assertNull(parseGertecResponse("#IOG CHAMYTO 1+1 130G"))
    }

    @Test
    fun `resposta vazia e null`() {
        assertNull(parseGertecResponse(""))
    }
}
