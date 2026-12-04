package com.quickprice.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class ItemLista(
    val descricao: String,
    val codigo: String,
    val precoDisplay: String,
    val precoValor: Double,
    val mercado: String,
    val economiaDisplay: String,
    val economiaValor: Double,
    val imagem: String,
    val quantidade: Int = 1
)

/** Lista de compras salva no aparelho (fica mesmo fechando o app).
 *
 *  A lista vive em memória (carregada uma vez) e as leituras são só
 *  sobre ela. A gravação usa apply() na hora: atualiza a memória na
 *  hora e o disco em segundo plano — a lista aberta logo depois do
 *  salvamento já vê o item.
 *
 *  ANTES (PR #2): cada tela criava seu próprio store, com seu próprio
 *  cache em memória, e a gravação ia para um executor em segundo plano.
 *  Com isso a lista podia abrir antes da gravação e mostrar vazia — e,
 *  sem onResume, ficava vazia — e a tela principal, com o cache velho,
 *  podia ressuscitar na gravação seguinte um item removido na lista.
 *  AGORA: uma só instância no processo (mesmo cache nas duas telas) e
 *  gravação imediata. O JSON de uma lista de compras é minúsculo; o
 *  ganho de performance do PR #2 era o cache de leitura, que continua. */
internal class ListaComprasStore private constructor(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("lista_compras", Context.MODE_PRIVATE)
    private val lock = Any()

    @Volatile
    private var cache: List<ItemLista>? = null

    companion object {
        @Volatile
        private var instancia: ListaComprasStore? = null

        fun obter(context: Context): ListaComprasStore =
            instancia ?: synchronized(ListaComprasStore::class.java) {
                instancia ?: ListaComprasStore(context).also { instancia = it }
            }
    }

    fun todos(): List<ItemLista> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val lista = lerDoDisco()
            cache = lista
            return lista
        }
    }

    private fun salvar(lista: List<ItemLista>) {
        synchronized(lock) { cache = lista }
        salvarNoDisco(lista)
    }

    private fun lerDoDisco(): List<ItemLista> {
        return try {
            val arr = JSONArray(prefs.getString("itens", "[]") ?: "[]")
            val lista = ArrayList<ItemLista>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(ItemLista(
                    descricao = o.optString("d"),
                    codigo = o.optString("c"),
                    precoDisplay = o.optString("p"),
                    precoValor = o.optDouble("pv"),
                    mercado = o.optString("m"),
                    economiaDisplay = o.optString("e"),
                    economiaValor = o.optDouble("ev"),
                    imagem = o.optString("i"),
                    quantidade = o.optInt("q", 1)
                ))
            }
            lista
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun salvarNoDisco(lista: List<ItemLista>) {
        try {
            val arr = JSONArray()
            lista.forEach { item ->
                arr.put(JSONObject().apply {
                    put("d", item.descricao); put("c", item.codigo)
                    put("p", item.precoDisplay); put("pv", item.precoValor)
                    put("m", item.mercado); put("e", item.economiaDisplay)
                    put("ev", item.economiaValor); put("i", item.imagem)
                    put("q", item.quantidade)
                })
            }
            prefs.edit().putString("itens", arr.toString()).apply()
        } catch (_: Exception) { }
    }

    fun adicionar(item: ItemLista) = salvar(todos() + item)

    /** Se já existe o mesmo item (mesmo código/mercado/preço), só aumenta a quantidade. */
    fun incrementarSeExistir(codigo: String, mercado: String, precoDisplay: String): Boolean {
        val lista = todos().toMutableList()
        val idx = lista.indexOfFirst {
            it.codigo == codigo && it.mercado == mercado && it.precoDisplay == precoDisplay
        }
        if (idx < 0) return false
        val item = lista[idx]
        lista[idx] = item.copy(quantidade = item.quantidade + 1)
        salvar(lista)
        return true
    }

    fun remover(index: Int) {
        val lista = todos().toMutableList()
        if (index in lista.indices) {
            lista.removeAt(index)
            salvar(lista)
        }
    }

    /** Preenche a foto de um item já salvo que estava sem imagem (a foto
     *  chegou depois que o usuário salvou). Só preenche quem está sem
     *  foto, nunca sobrescreve uma foto já salva. */
    fun atualizarImagem(codigo: String, imagem: String) {
        if (codigo.isBlank() || imagem.isBlank()) return
        val lista = todos().toMutableList()
        var mudou = false
        for (i in lista.indices) {
            val item = lista[i]
            if (item.codigo == codigo && item.imagem.isEmpty()) {
                lista[i] = item.copy(imagem = imagem)
                mudou = true
            }
        }
        if (mudou) salvar(lista)
    }

    fun limpar() {
        synchronized(lock) { cache = emptyList() }
        prefs.edit().remove("itens").apply()
    }

    fun tamanho(): Int = todos().size

    fun economiaTotal(): Double = todos().sumOf { it.economiaValor * it.quantidade }

    fun totalGeral(): Double = todos().sumOf { it.precoValor * it.quantidade }
}
