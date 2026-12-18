package com.quickprice.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import coil.load
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Tela "Ofertas dos clubes" (v2.40).
 *
 * As ofertas NÃO são buscadas nos clubes pelo aplicativo: um robô fora do
 * app entra nos clubes (Clube Carlão e Rede Market Plus) com a conta do
 * Felipe, só leitura, e publica a lista pronta em ofertas-clubes.json no
 * repositório. O app apenas baixa esse JSON — nenhuma credencial de clube
 * vai dentro do APK e nenhum usuário precisa ter conta nos clubes.
 *
 * Contrato do JSON: docs/ofertas-clubes.md.
 * Enquanto o robô não publica (ou sem rede), a tela mostra o estado vazio
 * ou a última cópia boa guardada no aparelho.
 */
class OfertasClubesActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var txtEstado: TextView
    private lateinit var spinner: ProgressBar

    private data class Oferta(
        val nome: String,
        val preco: Double?,
        val precoClube: Double?,
        val cashbackPercentual: Double?,
        val cashbackValor: Double?,
        val descontoPercentual: Double?,
        val leve: Int?,
        val pague: Int?,
        val fotoUrl: String?,
        val ean: String?,
        val validade: String?,
        val clube: String = ""
    )

    private data class Clube(val nome: String, val ofertas: List<Oferta>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0A0F1F"))
            isFillViewport = true
        }
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        scroll.addView(container)
        setContentView(scroll)

        container.addView(TextView(this).apply {
            text = "Ofertas dos clubes"
            setTextColor(Color.WHITE)
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        })
        container.addView(TextView(this).apply {
            text = "Carlão e Redemarket juntos, melhores descontos primeiro — sem precisar de conta nos clubes."
            setTextColor(Color.parseColor("#9AA4BF"))
            textSize = 14f
            setPadding(0, dp(4), 0, 0)
        })

        spinner = ProgressBar(this).apply {
            val lp = LinearLayout.LayoutParams(dp(36), dp(36))
            lp.topMargin = dp(24)
            lp.gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = lp
        }
        container.addView(spinner)

        txtEstado = TextView(this).apply {
            setTextColor(Color.parseColor("#9AA4BF"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
            visibility = View.GONE
        }
        container.addView(txtEstado)

        carregar()
    }

    private fun carregar() {
        Thread {
            var json: String? = null
            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder().url(URL_OFERTAS).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) json = resp.body?.string()
                }
            } catch (e: Exception) {
                json = null
            }
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (!json.isNullOrBlank()) {
                prefs.edit().putString(CHAVE_CACHE, json).apply()
            } else {
                // Sem rede ou arquivo ainda não publicado: usa a última
                // cópia boa, se existir.
                json = prefs.getString(CHAVE_CACHE, null)
            }
            val clubes = try {
                if (json.isNullOrBlank()) emptyList() else parse(json!!)
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread { mostrar(clubes) }
        }.start()
    }

    private fun parse(json: String): List<Clube> {
        val raiz = JSONObject(json)
        val arr = raiz.optJSONArray("clubes") ?: return emptyList()
        val clubes = mutableListOf<Clube>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val nomeClube = c.optString("nome").ifBlank {
                when (c.optString("id")) {
                    "carlao" -> "Clube Carlão"
                    "redemarket" -> "Rede Market Plus"
                    else -> "Clube"
                }
            }
            val ofertas = mutableListOf<Oferta>()
            val arrOfertas = c.optJSONArray("ofertas")
            if (arrOfertas != null) {
                for (j in 0 until arrOfertas.length()) {
                    val o = arrOfertas.optJSONObject(j) ?: continue
                    val nome = o.optString("nome").trim()
                    if (nome.isEmpty()) continue
                    ofertas.add(
                        Oferta(
                            nome = nome,
                            preco = o.optDouble("preco").takeIf { !it.isNaN() && it > 0 },
                            precoClube = o.optDouble("precoClube").takeIf { !it.isNaN() && it > 0 },
                            cashbackPercentual = o.optDouble("cashbackPercentual").takeIf { !it.isNaN() && it > 0 },
                            cashbackValor = o.optDouble("cashbackValor").takeIf { !it.isNaN() && it > 0 },
                            descontoPercentual = o.optDouble("descontoPercentual").takeIf { !it.isNaN() && it > 0 },
                            leve = o.optInt("leve").takeIf { it > 0 },
                            pague = o.optInt("pague").takeIf { it > 0 },
                            fotoUrl = o.optString("fotoUrl").trim().ifEmpty { null },
                            ean = o.optString("ean").trim().ifEmpty { null },
                            validade = o.optString("validade").trim().ifEmpty { null },
                            clube = nomeClube
                        )
                    )
                }
            }
            clubes.add(Clube(nomeClube, ofertas))
        }
        return clubes
    }

    private fun mostrar(clubes: List<Clube>) {
        spinner.visibility = View.GONE
        val total = clubes.sumOf { it.ofertas.size }
        if (total == 0) {
            txtEstado.text = "Ofertas dos clubes em breve.\n" +
                "Sem ofertas no momento — assim que a lista for publicada, " +
                "ela aparece aqui sozinha, sem precisar atualizar o aplicativo."
            txtEstado.visibility = View.VISIBLE
            return
        }
        txtEstado.visibility = View.GONE
        // v2.57 (pedido do Felipe): os dois clubes intercalados numa
        // lista só, melhores descontos primeiro, selo do clube no card.
        val todas = clubes.flatMap { it.ofertas }.sortedWith(
            compareByDescending<Oferta> { descontoEfetivo(it) }
                .thenBy { it.precoClube ?: Double.MAX_VALUE }
                .thenBy { it.nome.lowercase() }
        )
        for (oferta in todas) {
            container.addView(cartaoOferta(oferta))
        }
    }

    private fun cartaoOferta(oferta: Oferta): View {
        val linha = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_card_normal)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
            isClickable = oferta.ean != null
            isFocusable = oferta.ean != null
        }

        val foto = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Foto de ${oferta.nome}"
            setImageResource(R.drawable.ic_placeholder_box)
        }
        if (!oferta.fotoUrl.isNullOrBlank()) {
            foto.load(oferta.fotoUrl) {
                placeholder(R.drawable.ic_placeholder_box)
                error(R.drawable.ic_placeholder_box)
                crossfade(true)
            }
        }
        linha.addView(foto)

        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(12)
            layoutParams = lp
        }
        if (oferta.clube.isNotBlank()) {
            val corClube = if (oferta.clube.contains("Carl")) "#F59E0B" else "#38BDF8"
            textos.addView(TextView(this).apply {
                text = oferta.clube
                setTextColor(Color.parseColor(corClube))
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(2))
            })
        }
        textos.addView(TextView(this).apply {
            text = oferta.nome
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        })

        val precos = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        if (oferta.preco != null) {
            precos.addView(TextView(this).apply {
                text = formatarPreco(oferta.preco)
                setTextColor(Color.parseColor("#9AA4BF"))
                textSize = 14f
                if (oferta.precoClube != null) {
                    paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                }
            })
        }
        if (oferta.precoClube != null) {
            precos.addView(TextView(this).apply {
                text = formatarPreco(oferta.precoClube)
                setTextColor(Color.parseColor("#4ADE80"))
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(10), 0, 0, 0)
            })
            precos.addView(TextView(this).apply {
                text = " no clube"
                setTextColor(Color.parseColor("#4ADE80"))
                textSize = 13f
            })
        }
        // Sem preço de clube, a oferta costuma ser cashback ou leve/pague
        // (Stella/Spaten/Brahma): mostrar o benefício em vez de cartão vazio.
        val beneficio = when {
            oferta.precoClube != null -> null
            oferta.cashbackPercentual != null ->
                "${formatarPercentual(oferta.cashbackPercentual)} de cashback no clube"
            oferta.cashbackValor != null ->
                "${formatarPreco(oferta.cashbackValor)} de cashback no clube"
            oferta.leve != null && oferta.pague != null && oferta.leve > oferta.pague ->
                "Leve ${oferta.leve} pague ${oferta.pague} no clube"
            oferta.descontoPercentual != null ->
                "${formatarPercentual(oferta.descontoPercentual)} de desconto no clube"
            else -> null
        }
        if (beneficio != null) {
            precos.addView(TextView(this).apply {
                text = beneficio
                setTextColor(Color.parseColor("#4ADE80"))
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(if (oferta.preco != null) dp(10) else 0, 0, 0, 0)
            })
        }
        textos.addView(precos)

        if (!oferta.validade.isNullOrBlank()) {
            textos.addView(TextView(this).apply {
                text = "Válido até ${formatarValidade(oferta.validade)}"
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 13f
                setPadding(0, dp(2), 0, 0)
            })
        }
        linha.addView(textos)

        if (oferta.ean != null) {
            // Tocar numa oferta com código de barras abre a comparação
            // normal dos dois mercados para esse produto.
            linha.setOnClickListener {
                val intent = Intent(this, MainActivity::class.java).apply {
                    putExtra(MainActivity.EXTRA_CODIGO_CONSULTA, oferta.ean)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            }
        }
        return linha
    }

    /** Desconto efetivo em % p/ ordenar: preço clube, desconto/cashback
     *  percentual, cashback em valor sobre o preço, leve/pague. Sem
     *  desconto conhecido = 0 (vai pro fim). */
    private fun descontoEfetivo(o: Oferta): Double {
        val candidatos = mutableListOf<Double>()
        if (o.preco != null && o.precoClube != null && o.preco > 0 && o.precoClube < o.preco)
            candidatos.add((o.preco - o.precoClube) / o.preco * 100)
        o.descontoPercentual?.let { candidatos.add(it) }
        o.cashbackPercentual?.let { candidatos.add(it) }
        if (o.cashbackValor != null && o.preco != null && o.preco > 0)
            candidatos.add(o.cashbackValor / o.preco * 100)
        if (o.leve != null && o.pague != null && o.leve > o.pague)
            candidatos.add((o.leve - o.pague).toDouble() / o.leve * 100)
        return candidatos.maxOrNull() ?: 0.0
    }

    private fun formatarPercentual(valor: Double): String =
        if (valor == valor.toLong().toDouble()) "${valor.toLong()}%"
        else String.format(Locale("pt", "BR"), "%.1f%%", valor)

    private fun formatarPreco(valor: Double): String =
        String.format(Locale("pt", "BR"), "R$ %.2f", valor)

    /** Aceita "2026-12-17" ou "2026-12-17T23:59:59-03:00" e mostra dd/MM. */
    private fun formatarValidade(validade: String): String {
        val m = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(validade.trim())
        return if (m != null) "${m.groupValues[3]}/${m.groupValues[2]}" else validade
    }

    private fun dp(valor: Int): Int = (valor * resources.displayMetrics.density).toInt()

    companion object {
        private const val URL_OFERTAS =
            "https://raw.githubusercontent.com/badalipe/ComparaPreco-projeto/main/ofertas-clubes.json"
        private const val PREFS = "ofertas_clubes"
        private const val CHAVE_CACHE = "ultimo_json_bom"
    }
}
