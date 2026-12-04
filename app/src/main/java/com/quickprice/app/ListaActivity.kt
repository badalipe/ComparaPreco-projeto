package com.quickprice.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.request.CachePolicy
import org.jsoup.Jsoup
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.Locale

class ListaActivity : AppCompatActivity() {

    private lateinit var store: ListaComprasStore
    private lateinit var histStore: HistoricoStore
    private lateinit var root: LinearLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: ListaAdapter
    private lateinit var txtTitulo: TextView
    private lateinit var txtVazio: TextView
    private lateinit var totaisView: LinearLayout
    private lateinit var btnLimpar: Button
    private lateinit var footer: LinearLayout
    // Antes era 1 thread só: cada linha da lista esperava a anterior
    // (até 41s no pior caso). Com 4 threads, 4 thumbs carregam juntas.
    private val imgPool = Executors.newFixedThreadPool(4)
    private val cacheImg = HashMap<String, String?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        store = ListaComprasStore.obter(this)
        histStore = HistoricoStore(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1F.toInt())
        }
        txtTitulo = TextView(this).apply {
            text = "🛒 LISTA DE COMPRAS"
            setTextColor(0xFF8FA3FF.toInt())
            textSize = 13f
            setPadding(dp(20), dp(24), dp(20), dp(8))
        }
        root.addView(txtTitulo)

        txtVazio = TextView(this).apply {
            text = "\nNenhum item salvo ainda.\n\nEscaneie um produto e toque no\ncarrinho verde para salvar."
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(dp(20), 0, dp(20), dp(20))
            visibility = View.GONE
        }
        root.addView(txtVazio)

        // ANTES: ScrollView com todas as linhas montadas de uma vez — com
        // lista grande, abria devagar e disparava a busca de imagem de
        // todos os itens ao mesmo tempo. AGORA: RecyclerView só monta e
        // resolve a imagem das linhas visíveis na tela.
        adapter = ListaAdapter()
        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ListaActivity)
            this.adapter = this@ListaActivity.adapter
            setPadding(dp(20), 0, dp(20), 0)
            clipToPadding = false
        }
        root.addView(recyclerView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        totaisView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        root.addView(totaisView)

        btnLimpar = Button(this).apply {
            text = "🗑 Limpar lista"
            setOnClickListener {
                store.limpar()
                montar()
                Toast.makeText(this@ListaActivity, "Lista limpa.", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(btnLimpar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(20), dp(4), dp(20), dp(12)) })

        footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_cart_footer)
            elevation = dp(14).toFloat()
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = View.GONE
        }
        root.addView(footer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        setContentView(root)
        EdgeToEdge.applyInsets(root) { insets, imeInsets ->
            root.setPadding(insets.left, insets.top, insets.right, 0)
            val bottom = maxOf(insets.bottom, imeInsets.bottom)
            footer.setPadding(dp(16), dp(12), dp(16), dp(12) + bottom)
        }
        montar()
    }

    /** Remonta a lista toda vez que a tela volta a aparecer: sem isso,
     *  a lista aberta logo depois de salvar podia mostrar o estado de
     *  antes da gravação e ficar vazia até fechar e abrir de novo. */
    override fun onResume() {
        super.onResume()
        montar()
    }

    private fun montar() {
        footer.removeAllViews()
        val itens = store.todos()
        montarFooter(itens)

        if (itens.isEmpty()) {
            txtVazio.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
            totaisView.removeAllViews()
            btnLimpar.visibility = View.GONE
            return
        }
        txtVazio.visibility = View.GONE
        recyclerView.visibility = View.VISIBLE
        btnLimpar.visibility = View.VISIBLE
        adapter.setItens(itens)

        totaisView.removeAllViews()
        totaisView.addView(divisor())
        val porMercado = LinkedHashMap<String, Double>()
        itens.forEach {
            val chave = it.mercado
            porMercado[chave] = (porMercado[chave] ?: 0.0) + it.precoValor * it.quantidade
        }
        porMercado.forEach { (mercado, total) ->
            totaisView.addView(TextView(this).apply {
                text = "Gastar no $mercado: ${moeda(total)}"
                setTextColor(Color.WHITE)
                textSize = 16f
            })
        }
    }

    /** Resumo e partilha ficam fixos abaixo da lista, disponíveis mesmo com muitos produtos. */
    private fun montarFooter(itens: List<ItemLista>) {
        if (itens.isEmpty()) {
            footer.visibility = View.GONE
            return
        }
        footer.visibility = View.VISIBLE

        val resumo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(14))
        }
        resumo.addView(colunaResumo(
            "TOTAL GERAL", moeda(store.totalGeral()), Color.WHITE
        ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        resumo.addView(colunaResumo(
            "ECONOMIA TOTAL", moeda(store.economiaTotal()), 0xFF4ADE80.toInt()
        ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(resumo)

        val btnEnviar = Button(this).apply {
            text = "Enviar Lista via WhatsApp"
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            backgroundTintList = android.content.res.ColorStateList.valueOf(0xFF16A34A.toInt())
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_whatsapp_24, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            contentDescription = "Enviar a lista de compras via WhatsApp"
            setOnClickListener { enviarLista() }
        }
        footer.addView(btnEnviar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ))
    }

    private fun colunaResumo(rotulo: String, valor: String, cor: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val label = TextView(this@ListaActivity).apply {
                text = rotulo
                setTextColor(0xFF9AA4BF.toInt())
                textSize = 11f
                letterSpacing = 0.06f
            }
            val amount = TextView(this@ListaActivity).apply {
                text = valor
                setTextColor(cor)
                textSize = 19f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
            }
            addView(label)
            addView(amount)
        }

    /** Views de uma linha da lista (criadas uma vez por ViewHolder e reutilizadas). */
    private class LinhaViews(
        val root: LinearLayout,
        val img: ImageView,
        val txtTitulo: TextView,
        val txtDetalhe: TextView,
        val btnExcluir: Button
    )

    private inner class ListaAdapter : RecyclerView.Adapter<ListaAdapter.LinhaHolder>() {
        private var itens: List<ItemLista> = emptyList()

        fun setItens(nova: List<ItemLista>) {
            itens = nova
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = itens.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LinhaHolder {
            return LinhaHolder(criarLinhaViews())
        }

        override fun onBindViewHolder(holder: LinhaHolder, position: Int) {
            bindLinha(holder.views, itens[position], position)
        }

        inner class LinhaHolder(val views: LinhaViews) : RecyclerView.ViewHolder(views.root)
    }

    private fun criarLinhaViews(): LinhaViews {
        val linha = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val img = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            setBackgroundColor(0xFF171D36.toInt())
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        linha.addView(img)

        val texto = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12), 0, dp(8), 0)
        }
        val txtTitulo = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 2
        }
        val txtDetalhe = TextView(this).apply {
            textSize = 13f
        }
        texto.addView(txtTitulo)
        texto.addView(txtDetalhe)
        linha.addView(texto)

        val btnExcluir = Button(this).apply {
            text = "✕"
        }
        linha.addView(btnExcluir, ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
        return LinhaViews(linha, img, txtTitulo, txtDetalhe, btnExcluir)
    }

    private fun bindLinha(views: LinhaViews, item: ItemLista, index: Int) {
        views.txtTitulo.text = bonito(limparDescricao(item.descricao)) +
            if (item.quantidade > 1) "  ×${item.quantidade}" else ""
        val totalItem = item.precoValor * item.quantidade
        views.txtDetalhe.text = "${item.mercado} · ${item.precoDisplay}" +
            (if (item.quantidade > 1) " = ${moeda(totalItem)}" else "") +
            (if (item.economiaValor > 0)
                "   (economia ${moeda(item.economiaValor * item.quantidade)})" else "")
        views.txtDetalhe.setTextColor(
            if (item.economiaValor > 0) 0xFF4ADE80.toInt() else 0xFF9AA4BF.toInt()
        )
        carregarImagem(views.img, item.codigo, item.imagem, item.descricao)
        views.btnExcluir.setOnClickListener {
            store.remover(index)
            montar()
        }
        // toque longo no item mostra o histórico de preços
        views.root.setOnLongClickListener {
            mostrarHistorico(item)
            true
        }
    }

    /** Mostra o histórico de preços do produto (mín/méd/máx + últimos registros). */
    private fun mostrarHistorico(item: ItemLista) {
        val regs = histStore.historico(item.codigo, item.mercado)
        val msg = if (regs.isEmpty()) {
            "Sem histórico de preço para este produto."
        } else {
            val ord = regs.sortedByDescending { it.data }
            val min = ord.minOf { it.preco }
            val max = ord.maxOf { it.preco }
            val media = ord.sumOf { it.preco } / ord.size
            val sb = StringBuilder(
                String.format(Locale("pt", "BR"),
                    "Mín: R$ %.2f   Méd: R$ %.2f   Máx: R$ %.2f\n\n",
                    min, media, max))
            ord.take(10).forEach {
                val data = java.text.SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
                    .format(java.util.Date(it.data))
                sb.append("$data — ${moeda(it.preco)}\n")
            }
            sb.toString()
        }
        AlertDialog.Builder(this)
            .setTitle(bonito(limparDescricao(item.descricao)))
            .setMessage(msg)
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun carregarImagem(img: ImageView, barcode: String, urlSalva: String, descricao: String) {
        // Marca a vista com o código: com RecyclerView a linha é
        // reutilizada, e uma foto que chegar atrasada não pode cair na
        // linha errada. O carregamento em segundo plano confere a marca.
        img.tag = barcode
        // URL já salva: otimiza (wsrv.nl, 200px, WebP) e pede só 104px,
        // que é o dobro dos 52dp da thumb — antes carregava o original.
        val otimizadaSalva = ImageUrl.otimizar(urlSalva, ImageUrl.LARGURA_LISTA)
        if (!otimizadaSalva.isNullOrEmpty()) {
            img.load(otimizadaSalva) {
                size(104, 104)
                placeholder(R.drawable.ic_placeholder_box)
                error(R.drawable.ic_placeholder_box)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
            }
            return
        }
        img.setImageResource(R.drawable.ic_placeholder_box)
        if (barcode.isEmpty()) return
        cacheImg[barcode]?.let {
            if (it.isNotEmpty()) img.load(it) {
                size(104, 104)
                placeholder(R.drawable.ic_placeholder_box)
                error(R.drawable.ic_placeholder_box)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
            }
            return
        }
        // Foto já aprendida no detalhe (ean_cache "I:<descricao>"): usa
        // direto, sem rede. Antes a lista nem consultava esse cache.
        val norm = normDesc(descricao)
        if (norm.isNotEmpty()) {
            imagemAprendida(norm)?.let {
                cacheImg[barcode] = it
                img.load(it) {
                    size(104, 104)
                    placeholder(R.drawable.ic_placeholder_box)
                    error(R.drawable.ic_placeholder_box)
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCachePolicy(CachePolicy.ENABLED)
                }
                return
            }
        }
        // Falha recente (OFF + Beep não acharam foto há menos de 24 h):
        // nem tenta de novo. Antes cada abertura da lista pagava a
        // cadeia inteira outra vez para descobrir o mesmo.
        if (ImagemFalha.foiFalhaRecente(this, ImagemFalha.chaveCodigo(barcode)) ||
            (norm.isNotEmpty() && ImagemFalha.foiFalhaRecente(this, ImagemFalha.chaveDescricao(norm)))) {
            return
        }
        imgPool.execute {
            // ANTES: OFF sequencial (8s) e depois BeepScan 3x (10s + 1,5s
            // de espera entre tentativas) = até 41s por item, numa fila
            // de 1 thread só. AGORA: OFF + Beep em paralelo, 1ª foto
            // vence em até 2,5s, sem repetição.
            val offFuture = CompletableFuture.supplyAsync<String?>({ buscarImagemOffLista(barcode) })
            val beepFuture = CompletableFuture.supplyAsync<String?>({ buscarImagemBeepLista(barcode) })
            var url = ""
            val deadline = android.os.SystemClock.elapsedRealtime() + 2500
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                val beepResult = if (beepFuture.isDone) beepFuture.join() else null
                if (!beepResult.isNullOrEmpty()) { url = beepResult; break }
                val offResult = if (offFuture.isDone) offFuture.join() else null
                if (!offResult.isNullOrEmpty()) { url = offResult; break }
                if (beepFuture.isDone && offFuture.isDone) break
                try { Thread.sleep(50) } catch (_: InterruptedException) {}
            }
            if (url.isNotEmpty()) {
                cacheImg[barcode] = url
                ImagemFalha.limparFalha(this, ImagemFalha.chaveCodigo(barcode))
                if (norm.isNotEmpty()) {
                    ImagemFalha.limparFalha(this, ImagemFalha.chaveDescricao(norm))
                    // Aprende no cache do detalhe: na próxima abertura
                    // a foto vem direto, sem rede (e o detalhe também usa).
                    salvarImagemAprendida(norm, url)
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && img.tag == barcode) img.load(url) {
                        size(104, 104)
                        placeholder(R.drawable.ic_placeholder_box)
                        error(R.drawable.ic_placeholder_box)
                        memoryCachePolicy(CachePolicy.ENABLED)
                        diskCachePolicy(CachePolicy.ENABLED)
                    }
                }
            } else {
                // Nenhuma fonte achou foto: memoriza a falha por 24 h.
                ImagemFalha.registrarFalha(this, ImagemFalha.chaveCodigo(barcode))
                if (norm.isNotEmpty()) {
                    ImagemFalha.registrarFalha(this, ImagemFalha.chaveDescricao(norm))
                }
            }
        }
    }

    /** Descrição normalizada (mesma regra da MainActivity): limpa, tira
     *  stopwords e ORDENA os tokens, para o mesmo produto ter a mesma
     *  chave nos dois mercados. */
    private fun normDesc(d: String): String =
        limparDescricao(d).lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && it !in listOf("un", "unid", "familia") }
            .sorted()
            .joinToString(" ")

    /** Foto aprendida no detalhe, guardada em SharedPreferences "ean_cache". */
    private fun imagemAprendida(norm: String): String? {
        val prefs = getSharedPreferences("ean_cache", MODE_PRIVATE)
        return prefs.getString("I:$norm", null)?.takeIf { it.isNotEmpty() }
    }

    /** Guarda a foto aprendida na lista para o detalhe reutilizar depois. */
    private fun salvarImagemAprendida(norm: String, url: String) {
        getSharedPreferences("ean_cache", MODE_PRIVATE)
            .edit().putString("I:$norm", url).apply()
    }

    /** OFF na lista: ?fields= (186 B vs 24 KB), timeout 3s, .200.jpg + wsrv.nl. */
    private fun buscarImagemOffLista(barcode: String): String? {
        return try {
            val resp = Jsoup.connect("https://world.openfoodfacts.org/api/v2/product/$barcode?fields=image_front_url,status")
                .userAgent("ComparaPreco/2.0 (consulta de precos pessoal)")
                .timeout(3000)
                .ignoreContentType(true)
                .execute()
            val json = org.json.JSONObject(resp.body())
            if (json.optInt("status") == 1) {
                val img = json.optJSONObject("product")?.optString("image_front_url")
                ImageUrl.otimizar(img, ImageUrl.LARGURA_LISTA)
            } else null
        } catch (_: Exception) { null }
    }

    /** BeepScan na lista: 1 tentativa só, timeout 2,5s, .200.jpg + wsrv.nl. */
    private fun buscarImagemBeepLista(barcode: String): String? {
        return try {
            val doc = Jsoup.connect("https://www.beepscan.com/barcode/$barcode")
                .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .timeout(2500)
                .get()
            val bruta = doc.selectFirst("meta[property=og:image]")?.attr("abs:content")
                ?.takeIf { it.startsWith("http") }
                ?: doc.select("img[src]").map { it.attr("abs:src") }
                    .firstOrNull { it.startsWith("http") && !it.endsWith(".svg", ignoreCase = true) && !it.contains("logo", ignoreCase = true) }
            ImageUrl.otimizar(bruta, ImageUrl.LARGURA_LISTA)
        } catch (_: Exception) { null }
    }

    /** Monta o texto da lista e abre o compartilhamento (WhatsApp). */
    private fun enviarLista() {
        val itens = store.todos()
        if (itens.isEmpty()) {
            Toast.makeText(this, "A lista está vazia.", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder("🛒 *MINHA LISTA - COMPARA PREÇO*\n\n")
        itens.forEach { item ->
            sb.append("▪️ *")
            if (item.quantidade > 1) sb.append("x${item.quantidade} ")
            sb.append(bonito(limparDescricao(item.descricao))).append("*\n")
            sb.append(item.mercado).append(" — ").append(item.precoDisplay)
            if (item.quantidade > 1) {
                sb.append(" = ${moeda(item.precoValor * item.quantidade)}")
            }
            if (item.economiaValor > 0) {
                sb.append(" _(economia ${moeda(item.economiaValor * item.quantidade)})_")
            }
            sb.append("\n\n")
        }
        sb.append("💰 *Total: ${moeda(store.totalGeral())}*")
        val economia = store.economiaTotal()
        if (economia > 0) sb.append("\n✅ *Economia: ${moeda(economia)}*")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        // Abre direto no WhatsApp quando instalado (o botão promete
        // "via WhatsApp"); sem ele, cai no seletor de aplicativos.
        try {
            intent.setPackage("com.whatsapp")
            startActivity(intent)
        } catch (_: Exception) {
            intent.setPackage(null)
            startActivity(Intent.createChooser(intent, "Enviar lista"))
        }
    }

    private fun limparDescricao(d: String): String {
        var s = d
        s = Regex("\\s*[-|]\\s*Familia:.*$").replace(s, "")
        s = Regex("\\s+").replace(s, " ").trim()
        s = Regex("\\b(UN|KG|G|GR|ML|L|LT|CX|PCT|PT|UNID)\\s+(UN|KG|G|GR|ML|L|LT|CX|PCT|PT|UNID)\\b")
            .replace(s) { m -> m.groupValues[1] }
        s = Regex("\\s*-\\s*UN$", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("\\s*-\\s*$").replace(s, "")
        return s.trim()
    }

    private fun bonito(d: String): String =
        d.lowercase().split(" ").joinToString(" ") { p ->
            if (p.length <= 2 && p !in listOf("kg", "ml", "cx")) p
            else p.replaceFirstChar { it.uppercase() }
        }

    private fun divisor(): android.view.View {
        val v = android.view.View(this)
        v.setBackgroundColor(0xFF2E3A66.toInt())
        return v
    }

    private fun moeda(v: Double): String = String.format(Locale("pt", "BR"), "R$ %.2f", v)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
