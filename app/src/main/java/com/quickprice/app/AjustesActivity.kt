package com.quickprice.app

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Tela de Ajustes de verdade (v2.29): antes, as mensagens de erro mandavam
 *  "toque em Ajustes", mas a tela não existia.
 *
 *  Mostra a versão do app, o estado dos dois mercados e limpezas seguras
 *  (fotos aprendidas e histórico de preços). Por segurança, NÃO exibe login
 *  nem senha dos mercados, e NÃO apaga a lista de compras nem a configuração
 *  dos mercados. */
class AjustesActivity : AppCompatActivity() {

    private lateinit var txtMercadoAStatus: TextView
    private lateinit var txtMercadoBStatus: TextView
    private lateinit var txtFotosInfo: TextView
    private lateinit var txtHistoricoInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_ajustes)

        findViewById<TextView>(R.id.txtVersao).text =
            "Versão ${BuildConfig.VERSION_NAME} (código ${BuildConfig.VERSION_CODE})"

        // Mercados: nome + estado no momento em que a tela foi aberta
        // (a MainActivity passa o estado; não há login novo aqui).
        // v2.36: o endereço da fonte dos preços fica mascarado com
        // asteriscos — usuário do app não precisa saber de onde vem.
        findViewById<TextView>(R.id.txtMercadoANome).text =
            intent.getStringExtra("nomeA") ?: "Super Carlão"
        findViewById<TextView>(R.id.txtMercadoAUrl).text = "https://••••••••••••••••••••••"
        txtMercadoAStatus = findViewById(R.id.txtMercadoAStatus)
        mostrarStatus(txtMercadoAStatus, intent.getBooleanExtra("conectadoA", false))

        findViewById<TextView>(R.id.txtMercadoBNome).text =
            intent.getStringExtra("nomeB") ?: "Redemarket"
        findViewById<TextView>(R.id.txtMercadoBUrl).text = "https://••••••••••••••••••••••"
        txtMercadoBStatus = findViewById(R.id.txtMercadoBStatus)
        mostrarStatus(txtMercadoBStatus, intent.getBooleanExtra("conectadoB", false))

        txtFotosInfo = findViewById(R.id.txtFotosInfo)
        txtHistoricoInfo = findViewById(R.id.txtHistoricoInfo)
        atualizarContagens()

        findViewById<Button>(R.id.btnReconectar).setOnClickListener {
            setResult(RESULT_OK, Intent().putExtra("reconectar", true))
            finish()
        }

        findViewById<Button>(R.id.btnLimparFotos).setOnClickListener {
            val qtd = fotosAprendidas().size
            if (qtd == 0) {
                Toast.makeText(this, "Não há fotos aprendidas para limpar.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Limpar fotos aprendidas?")
                .setMessage("Remove as $qtd fotos que o app aprendeu com os produtos. As fotos voltam a ser buscadas na próxima consulta — nada da lista de compras é apagado.")
                .setPositiveButton("Limpar") { _, _ ->
                    val removidas = limparFotosAprendidas()
                    atualizarContagens()
                    Toast.makeText(this, "$removidas fotos aprendidas removidas.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        findViewById<Button>(R.id.btnLimparHistorico).setOnClickListener {
            val qtd = HistoricoStore(this).todos().size
            if (qtd == 0) {
                Toast.makeText(this, "O histórico já está vazio.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Limpar histórico de preços?")
                .setMessage("Apaga os $qtd preços guardados (menor/maior preço do cartão e o histórico do toque longo na lista). A lista de compras não é apagada.")
                .setPositiveButton("Limpar") { _, _ ->
                    HistoricoStore(this).limpar()
                    atualizarContagens()
                    Toast.makeText(this, "Histórico de preços apagado.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        findViewById<Button>(R.id.btnVoltar).setOnClickListener { finish() }
    }

    private fun mostrarStatus(tv: TextView, conectado: Boolean) {
        tv.text = if (conectado) "● Conectado" else "● Off-line"
        tv.setTextColor(if (conectado) 0xFF4ADE80.toInt() else 0xFFFBBF24.toInt())
    }

    /** Fotos aprendidas: chaves "I:" (foto por descrição) e "N:" (EAN por
     *  nome) do cache — as chaves "E:" (código interno → EAN) não são foto
     *  e ficam. */
    private fun fotosAprendidas(): List<String> {
        val prefs = getSharedPreferences("ean_cache", MODE_PRIVATE)
        return prefs.all.keys.filter { it.startsWith("I:") || it.startsWith("N:") }
    }

    private fun limparFotosAprendidas(): Int {
        val chaves = fotosAprendidas()
        if (chaves.isEmpty()) return 0
        getSharedPreferences("ean_cache", MODE_PRIVATE).edit().apply {
            chaves.forEach { remove(it) }
            apply()
        }
        return chaves.size
    }

    private fun atualizarContagens() {
        val fotos = fotosAprendidas().size
        txtFotosInfo.text = if (fotos == 0) "Nenhuma foto aprendida guardada."
            else "$fotos fotos aprendidas guardadas no aparelho."
        val regs = HistoricoStore(this).todos().size
        txtHistoricoInfo.text = if (regs == 0) "Histórico de preços vazio."
            else "$regs preços guardados no histórico."
    }
}
