package com.quickprice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

internal data class RegistroPreco(
    val codigo: String,
    val descricao: String,
    val mercado: String,
    val preco: Double,
    val data: Long
)

/** Histórico local de preços consultados (base para o alerta de queda).
 *
 *  ANTES: cada leitura (todos()/historico()) relia e parseava o JSON
 *  inteiro do SharedPreferences, e cada registro reescrevia o JSON
 *  inteiro — tudo na thread da interface, a cada consulta. Com o
 *  histórico crescendo, cada scan ficava mais lento e travava a tela.
 *
 *  AGORA: a lista vive em memória (carregada uma vez) e as leituras são
 *  só um filtro sobre ela. A gravação em disco roda num executor de
 *  segundo plano, a partir de um retrato da lista. */
internal class HistoricoStore(context: Context) {
    private val prefs = context.getSharedPreferences("historico_precos", Context.MODE_PRIVATE)
    private val escritor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    @Volatile
    private var cache: List<RegistroPreco>? = null

    fun todos(): List<RegistroPreco> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val lista = lerDoDisco()
            cache = lista
            return lista
        }
    }

    fun historico(codigo: String, mercado: String): List<RegistroPreco> =
        todos().filter { it.codigo == codigo && it.mercado == mercado }

    fun registrar(r: RegistroPreco) {
        val retrato: List<RegistroPreco>
        synchronized(lock) {
            val atual = todos().toMutableList()
            atual.add(r)
            // mantém no máx. 400 registros (mais antigos saem)
            val cortada = if (atual.size > 400) atual.takeLast(400) else atual
            cache = cortada
            retrato = cortada
        }
        escritor.execute { salvarNoDisco(retrato) }
    }

    /** Apaga todo o histórico de preços (memória + disco). v2.29: usado
     *  pelo botão "Limpar histórico de preços" da tela de Ajustes. */
    fun limpar() {
        synchronized(lock) { cache = emptyList() }
        escritor.execute { prefs.edit().remove("registros").apply() }
    }

    /** Invalida a memória: a próxima leitura relê o disco. v2.29: a tela
     *  de Ajustes apaga o histórico por outra instância desta classe — sem
     *  isso, esta instância devolveria os registros antigos e o próximo
     *  salvar os gravaria de volta no disco. */
    fun recarregar() {
        cache = null
    }

    private fun lerDoDisco(): List<RegistroPreco> {
        return try {
            val arr = JSONArray(prefs.getString("registros", "[]") ?: "[]")
            val lista = ArrayList<RegistroPreco>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(RegistroPreco(
                    codigo = o.optString("c"),
                    descricao = o.optString("d"),
                    mercado = o.optString("m"),
                    preco = o.optDouble("p"),
                    data = o.optLong("t")
                ))
            }
            lista
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun salvarNoDisco(lista: List<RegistroPreco>) {
        try {
            val arr = JSONArray()
            lista.forEach { r ->
                arr.put(JSONObject().apply {
                    put("c", r.codigo); put("d", r.descricao); put("m", r.mercado)
                    put("p", r.preco); put("t", r.data)
                })
            }
            prefs.edit().putString("registros", arr.toString()).apply()
        } catch (_: Exception) { }
    }
}
