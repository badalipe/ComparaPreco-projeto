package com.quickprice.app

import android.content.Context
import android.util.Base64

internal data class MercadoConfig(
    val nome: String,
    val baseUrl: String,
    val usuario: String,
    val senha: String
) {
    val valido: Boolean get() = baseUrl.isNotBlank() && usuario.isNotBlank() && senha.isNotBlank()
}

/** Configuração dos dois mercados (editável na tela de Ajustes do app). */
internal class MarketStore(context: Context) {
    private val prefs = context.getSharedPreferences("compara_mercados", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    fun mercadoA(): MercadoConfig = MercadoConfig(
        nome = prefs.getString("a_nome", null) ?: "Super Carlão",
        baseUrl = (prefs.getString("a_url", null) ?: "https://carlaosupermercados.cartazfacil.pro").trimEnd('/'),
        usuario = prefs.getString("a_user", null) ?: "supercarlao105",
        senha = prefs.getString("a_pass", null) ?: "sup12345"
    )

    fun mercadoB(): MercadoConfig {
        val embU = decodificar(BuildConfig.CF_USER).ifEmpty { "rmarket07" }
        val embP = decodificar(BuildConfig.CF_PASS).ifEmpty { "sup12345" }
        return MercadoConfig(
            nome = prefs.getString("b_nome", null) ?: "Redemarket",
            baseUrl = (prefs.getString("b_url", null) ?: "https://rmarket.cartazfacil.pro").trimEnd('/'),
            // v2.44: rodízio invisível entre os usuários das 15 lojas
            // (preço igual em todas, confirmado pelo Felipe): começa no
            // último que funcionou neste aparelho, ou num ponto da lista
            // deslocado pelo aparelho a partir da filial 07 — assim 4-5
            // celulares na mesma loja não disputam o mesmo login.
            usuario = prefs.getString("b_user", null)?.takeIf { it in USUARIOS_REDE }
                ?: usuarioRedeInicial(embU),
            senha = prefs.getString("b_pass", null) ?: embP
        )
    }

    fun salvarA(m: MercadoConfig) = prefs.edit()
        .putString("a_nome", m.nome).putString("a_url", m.baseUrl)
        .putString("a_user", m.usuario).putString("a_pass", m.senha).apply()

    fun salvarB(m: MercadoConfig) = prefs.edit()
        .putString("b_nome", m.nome).putString("b_url", m.baseUrl)
        .putString("b_user", m.usuario).putString("b_pass", m.senha).apply()

    fun limpar() = prefs.edit().clear().apply()

    /** Usuário do rodízio para começar: último que funcionou, senão o
     *  deslocamento estável deste aparelho a partir do rmarket07. */
    fun usuarioRedeInicial(padrao: String): String {
        prefs.getString("b_user_rodizio", null)?.takeIf { it in USUARIOS_REDE }?.let { return it }
        val base = USUARIOS_REDE.indexOf(padrao).takeIf { it >= 0 } ?: 6
        val id = runCatching {
            android.provider.Settings.Secure.getString(
                appContext.contentResolver, android.provider.Settings.Secure.ANDROID_ID
            )
        }.getOrNull().orEmpty()
        val deslocamento = Math.floorMod(id.hashCode(), USUARIOS_REDE.size)
        return USUARIOS_REDE[(base + deslocamento) % USUARIOS_REDE.size]
    }

    /** Guarda o usuário que conectou, para a próxima abertura começar nele. */
    fun registrarUsuarioRedeOk(usuario: String) {
        if (usuario in USUARIOS_REDE) {
            prefs.edit().putString("b_user_rodizio", usuario).apply()
        }
    }

    companion object {
        /** Usuários das 15 lojas Redemarket (mesma senha, preço igual em
         *  todas — Felipe, 2026-12-16). Rodízio só do Redemarket; o
         *  Carlão segue com login único. Nunca exibido nos Ajustes. */
        val USUARIOS_REDE: List<String> = (1..15).map { "rmarket%02d".format(it) }

        /** Próximo usuário da lista, voltando ao início no fim. */
        fun proximoUsuarioRede(atual: String): String {
            val i = USUARIOS_REDE.indexOf(atual)
            return USUARIOS_REDE[(i + 1).mod(USUARIOS_REDE.size)]
        }

        private fun decodificar(s: String): String {
            if (s.isEmpty()) return ""
            val key = "qp-7Kx!".toByteArray(Charsets.UTF_8)
            val b = Base64.decode(s, Base64.DEFAULT)
            return String(ByteArray(b.size) { (b[it].toInt() xor key[it % key.size].toInt()).toByte() }, Charsets.UTF_8)
        }
    }
}
