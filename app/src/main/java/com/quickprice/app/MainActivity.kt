package com.quickprice.app

import android.content.Intent
import android.animation.ObjectAnimator
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.abs
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebSettings
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import coil.dispose
import coil.load
import coil.request.CachePolicy
import coil.size.Scale
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FileOutputStream
import java.io.IOException
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.widget.ProgressBar
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : AppCompatActivity() {
    // Pool grande evita saturação com múltiplas tentativas de código + imagem + fallback.
    private val pool = Executors.newFixedThreadPool(8)
    // Threads dedicadas: pré-busca de imagem não compete com preço nem fallback.
    private val imagePool = Executors.newSingleThreadExecutor()
    private val offPool = Executors.newFixedThreadPool(2)
    private val beepPool = Executors.newFixedThreadPool(2)
    // Flag para evitar busca duplicada de imagem enquanto uma já está em andamento.
    @Volatile private var imagemPreEmAndamento = false
    private lateinit var store: MarketStore
    private lateinit var userAgent: String

    private lateinit var txtStatus: TextView
    private lateinit var txtStatusIcon: TextView
    private lateinit var statusSpinner: ProgressBar
    private lateinit var statusRow: View
    // v2.54: tela de abertura bloqueante enquanto a conexão inicial
    // não termina (pedido do Felipe). Só na abertura: reconexões
    // depois usam só o indicador do topo, sem travar a tela.
    private lateinit var splashConexao: View
    private val splashHandler = Handler(Looper.getMainLooper())
    private var splashInicialPendente = true
    private val splashTimeout = Runnable { esconderSplashConexao() }
    private lateinit var btnAjustes: Button
    private lateinit var txtProduto: TextView
    private lateinit var txtCodigo: TextView
    private lateinit var txtDiff: TextView
    private lateinit var cardA: LinearLayout
    private lateinit var cardB: LinearLayout
    private lateinit var nomeA: TextView
    private lateinit var nomeB: TextView
    private lateinit var precoA: TextView
    private lateinit var precoB: TextView
    // v2.29: R$/kg (ou R$/L) e menor/maior preço do histórico, abaixo do preço de cada cartão.
    private lateinit var txtUnitarioA: TextView
    private lateinit var txtUnitarioB: TextView
    private lateinit var txtMinMaxA: TextView
    private lateinit var txtMinMaxB: TextView
    private lateinit var tagPlusA: LinearLayout
    private lateinit var tagPlusB: LinearLayout
    private lateinit var cheioA: TextView
    private lateinit var cheioB: TextView
    private lateinit var valorPlusA: TextView
    private lateinit var valorPlusB: TextView
    private lateinit var rotuloPlusA: TextView
    private lateinit var rotuloPlusB: TextView
    // Caixa preta do Plus (1ª linha da etiqueta) e caixas do ELO (verde
    // escuro): boxEloA/B fica na 1ª linha quando só há ELO; linhaEloA/B
    // é a 2ª linha, quando há Plus E ELO juntos.
    private lateinit var boxPlusA: LinearLayout
    private lateinit var boxPlusB: LinearLayout
    private lateinit var boxEloA: LinearLayout
    private lateinit var boxEloB: LinearLayout
    private lateinit var valorEloA: TextView
    private lateinit var valorEloB: TextView
    private lateinit var linhaEloA: LinearLayout
    private lateinit var linhaEloB: LinearLayout
    private lateinit var valorElo2A: TextView
    private lateinit var valorElo2B: TextView
    private lateinit var seloA: TextView
    private lateinit var seloB: TextView
    private lateinit var logoA: ImageView
    private lateinit var logoB: ImageView
    private lateinit var imgProduto: ImageView
    private lateinit var imgBackdrop: ImageView
    private lateinit var imgProdutoGlow: ImageView
    private lateinit var txtFotoIlustrativa: TextView
    private lateinit var edtCodigo: EditText
    // v2.31: sugestões ao digitar na busca por nome (ver agendarSugestoes).
    private lateinit var listaSugestoes: LinearLayout
    private val sugestoesHandler = Handler(Looper.getMainLooper())
    private var sugestoesRunnable: Runnable? = null
    // Sequência das sugestões: cada tecla/esconder invalida a busca
    // anterior, para um resultado velho nunca sobrescrever o novo.
    private var sugestoesSeq = 0
    // A tela rolou para mostrar as sugestões: ao consultar, volta ao
    // topo para os cartões do resultado aparecerem.
    private var sugestoesDeslocouTela = false
    private lateinit var btnScan: View
    private lateinit var btnSalvar: View
    private lateinit var btnLista: Button
    private lateinit var btnVoz: View
    private lateinit var rootContainer: View
    private lateinit var mainContent: LinearLayout
    private lateinit var mainScrollView: ScrollView
    private lateinit var productImageFrame: View
    private lateinit var imgSkeleton: View
    private lateinit var txtCredito: TextView
    private var lookupRequestId = 0
    // Estado da consulta em andamento (streaming): cada mercado preenche
    // o seu resultado quando responde; a renderização final roda uma
    // única vez, quando os dois já chegaram (ver receberResultadoMercado).
    private var consultaCodigo = ""
    private var consultaResA: Result<PriceLookupResult>? = null
    private var consultaResB: Result<PriceLookupResult>? = null
    private var consultaFinalizada = false
    private var consultaEnquadrada = false

    /** Achado de busca por nome: o código interno vale SÓ no mercado
     *  de origem — dois mercados podem reutilizar o mesmo código para
     *  produtos diferentes (6231 é tomate no Carlão e farofa no
     *  Redemarket). Por isso o seletor guarda o mercado junto com o
     *  código, em vez de juntar tudo num mapa por código (o
     *  putIfAbsent antigo descartava um dos dois). */
    private data class Achado(
        val ehB: Boolean, val codigo: String, val descricao: String,
        // v2.35: foto que a plataforma já mostra na linha da busca —
        // era descartada, e sem EAN a consulta por nome ficava sem foto.
        val imagem: String? = null
    )
    private lateinit var listaStore: ListaComprasStore
    private lateinit var historicoStore: HistoricoStore
    private var ultimoItem: ItemLista? = null
    @Volatile private var ultimaImagem: String? = null
    // v2.35: foto/descrição da entrada escolhida na busca por nome.
    @Volatile private var fotoOrigemConsulta: String? = null
    @Volatile private var descricaoOrigemConsulta: String? = null

    // Anti-disparo-duplo da busca
    private var ultimaConsulta = ""
    private var ultimaConsultaHora = 0L
    // EAN aprendido por código interno (foto funciona mesmo buscando pelo código do mercado)
    private lateinit var eanCache: MutableMap<String, String>

    @Volatile private var clientA: CartazFacilClient? = null
    @Volatile private var clientB: CartazFacilClient? = null
    // v2.44: usuário do rodízio com que o clientB está logado agora —
    // se a sessão cair, o próximo login pula para o usuário seguinte.
    @Volatile private var usuarioAtualB: String? = null
    // Última tentativa de reconexão por mercado (ver reconectarMercado):
    // sem o intervalo, cada consulta com o mercado fora custaria
    // segundos tentando logar de novo.
    @Volatile private var ultimaReconexaoA = 0L
    @Volatile private var ultimaReconexaoB = 0L
    @Volatile private var busyLogin = false
    @Volatile private var imagemToken = 0
    @Volatile private var imageLookupFuture: Future<*>? = null
    private val skeletonAnimations = mutableMapOf<View, ObjectAnimator>()
    private val skeletonTexts = mutableMapOf<TextView, CharSequence>()
    private val skeletonColors = mutableMapOf<TextView, android.content.res.ColorStateList>()
    private var soundPool: SoundPool? = null
    private var bipId = 0
    private var alertaId = 0
    // Atualização forçada do app (version.json no GitHub)
    private var ultimaVerificacaoAtualizacao = 0L
    private var atualizacaoIgnoradaAte = 0L
    private var updateDialog: AlertDialog? = null
    // Tentativas de download da atualização nesta sessão (nova tentativa automática).
    private var tentativasDownloadAtualizacao = 0
    // v2.65: download da atualização em segundo plano enquanto o
    // banner está na tela — clicar em atualizar já abre o instalador.
    @Volatile private var baixandoAtualizacaoCodigo = 0
    @Volatile private var atualizacaoProntaCodigo = 0
    private var cestaA = 0.0
    private var cestaB = 0.0
    private lateinit var txtCesta: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_main)
        // v2.47: lista de fotos verificadas por EAN (fotos.json),
        // baixada em segundo plano ao abrir — penúltimo recurso de foto.
        FotosRemotas.atualizar(this)
        // v2.62: banco de fotos offline (embutidas no APK + baixadas
        // da internet e guardadas no aparelho) — índice em segundo
        // plano para o primeiro bip já mostrar a foto na hora.
        FotosEmbutidas.preparar(this)
        store = MarketStore(this)
        eanCache = carregarEanCache()
        // v2.28: limpa as fotos aprendidas envenenadas pela colisão de
        // código (6231: tomate no Carlão, farofa no Redemarket) — a foto
        // da farofa foi gravada sob a chave do tomate e repetia em toda
        // consulta. Só essas chaves + os "E:" antigos (código sem
        // mercado, ambíguos por construção): o resto do cache aprendido
        // é legítimo e continua valendo. Idempotente: sem as chaves,
        // nada é removido e nada é regravado.
        run {
            val envenenadas = listOf("I:kg tomate", "I:kg kg tomate", "N:kg tomate", "N:kg kg tomate")
            var mudou = false
            envenenadas.forEach { if (eanCache.remove(it) != null) mudou = true }
            eanCache.keys.filter { it.startsWith("E:") && !it.startsWith("E:A:") && !it.startsWith("E:B:") }
                .toList().forEach { eanCache.remove(it); mudou = true }
            if (mudou) salvarEanCache()
        }
        userAgent = WebSettings.getDefaultUserAgent(applicationContext)
        soundPool = SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build().also {
                bipId = it.load(this, R.raw.bip, 1)
                alertaId = it.load(this, R.raw.alert, 1)
            }

        txtStatus = findViewById(R.id.txtStatus)
        txtStatusIcon = findViewById(R.id.txtStatusIcon)
        statusSpinner = findViewById(R.id.statusSpinner)
        statusRow = findViewById(R.id.statusRow)
        splashConexao = findViewById(R.id.splashConexao)
        btnAjustes = findViewById(R.id.btnAjustes)
        // v2.29: a tela de Ajustes existe de verdade — o indicador de
        // conexão abre ela (antes dizia "toque em Ajustes" sem ter para
        // onde ir) e a engrenagem no topo também.
        val abrirAjustesListener = View.OnClickListener { abrirAjustes() }
        statusRow.setOnClickListener(abrirAjustesListener)
        btnAjustes.setOnClickListener(abrirAjustesListener)
        txtCesta = findViewById(R.id.txtCesta)
        txtCesta.setOnLongClickListener {
            cestaA = 0.0; cestaB = 0.0
            atualizarCesta()
            Toast.makeText(this, "Cesta zerada.", Toast.LENGTH_SHORT).show()
            true
        }
        txtProduto = findViewById(R.id.txtProduto)
        txtCodigo = findViewById(R.id.txtCodigo)
        txtDiff = findViewById(R.id.txtDiff)
        cardA = findViewById(R.id.cardA)
        cardB = findViewById(R.id.cardB)
        nomeA = findViewById(R.id.nomeA)
        nomeB = findViewById(R.id.nomeB)
        precoA = findViewById(R.id.precoA)
        precoB = findViewById(R.id.precoB)
        txtUnitarioA = findViewById(R.id.txtUnitarioA)
        txtUnitarioB = findViewById(R.id.txtUnitarioB)
        txtMinMaxA = findViewById(R.id.txtMinMaxA)
        txtMinMaxB = findViewById(R.id.txtMinMaxB)
        tagPlusA = findViewById(R.id.tagPlusA)
        tagPlusB = findViewById(R.id.tagPlusB)
        cheioA = findViewById(R.id.cheioA)
        cheioB = findViewById(R.id.cheioB)
        valorPlusA = findViewById(R.id.valorPlusA)
        valorPlusB = findViewById(R.id.valorPlusB)
        rotuloPlusA = findViewById(R.id.rotuloPlusA)
        rotuloPlusB = findViewById(R.id.rotuloPlusB)
        boxPlusA = findViewById(R.id.boxPlusA)
        boxPlusB = findViewById(R.id.boxPlusB)
        boxEloA = findViewById(R.id.boxEloA)
        boxEloB = findViewById(R.id.boxEloB)
        valorEloA = findViewById(R.id.valorEloA)
        valorEloB = findViewById(R.id.valorEloB)
        linhaEloA = findViewById(R.id.linhaEloA)
        linhaEloB = findViewById(R.id.linhaEloB)
        valorElo2A = findViewById(R.id.valorElo2A)
        valorElo2B = findViewById(R.id.valorElo2B)
        seloA = findViewById(R.id.seloA)
        seloB = findViewById(R.id.seloB)
        logoA = findViewById(R.id.logoA)
        logoB = findViewById(R.id.logoB)
        imgProduto = findViewById(R.id.imgProduto)
        imgBackdrop = findViewById(R.id.imgBackdrop)
        imgProdutoGlow = findViewById(R.id.imgProdutoGlow)
        txtFotoIlustrativa = findViewById(R.id.txtFotoIlustrativa)
        edtCodigo = findViewById(R.id.edtCodigo)
        listaSugestoes = findViewById(R.id.listaSugestoes)
        btnScan = findViewById(R.id.btnScan)
        btnSalvar = findViewById(R.id.btnSalvar)
        btnLista = findViewById(R.id.btnLista)
        btnVoz = findViewById(R.id.btnVoz)
        rootContainer = findViewById(R.id.rootContainer)
        mainContent = findViewById(R.id.mainContent)
        mainScrollView = findViewById(R.id.mainScrollView)
        productImageFrame = findViewById(R.id.productImageFrame)
        imgSkeleton = findViewById(R.id.imgSkeleton)
        txtCredito = findViewById(R.id.txtCredito)
        // Mostra a versão instalada no rodapé — útil para suporte e para
        // o usuário saber que está na versão mais recente.
        txtCredito.text = "Desenvolvido por Encarregado Felipe Farizeli · v${BuildConfig.VERSION_NAME}"
        configurarInsetsEdgeToEdge()
        btnVoz.setOnClickListener { iniciarVoz() }
        listaStore = ListaComprasStore.obter(this)
        historicoStore = HistoricoStore(this)

        btnSalvar.setOnClickListener { salvarNaLista() }
        btnLista.setOnClickListener { startActivity(Intent(this, ListaActivity::class.java)) }
        // v2.40: tela de ofertas dos clubes (lista publicada pelo robô
        // fora do app; nenhum usuário precisa de conta nos clubes).
        findViewById<Button>(R.id.btnClubes).setOnClickListener {
            startActivity(Intent(this, OfertasClubesActivity::class.java))
        }
        // v2.40: tocar numa oferta com EAN volta para cá já consultando.
        intent?.getStringExtra(EXTRA_CODIGO_CONSULTA)?.takeIf { it.isNotBlank() }?.let {
            edtCodigo.setText(it)
            consultar(it)
        }
        atualizarBadgeLista()

        // Botões flutuantes: cada um arrasta separadamente
        tornarArrastavel(btnSalvar, btnSalvar)
        tornarArrastavel(btnScan, btnScan)

        btnScan.setOnClickListener { abrirScanner() }
        edtCodigo.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                consultar(edtCodigo.text.toString())
                true
            } else false
        }
        // v2.31: sugestões ao digitar — só na busca por nome (texto não
        // numérico); código de barras digitado não mostra nada.
        edtCodigo.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { agendarSugestoes() }
        })

        val ma = store.mercadoA()
        val mb = store.mercadoB()
        nomeA.text = ma.nome
        nomeB.text = mb.nome
        aplicarLogo(logoA, ma.baseUrl)
        aplicarLogo(logoB, mb.baseUrl)
        conectarTudo()
        verificarOfertasDoDia()
        verificarAtualizacao()
        // v2.34: download automático em segundo plano + notificação.
        UpdateWorker.agendar(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7001
            )
        }
        // Registro anônimo de uso para o painel (só conta quem entrou no
        // app depois do desbloqueio; nunca trava a abertura).
        UsageReporter.report(this)
    }

    private fun configurarInsetsEdgeToEdge() {
        val scanParams = btnScan.layoutParams as ViewGroup.MarginLayoutParams
        val scanEnd = scanParams.marginEnd
        val scanBottom = scanParams.bottomMargin
        val saveParams = btnSalvar.layoutParams as ViewGroup.MarginLayoutParams
        val saveEnd = saveParams.marginEnd
        val saveBottom = saveParams.bottomMargin
        val creditParams = txtCredito.layoutParams as ViewGroup.MarginLayoutParams
        val creditBottom = creditParams.bottomMargin

        EdgeToEdge.applyInsets(rootContainer) { insets, imeInsets ->
            val contentBottom = maxOf(insets.bottom, imeInsets.bottom)
            mainContent.setPadding(insets.left, insets.top, insets.right, contentBottom)

            scanParams.marginEnd = scanEnd + insets.right
            scanParams.bottomMargin = scanBottom + insets.bottom
            btnScan.layoutParams = scanParams

            saveParams.marginEnd = saveEnd + insets.right
            saveParams.bottomMargin = saveBottom + insets.bottom
            btnSalvar.layoutParams = saveParams

            creditParams.bottomMargin = creditBottom + insets.bottom
            txtCredito.layoutParams = creditParams
        }
    }

    private fun aplicarLogo(img: ImageView, baseUrl: String) {
        val res = when {
            baseUrl.contains("carlaosupermercados", ignoreCase = true) -> R.drawable.logo_supercarlao
            baseUrl.contains("rmarket", ignoreCase = true) -> R.drawable.logo_redemarket
            else -> null
        }
        if (res == null) img.visibility = View.GONE else {
            img.visibility = View.VISIBLE
            img.setImageResource(res)
        }
    }

    private fun conectarTudo() {
        if (busyLogin) return
        busyLogin = true
        if (splashInicialPendente) {
            splashConexao.visibility = View.VISIBLE
            // Segurança: sem rede a conexão pode demorar; em 15s a
            // tela some e o app abre normal (indicador mostra o estado).
            splashHandler.removeCallbacks(splashTimeout)
            splashHandler.postDelayed(splashTimeout, 15_000L)
        }
        btnScan.isEnabled = false
        atualizarIndicadorConexao()
        val ma = store.mercadoA()
        val mb = store.mercadoB()
        pool.execute {
            val a = runCatching { CartazFacilClient(userAgent, ma.baseUrl).also { it.login(ma.usuario, ma.senha) } }
            val b = loginComRodizio(mb, ehB = true)
            clientA = a.getOrNull()
            clientB = b.getOrNull()
            runOnUiThread {
                busyLogin = false
                btnScan.isEnabled = true
                esconderSplashConexao()
                atualizarIndicadorConexao()
            }
        }
    }

    /** Some com a tela de abertura (conexão terminou, sucesso ou
     *  falha, ou timeout de segurança). Idempotente. */
    private fun esconderSplashConexao() {
        splashInicialPendente = false
        splashHandler.removeCallbacks(splashTimeout)
        if (::splashConexao.isInitialized) splashConexao.visibility = View.GONE
    }

    /** Indicador de conexão no topo: sem nomes de mercado — só o estado.
     *  Girando enquanto conecta; "✓" verde + "Conectado" quando os dois
     *  estão prontos para escanear; "!" âmbar quando um mercado está
     *  off-line (o app continua funcionando com o outro). */
    private fun atualizarIndicadorConexao() {
        when {
            busyLogin -> {
                statusSpinner.visibility = View.VISIBLE
                txtStatusIcon.visibility = View.GONE
                txtStatus.text = "Conectando…"
            }
            clientA != null && clientB != null -> {
                statusSpinner.visibility = View.GONE
                txtStatusIcon.visibility = View.VISIBLE
                txtStatusIcon.text = "✓"
                txtStatusIcon.setTextColor(0xFF4ADE80.toInt())
                txtStatus.text = "Conectado"
            }
            clientA != null || clientB != null -> {
                statusSpinner.visibility = View.GONE
                txtStatusIcon.visibility = View.VISIBLE
                txtStatusIcon.text = "!"
                txtStatusIcon.setTextColor(0xFFFBBF24.toInt())
                txtStatus.text = "1 mercado off-line"
            }
            else -> {
                statusSpinner.visibility = View.GONE
                txtStatusIcon.visibility = View.VISIBLE
                txtStatusIcon.text = "!"
                txtStatusIcon.setTextColor(0xFFF87171.toInt())
                txtStatus.text = "Sem conexão — toque em Ajustes"
            }
        }
    }

    /** Abre a tela de Ajustes (v2.29) com o estado atual dos mercados.
     *  Se o usuário pedir para reconectar por lá, a reconexão volta em
     *  onActivityResult (REQ_AJUSTES). */
    private fun abrirAjustes() {
        val ma = store.mercadoA()
        val mb = store.mercadoB()
        val intent = Intent(this, AjustesActivity::class.java).apply {
            putExtra("nomeA", ma.nome)
            putExtra("urlA", ma.baseUrl)
            putExtra("conectadoA", clientA != null)
            putExtra("nomeB", mb.nome)
            putExtra("urlB", mb.baseUrl)
            putExtra("conectadoB", clientB != null)
        }
        startActivityForResult(intent, REQ_AJUSTES)
    }

    /** Placeholder pulsante sem biblioteca externa: mantém a interface reativa durante a consulta. */
    private fun iniciarSkeleton(view: View) {
        view.visibility = View.VISIBLE
        if (skeletonAnimations.containsKey(view)) return
        val animator = ObjectAnimator.ofFloat(view, View.ALPHA, 0.38f, 0.82f).apply {
            duration = 720L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        skeletonAnimations[view] = animator
        animator.start()
    }

    private fun pararSkeleton(view: View) {
        pararAnimacaoSkeleton(view)
        view.visibility = View.GONE
    }

    private fun pararAnimacaoSkeleton(view: View) {
        skeletonAnimations.remove(view)?.cancel()
        view.alpha = 1f
    }

    private fun iniciarSkeletonDados() {
        listOf(txtProduto, precoA, precoB).forEach { textView ->
            skeletonTexts.putIfAbsent(textView, textView.text)
            skeletonColors.putIfAbsent(textView, textView.textColors)
            textView.text = "      "
            textView.setTextColor(android.graphics.Color.TRANSPARENT)
            textView.setBackgroundResource(R.drawable.bg_skeleton)
            iniciarSkeleton(textView)
        }
        // A etiqueta Plus é do produto anterior: esconde até o novo
        // resultado chegar (mostrarResultado decide se mostra de novo).
        tagPlusA.visibility = View.GONE
        tagPlusB.visibility = View.GONE
        // v2.29: as linhas extras (R$/kg, menor/maior) também são do
        // produto anterior — esconde até o novo resultado chegar.
        txtUnitarioA.visibility = View.GONE
        txtUnitarioB.visibility = View.GONE
        txtMinMaxA.visibility = View.GONE
        txtMinMaxB.visibility = View.GONE
    }

    private fun pararSkeletonDados() {
        listOf(txtProduto, precoA, precoB).forEach { textView ->
            pararAnimacaoSkeleton(textView)
            textView.background = null
            skeletonColors.remove(textView)?.let(textView::setTextColor)
            // v2.58: nunca restaurar o texto anterior — o preço do
            // produto passado não pode reaparecer no cartão novo
            // (6231 tomate mostrando o R$ 18,99 do iogurte anterior).
            // Quem escreve o texto é mostrarResultado, sempre a
            // partir do resultado da consulta atual.
            skeletonTexts.remove(textView)
            textView.text = ""
        }
    }

    /** Para o skeleton de um TextView só (renderização parcial): o cartão
     *  do mercado que ainda não respondeu continua pulsando. Sem efeito
     *  quando o skeleton dele já parou (mapas vazios). */
    private fun pararSkeletonDe(textView: TextView) {
        pararAnimacaoSkeleton(textView)
        textView.background = null
        skeletonColors.remove(textView)?.let(textView::setTextColor)
        // v2.58: idem pararSkeletonDados — sem restaurar texto antigo.
        skeletonTexts.remove(textView)
        textView.text = ""
    }

    private fun cancelarBuscaImagem() {
        imagemToken++
        imagemPreEmAndamento = false
        imageLookupFuture?.cancel(true)
        imageLookupFuture = null
        if (::imgProduto.isInitialized) imgProduto.dispose()
        if (::imgProdutoGlow.isInitialized) imgProdutoGlow.dispose()
        if (::imgBackdrop.isInitialized) imgBackdrop.dispose()
    }

    /** Consulta por código. origemEhB = mercado de origem do código
     *  (quando a consulta veio do seletor de busca por nome) ou null
     *  (digitado/escaneado direto, sem origem conhecida). */
    private fun consultar(codigo: String, origemEhB: Boolean? = null) {
        val limpo = codigo.trim()
        if (limpo.isEmpty()) return
        esconderSugestoes(voltarAoTopo = true)
        // Alguns teclados disparam ENTER + "pesquisar" juntos; ignora o duplo
        val agora = System.currentTimeMillis()
        if (limpo == ultimaConsulta && agora - ultimaConsultaHora < 1200) return
        ultimaConsulta = limpo
        ultimaConsultaHora = agora
        val requestId = ++lookupRequestId
        if (origemEhB == null) {
            fotoOrigemConsulta = null
            descricaoOrigemConsulta = null
        }
        cancelarBuscaImagem()
        encerrarEntrada()
        if (!limpo.all { it.isDigit() }) { pesquisarPorNome(limpo); return }
        val ca = clientA
        val cb = clientB
        if (ca == null && cb == null) {
            // Os dois logins falharam na abertura do app (ex.: sem
            // internet na hora): tenta conectar de novo em background,
            // em vez de só avisar e deixar os dois mercados mortos
            // até o app ser fechado e reaberto.
            conectarTudo()
            Toast.makeText(this, "Reconectando aos mercados, tente de novo em instantes.", Toast.LENGTH_SHORT).show()
            return
        }
        // Durante a consulta o indicador fica em "Conectado" — o
        // carregamento já é mostrado pelos skeletons dos cartões.
        btnScan.isEnabled = false
        iniciarSkeletonDados()
        iniciarSkeleton(imgSkeleton)
        btnSalvar.visibility = View.GONE
        ultimoItem = null
        // Sem isso, o item novo herdava a foto do produto anterior quando
        // a busca da foto dele não achava nada (mostrarResultado monta o
        // ultimoItem com a ultimaImagem ainda da consulta passada).
        ultimaImagem = null
        txtDiff.text = ""
        // v2.62: foto offline na hora do bip — se o EAN tem foto
        // embutida ou já guardada no aparelho, ela aparece antes de
        // qualquer preço voltar dos mercados. Se nenhum mercado
        // achar o produto, mostrarResultado limpa a foto.
        if (eanValido(limpo)) {
            FotosEmbutidas.caminhoPara(this, limpo)?.let { mostrarImagem(it) }
        }

        val configA = store.mercadoA()
        val configB = store.mercadoB()
        // Streaming: cada mercado mostra o preço assim que responder, sem
        // esperar o outro nem o fallback por nome (ver
        // receberResultadoMercado). O estado fica guardado em
        // consultaResA/B até os dois chegarem.
        consultaCodigo = limpo
        consultaResA = null
        consultaResB = null
        consultaFinalizada = false
        consultaEnquadrada = false
        when (origemEhB) {
            // Consulta direta: os dois mercados pelo código, com a trava
            // de colisão no final (ver resolverColisaoCodigo).
            null -> {
                lancarConsultaMercado(requestId, limpo, ehB = false, ca, configA)
                lancarConsultaMercado(requestId, limpo, ehB = true, cb, configB)
            }
            // Veio do seletor: o código só vale no mercado de origem.
            // O outro mercado recebe uma falha "não encontrado" de
            // propósito e é resolvido pelo fallback por nome, com a
            // descrição do produto de origem (ver
            // aplicarFallbackPorNome) — nunca pelo mesmo código.
            false -> {
                lancarConsultaMercado(requestId, limpo, ehB = false, ca, configA)
                lancarFalhaPorOrigem(requestId, limpo, ehB = true)
            }
            true -> {
                lancarFalhaPorOrigem(requestId, limpo, ehB = false)
                lancarConsultaMercado(requestId, limpo, ehB = true, cb, configB)
            }
        }
    }

    /** Consulta a partir do seletor de busca por nome: o código é do
     *  mercado de origem da entrada escolhida. */
    private fun consultarComOrigem(codigo: String, origemEhB: Boolean) {
        edtCodigo.setText(codigo)
        consultar(codigo, origemEhB)
    }

    /** v2.35: idem, guardando a foto que a plataforma já mostrava na
     *  linha escolhida — sem EAN, é ela que preenche o cartão. */
    private fun consultarComOrigem(achado: Achado) {
        fotoOrigemConsulta = achado.imagem
        descricaoOrigemConsulta = achado.descricao
        consultarComOrigem(achado.codigo, achado.ehB)
    }

    /** Mercado que NÃO é a origem do código: não consulta por código
     *  (o código interno é do outro mercado e pode ser outro produto
     *  lá — 6231 é tomate no Carlão e farofa no Redemarket). Entrega
     *  uma falha "não encontrado" para o fallback por nome resolver
     *  esse mercado pela descrição do produto de origem. */
    private fun lancarFalhaPorOrigem(requestId: Int, codigo: String, ehB: Boolean) {
        runOnUiThread {
            if (requestId != lookupRequestId || isFinishing || isDestroyed) return@runOnUiThread
            receberResultadoMercado(requestId, codigo, ehB, Result.failure(ProductNotFoundException()))
        }
    }

    /** Dispara a consulta de um mercado em background; quando o resultado
     *  chega, entrega na thread da interface (ver receberResultadoMercado). */
    private fun lancarConsultaMercado(
        requestId: Int,
        codigo: String,
        ehB: Boolean,
        client: CartazFacilClient?,
        cfg: MercadoConfig
    ) {
        CompletableFuture.supplyAsync(
            { consultarSeguro(client, cfg, codigo) }, pool
        ).whenComplete { resultado, erro ->
            val res = if (erro != null) {
                Result.failure<PriceLookupResult>(erro.cause ?: erro)
            } else {
                resultado ?: Result.failure<PriceLookupResult>(
                    IllegalStateException("Falha ao consultar preços")
                )
            }
            runOnUiThread {
                if (requestId != lookupRequestId || isFinishing || isDestroyed) return@runOnUiThread
                receberResultadoMercado(requestId, codigo, ehB, res)
            }
        }
    }

    /**
     * Chegada do resultado de um mercado (streaming): guarda o resultado
     * e mostra o cartão dele na hora. Quando os dois já chegaram, mostra
     * os dois cartões e roda o fallback por nome em background — a
     * renderização final (histórico, alerta, som, cesta, item da lista)
     * acontece depois dele, uma única vez (ver finalizarConsulta).
     */
    private fun receberResultadoMercado(
        requestId: Int,
        codigo: String,
        ehB: Boolean,
        resultado: Result<PriceLookupResult>
    ) {
        if (requestId != lookupRequestId || isFinishing || isDestroyed) return
        if (ehB) consultaResB = resultado else consultaResA = resultado
        // Preço do Gertec sem Plus/ELO: o Plus e o ELO são buscados em
        // background, sem segurar o preço que já está (ou vai entrar) na tela.
        if (ehB) {
            resultado.getOrNull()
                ?.takeIf { it.viaGertec && (it.price.plus == null || it.price.elo == null) }
                ?.let { buscarPlusGertec(requestId, codigo, it) }
        }
        val resA = consultaResA
        val resB = consultaResB
        if (resA == null || resB == null) {
            // Primeira resposta: mostra o cartão que já chegou; o outro
            // continua com o skeleton até responder.
            mostrarResultado(codigo, resA, resB, efeitosFinais = false)
            return
        }
        // Os dois mercados responderam: mostra os dois cartões na hora e
        // roda o fallback por nome em background.
        mostrarResultado(codigo, resA, resB, efeitosFinais = false)
        pool.execute {
            val finais = runCatching {
                aplicarFallbackPorNome(codigo, clientA, clientB, resA, resB)
            }.getOrElse { resA to resB }
            // v2.28: trava de colisão de código interno — depois do
            // fallback normal, confere se os dois mercados trouxeram o
            // MESMO produto (ver resolverColisaoCodigo).
            val semColisao = runCatching {
                resolverColisaoCodigo(codigo, clientA, clientB, finais.first, finais.second)
            }.getOrElse { finais }
            runOnUiThread {
                if (requestId != lookupRequestId || isFinishing || isDestroyed) return@runOnUiThread
                finalizarConsulta(codigo, semColisao.first, semColisao.second)
            }
        }
    }

    /** Fim da consulta: guarda os resultados finais, reabilita o scan e
     *  faz a renderização final (uma única vez por consulta). */
    private fun finalizarConsulta(
        codigo: String,
        resA: Result<PriceLookupResult>,
        resB: Result<PriceLookupResult>
    ) {
        consultaResA = resA
        consultaResB = resB
        consultaFinalizada = true
        btnScan.isEnabled = true
        mostrarResultado(codigo, resA, resB, efeitosFinais = true)
        atualizarIndicadorConexao()
    }

    private fun encerrarEntrada() {
        if (!::edtCodigo.isInitialized) return
        val teclado = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        teclado?.hideSoftInputFromWindow(edtCodigo.windowToken, 0)
        edtCodigo.clearFocus()
        if (::rootContainer.isInitialized) rootContainer.requestFocus()
    }

    /** v2.32: palavra seguinte a "dona" no termo buscado ("dona benta"
     *  -> "benta"), ou null quando o termo não tem "dona" seguida de
     *  outra palavra. O Redemarket abrevia "Dona Benta" para "D BENTA"
     *  no cadastro, então buscar "dona benta" lá não retorna nada
     *  (confirmado em 2026-12-08) e as sugestões/pesquisa mostravam só
     *  o Carlão. Buscar também só a palavra seguinte ("benta") acha o
     *  Redemarket; os resultados são juntados sem duplicar
     *  código+mercado. */
    private fun termoAposDona(termo: String): String? {
        val palavras = semAcentos(termo).lowercase()
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        val indice = palavras.indexOf("dona")
        if (indice < 0 || indice + 1 >= palavras.size) return null
        return palavras[indice + 1].takeIf { it.length >= 3 }
    }

    /** Pesquisa por nome: consulta os dois mercados e mostra lista pra escolher o produto.
     *  v2.27: tenta o termo completo e, se ele não achar nada, só a primeira palavra —
     *  a busca do Cartaz é por frase exata, e "tomate kg" não acha nada quando o outro
     *  mercado escreve só "TOMATE". pesquisarComTermos para no primeiro termo que
     *  achar produtos, então a palavra solta só roda quando a frase falhou.
     *  v2.32: com "dona" no termo ("dona benta"), o termo completo e a
     *  palavra seguinte ("benta") rodam combinados — o completo acha o
     *  Carlão e o "benta" acha o Redemarket ("D BENTA"), sem parar no
     *  primeiro que achar. */
    private fun pesquisarPorNome(termo: String) {
        val termos = mutableListOf(termo)
        val aposDona = termoAposDona(termo)
        if (aposDona != null) termos += aposDona
        termo.trim().split(Regex("\\s+")).takeIf { it.size > 1 }?.firstOrNull()
            ?.let { if (it !in termos) termos += it }
        pesquisarComTermos(termos, combinarAte = if (aposDona != null) 2 else 1)
    }

    /** Pesquisa tentando vários termos (setores: usa sinônimos até achar produtos).
     *  v2.32: os primeiros [combinarAte] termos rodam sempre e os
     *  resultados se juntam (caso "dona benta" + "benta"); os termos
     *  seguintes continuam sendo fallback e só rodam se nada achou. */
    private fun pesquisarComTermos(termos: List<String>, combinarAte: Int = 1) {
        esconderSugestoes(voltarAoTopo = true)
        cancelarBuscaImagem()
        pararSkeleton(imgSkeleton)
        encerrarEntrada()
        val requestId = ++lookupRequestId
        val ca = clientA
        val cb = clientB
        if (ca == null && cb == null) {
            // Mesmo caso da consulta por código: os dois logins falharam
            // na abertura — tenta conectar de novo em background.
            conectarTudo()
            Toast.makeText(this, "Reconectando aos mercados, tente de novo em instantes.", Toast.LENGTH_SHORT).show()
            return
        }
        pool.execute {
            // Resolve os clientes aqui (não os capturados no início): um
            // mercado reconectado durante a busca passa a valer nela.
            val ca2 = clientA ?: reconectarMercado(store.mercadoA()).getOrNull()
            val cb2 = clientB ?: reconectarMercado(store.mercadoB()).getOrNull()
            // v2.28: cada achado carrega o mercado de origem — o mesmo
            // código interno pode ser outro produto no outro mercado
            // (6231 é tomate no Carlão e farofa no Redemarket), então
            // nada de juntar por código: os dois aparecem, cada um com
            // o seu mercado, e a consulta usa o código só na origem.
            var achados = mutableListOf<Achado>()
            for ((indice, termo) in termos.withIndex()) {
                if (achados.size >= 40) break
                ca2?.let { buscarComRelogin(it, ehB = false, termo) }
                    ?.forEach { p -> achados += Achado(ehB = false, codigo = p.code, descricao = p.description, imagem = p.imageUrl) }
                cb2?.let { buscarComRelogin(it, ehB = true, termo) }
                    ?.forEach { p -> achados += Achado(ehB = true, codigo = p.code, descricao = p.description, imagem = p.imageUrl) }
                // Para no primeiro termo que achar produtos: os termos
                // seguintes são fallback (ex.: a palavra solta de
                // "tomate kg"), e não devem misturar resultados com a
                // busca exata que já achou. Exceção v2.32: os primeiros
                // combinarAte termos rodam combinados ("dona benta" +
                // "benta"), porque cada um acha um mercado diferente.
                if (achados.isNotEmpty() && indice + 1 >= combinarAte) break
            }
            // Termos combinados podem trazer o mesmo produto duas vezes:
            // some só a repetição exata código+mercado, nunca por
            // descrição (o mesmo nome nos dois mercados são duas linhas).
            achados = achados.distinctBy { it.ehB to it.codigo }.toMutableList()
            runOnUiThread {
                if (requestId != lookupRequestId || isFinishing || isDestroyed) return@runOnUiThread
                atualizarIndicadorConexao()
                when {
                    achados.isEmpty() -> Toast.makeText(
                        this, "Nenhum produto encontrado nesse setor.", Toast.LENGTH_LONG).show()
                    achados.size == 1 -> consultarComOrigem(achados[0])
                    else -> {
                        // v2.28: se houver UM só produto de nome exato, vai
                        // direto nele; com dois ou mais exatos, o seletor
                        // mostra os exatos no topo e o usuário escolhe pelo
                        // código — dois "TOMATE KG" podem ter preços
                        // diferentes, então nunca colapsar por descrição.
                        val termoBuscado = termos.firstOrNull().orEmpty()
                        val exatos = achados.filter { ehNomeExato(it.descricao, termoBuscado) }
                        if (exatos.size == 1) {
                            consultarComOrigem(exatos[0])
                        } else mostrarEscolhaProduto(achados, termoBuscado)
                    }
                }
            }
        }
    }


    /** Limpa a descrição que vem do sistema: remove "Familia:", "UN UN", traços soltos.
     *  v2.27: o sufixo de família pode vir como "| - Kg Familia:" — o separador
     *  não está grudado no "Familia:" (tem "Kg" no meio), então o regex antigo
     *  não removia nada e o nome exibido ficava "Tomate Kg | - Kg Familia:".
     *  Agora remove a partir do primeiro separador ("|" ou "-") antes de
     *  "Familia:", e o traço/pipe solto que sobrar no fim também sai. */
    private fun limparDescricao(d: String): String {
        var s = Regex("\\s*[-|][^-|]*Familia:.*$", RegexOption.IGNORE_CASE).replace(d, "")
        s = Regex("\\s+").replace(s, " ").trim()
        s = Regex("\\b(UN|KG|G|GR|ML|L|LT|CX|PCT|PT|UNID)\\s+(UN|KG|G|GR|ML|L|LT|CX|PCT|PT|UNID)\\b")
            .replace(s) { m -> m.groupValues[1] }
        s = Regex("\\s*-\\s*UN$", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("\\s*[-|]\\s*$").replace(s, "")
        return s.trim()
    }

    /** Formata bonito: primeira letra de cada palavra em maiúsculo. */
    private fun bonito(d: String): String =
        d.lowercase().split(" ").joinToString(" ") { p ->
            if (p.length <= 2 && p !in listOf("kg", "ml", "cx")) p
            else p.replaceFirstChar { it.uppercase() }
        }

    /** Verifica se o preço atual caiu frente ao histórico; retorna o aviso ou vazio. */
    private fun alertaQueda(codigo: String, mercado: String, precoAtual: BigDecimal): String {
        val anteriores = historicoStore.historico(codigo, mercado)
        if (anteriores.size < 2) return ""
        val menorAnterior = anteriores.minOf { it.preco }
        val atual = precoAtual.toDouble()
        if (atual >= menorAnterior) return ""
        val queda = menorAnterior - atual
        val pct = queda / menorAnterior * 100.0
        if (pct < 3.0) return ""
        val dias = ((System.currentTimeMillis() - anteriores.minOf { it.data }) / 86_400_000L)
        val diasTxt = if (dias >= 1) " em ${dias}d" else ""
        return String.format(
            Locale("pt", "BR"),
            "🔥 %s: menor preço%s! Queda de R$ %.2f (%.0f%%)",
            mercado, diasTxt, queda, pct
        )
    }

    /** Nome exato: descrição limpa igual ao termo buscado, sem acentos
     *  e sem maiúsculas/minúsculas. v2.28: o seletor de busca por nome
     *  põe o produto exato primeiro — sem isso o "TOMATE KG" ficava
     *  enterrado no meio dos molhos e parecidos. */
    private fun ehNomeExato(descricao: String, termo: String): Boolean {
        val norm = { s: String -> Regex("\\s+").replace(semAcentos(s).lowercase(), " ").trim() }
        return norm(limparDescricao(descricao)) == norm(termo)
    }

    /** Mostra a lista de produtos encontrados com formatação limpa (nome em destaque, código discreto).
     *  v2.28: os de nome exato (descrição limpa igual ao termo buscado) vão primeiro —
     *  sem isso o produto certo ficava enterrado no meio dos parecidos. Os demais
     *  mantêm a ordem em que vieram; nada é deduplicado por descrição (dois códigos
     *  com o mesmo nome são produtos distintos e continuam aparecendo). Cada
     *  entrada mostra o mercado de origem: o mesmo código interno pode ser
     *  outro produto no outro mercado, e é o mercado que diz qual é qual. */
    private fun mostrarEscolhaProduto(achados: List<Achado>, termo: String) {
        val conteudo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(6))
        }
        val scroll = ScrollView(this).apply { addView(conteudo) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Escolha o produto (${achados.size})")
            .setView(scroll)
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.setCanceledOnTouchOutside(false) // digitar no campo não fecha mais a janela

        // Exatos primeiro (ordenação estável: os demais mantêm a ordem
        // em que vieram, e o take(25) passa a incluir os exatos mesmo
        // quando a lista total é maior que 25).
        val ordenados = achados.sortedByDescending { ehNomeExato(it.descricao, termo) }

        ordenados.take(25).forEach { achado ->
            val (ehB, codigo, descricao) = achado
            val mercado = if (ehB) store.mercadoB().nome else store.mercadoA().nome
            val tv = TextView(this)
            val texto = android.text.SpannableString("$descricao\nCód. $codigo · $mercado")
            texto.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, descricao.length, 0)
            texto.setSpan(android.text.style.AbsoluteSizeSpan(16, true), 0, descricao.length, 0)
            texto.setSpan(android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()), 0, descricao.length, 0)
            texto.setSpan(android.text.style.AbsoluteSizeSpan(12, true), descricao.length + 1, texto.length, 0)
            texto.setSpan(android.text.style.ForegroundColorSpan(0xFF9AA4BF.toInt()), descricao.length + 1, texto.length, 0)
            tv.text = texto
            tv.setPadding(0, dp(12), 0, dp(12))
            tv.setOnClickListener {
                dialog.dismiss()
                consultarComOrigem(achado)
            }
            conteudo.addView(tv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val div = View(this)
            div.setBackgroundColor(0xFF2E3A66.toInt())
            conteudo.addView(div, ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        dialog.show()
    }

    /** v2.31: agenda as sugestões ao digitar. Só para busca por nome:
     *  texto numérico (código de barras sendo digitado) ou curto demais
     *  esconde a lista e não consulta nada. Cada tecla cancela o
     *  agendamento anterior (debounce) e invalida a busca em andamento
     *  (sugestoesSeq), para o resultado velho nunca sobrescrever o novo. */
    private fun agendarSugestoes() {
        sugestoesRunnable?.let { sugestoesHandler.removeCallbacks(it) }
        sugestoesRunnable = null
        val seq = ++sugestoesSeq
        val termo = edtCodigo.text.toString().trim()
        if (termo.length < SUGESTOES_MIN_CHARS || termo.all { it.isDigit() }) {
            listaSugestoes.visibility = View.GONE
            listaSugestoes.removeAllViews()
            return
        }
        val runnable = Runnable { buscarSugestoes(termo, seq) }
        sugestoesRunnable = runnable
        sugestoesHandler.postDelayed(runnable, SUGESTOES_DEBOUNCE_MS)
    }

    /** Esconde as sugestões e cancela o que estiver agendado/em voo.
     *  Chamado ao buscar, escanear, escolher uma sugestão e na pesquisa
     *  por nome (inclusive por voz, que preenche o campo antes). */
    private fun esconderSugestoes(voltarAoTopo: Boolean = false) {
        sugestoesRunnable?.let { sugestoesHandler.removeCallbacks(it) }
        sugestoesRunnable = null
        sugestoesSeq++
        if (::listaSugestoes.isInitialized) {
            listaSugestoes.visibility = View.GONE
            listaSugestoes.removeAllViews()
        }
        // Se a tela tinha rolado para mostrar as sugestões, a consulta
        // volta ao topo para os cartões do resultado aparecerem.
        if (voltarAoTopo && sugestoesDeslocouTela) {
            sugestoesDeslocouTela = false
            if (::mainScrollView.isInitialized) {
                mainScrollView.post { mainScrollView.fullScroll(View.FOCUS_UP) }
            }
        }
    }

    /** Busca as sugestões nos dois mercados em paralelo, reusando a
     *  mesma searchProducts da pesquisa por nome. v2.44: sessão caída
     *  reloga (Redemarket pulando para o próximo usuário do rodízio) e
     *  repete a busca — antes as sugestões vinham vazias de um mercado
     *  até alguém bipar um código. O seq descarta resultado velho se a
     *  pessoa continuar digitando durante o relogin.
     *  v2.32: com "dona" no termo, busca também só a palavra seguinte
     *  ("dona benta" -> "benta") nos dois mercados e junta — o
     *  Redemarket cadastra "D BENTA" e não retorna nada para
     *  "dona benta". A junção usa o distinctBy código+mercado que já
     *  existia, e a ordenação exato→prefixo→contém não muda. */
    private fun buscarSugestoes(termo: String, seq: Int) {
        val ca = clientA
        val cb = clientB
        val termosBusca = listOfNotNull(termo, termoAposDona(termo))
        pool.execute {
            val futuroA = CompletableFuture.supplyAsync({
                termosBusca.flatMap { t ->
                    buscarComRelogin(ca ?: reconectarMercado(store.mercadoA()).getOrNull(), ehB = false, t, SUGESTOES_TIMEOUT_MS)
                        .orEmpty()
                }.map { p -> Achado(ehB = false, codigo = p.code, descricao = p.description, imagem = p.imageUrl) }
            }, pool)
            val futuroB = CompletableFuture.supplyAsync({
                termosBusca.flatMap { t ->
                    buscarComRelogin(cb ?: reconectarMercado(store.mercadoB()).getOrNull(), ehB = true, t, SUGESTOES_TIMEOUT_MS)
                        .orEmpty()
                }.map { p -> Achado(ehB = true, codigo = p.code, descricao = p.description, imagem = p.imageUrl) }
            }, pool)
            // Exato primeiro, depois quem começa com o termo, depois quem
            // só contém; ordenação estável mantém a ordem dos mercados
            // dentro de cada grupo. Nada é deduplicado por descrição (o
            // mesmo nome nos dois mercados são duas linhas, cada uma com
            // o seu mercado); só some a repetição exata código+mercado.
            val termoNorm = semAcentos(termo).lowercase()
            val achados = (futuroA.join() + futuroB.join())
                .distinctBy { it.ehB to it.codigo }
                .sortedBy { achado ->
                    val descNorm = semAcentos(limparDescricao(achado.descricao)).lowercase()
                    when {
                        descNorm == termoNorm -> 0
                        descNorm.startsWith(termoNorm) -> 1
                        descNorm.contains(termoNorm) -> 2
                        else -> 3
                    }
                }
                .take(SUGESTOES_MAX)
            runOnUiThread {
                if (seq != sugestoesSeq || isFinishing || isDestroyed) return@runOnUiThread
                // O texto pode ter mudado sem passar pelo agendamento
                // (ex.: preenchido por código): só mostra se ainda é o
                // mesmo termo que foi buscado.
                if (edtCodigo.text.toString().trim() != termo) return@runOnUiThread
                mostrarSugestoes(achados)
            }
        }
    }

    /** Monta as linhas das sugestões no mesmo formato do seletor
     *  (descrição em destaque + "Cód. X · Mercado"). Tocar numa linha é
     *  o mesmo que escolher no seletor: consulta pelo código só no
     *  mercado de origem. */
    private fun mostrarSugestoes(achados: List<Achado>) {
        listaSugestoes.removeAllViews()
        if (achados.isEmpty()) {
            listaSugestoes.visibility = View.GONE
            return
        }
        val estavaEscondida = listaSugestoes.visibility != View.VISIBLE
        achados.forEachIndexed { indice, achado ->
            val (ehB, codigo, descricao) = achado
            val mercado = if (ehB) store.mercadoB().nome else store.mercadoA().nome
            val tv = TextView(this)
            val texto = android.text.SpannableString("$descricao\nCód. $codigo · $mercado")
            texto.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, descricao.length, 0)
            texto.setSpan(android.text.style.AbsoluteSizeSpan(16, true), 0, descricao.length, 0)
            texto.setSpan(android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()), 0, descricao.length, 0)
            texto.setSpan(android.text.style.AbsoluteSizeSpan(12, true), descricao.length + 1, texto.length, 0)
            texto.setSpan(android.text.style.ForegroundColorSpan(0xFF9AA4BF.toInt()), descricao.length + 1, texto.length, 0)
            tv.text = texto
            tv.setPadding(dp(16), dp(10), dp(16), dp(10))
            tv.setOnClickListener {
                esconderSugestoes()
                consultarComOrigem(achado)
            }
            listaSugestoes.addView(tv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (indice < achados.lastIndex) {
                val div = View(this)
                div.setBackgroundColor(0xFF2E3A66.toInt())
                listaSugestoes.addView(div, ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            }
        }
        listaSugestoes.visibility = View.VISIBLE
        // O campo fica no fim da tela rolável: sem rolar, a lista nasceria
        // atrás do teclado. Rola só até o campo ficar no topo da área
        // visível, com as sugestões logo abaixo dele — e só quando a
        // lista aparece (não a cada tecla, para não brigar com a
        // rolagem do usuário).
        if (estavaEscondida) {
            sugestoesDeslocouTela = true
            mainScrollView.post {
                val retangulo = android.graphics.Rect()
                edtCodigo.getDrawingRect(retangulo)
                mainScrollView.offsetDescendantRectToMyCoords(edtCodigo, retangulo)
                mainScrollView.smoothScrollTo(0, maxOf(0, retangulo.top - dp(8)))
            }
        }
    }

    /** Extrai o peso/volume da descrição (ex: "200G", "1KG", "900ML") e calcula R$/kg ou R$/L. */
    private fun precoUnitario(descricao: String, preco: BigDecimal): String? {
        val m = Regex("(\\d+(?:[.,]\\d+)?)\\s*(KG|KGS|G|GR|ML|L|LT|LTS)\\b",
            RegexOption.IGNORE_CASE).find(descricao) ?: return null
        // "1,250g" é 1250 gramas (vírgula de milhar), não 1,25g — sem
        // isso o R$/kg do iogurte de 1,25kg saía R$ 15.192 (print
        // 18/12). Separador com exatamente 3 dígitos em g/ml é milhar;
        // em kg/L é decimal ("1,250kg" = 1,25kg, "1,5L" = 1,5L).
        val bruto = m.groupValues[1]
        val unidadeBruta = m.groupValues[2].uppercase()
        val qtd = if (unidadeBruta in listOf("G", "GR", "ML") &&
            bruto.matches(Regex("\\d+[.,]\\d{3}"))
        ) {
            bruto.replace(",", "").replace(".", "").toDoubleOrNull() ?: return null
        } else {
            bruto.replace(",", ".").toDoubleOrNull() ?: return null
        }
        if (qtd <= 0) return null
        val unidade = m.groupValues[2].uppercase()
        val fator = when (unidade) {
            "G", "GR", "ML" -> qtd / 1000.0
            else -> qtd
        }
        val tipo = if (unidade in listOf("ML", "L", "LT", "LTS")) "L" else "kg"
        return String.format(Locale("pt", "BR"), "R$ %.2f/%s", preco.toDouble() / fator, tipo)
    }

    /** Menor/maior preço já visto deste produto neste mercado: usa o mesmo
     *  histórico local do toque longo na lista (HistoricoStore) e inclui o
     *  preço desta consulta — sem histórico anterior, não mostra nada.
     *  Não cria um segundo armazenamento: a fonte é a mesma. */
    private fun minMaxTexto(codigo: String, mercado: String, precoAtual: BigDecimal): String? {
        val regs = historicoStore.historico(codigo, mercado)
        if (regs.isEmpty()) return null
        val atual = precoAtual.toDouble()
        val menor = minOf(regs.minOf { it.preco }, atual)
        val maior = maxOf(regs.maxOf { it.preco }, atual)
        return String.format(Locale("pt", "BR"), "Menor R$ %.2f · Maior R$ %.2f", menor, maior)
    }

    /** Mostra (ou esconde) uma linha extra discreta do cartão. */
    private fun aplicarLinhaExtra(tv: TextView, texto: String?) {
        if (texto.isNullOrEmpty()) {
            tv.visibility = View.GONE
        } else {
            tv.text = texto
            tv.visibility = View.VISIBLE
        }
    }

    /**
     * Recria o cliente de um mercado cujo login falhou na abertura do app
     * (ex.: sem internet na hora, servidor lento) — sem isso, o mercado
     * ficava "não conectado" até o app ser fechado e reaberto (foi o caso
     * da Heineken 473ml no Redemarket: o Carlão funcionava na mesma
     * consulta porque o cliente dele tinha logado com sucesso).
     *
     * Throttle de 1 minuto por mercado: sem ele, cada consulta com o
     * mercado fora custaria segundos tentando logar de novo. Quando o
     * login falha, o erro real volta junto (ex.: senha recusada), em vez
     * do genérico "não conectado".
     */
    /** v2.44: login com rodízio de usuários (só Redemarket). Começa no
     *  usuário indicado e, em falha de login/sessão, pula para o próximo
     *  da lista (08, 09, ... voltando ao 01) até conectar — no máximo
     *  uma volta completa, com pausa curta entre tentativas para não
     *  martelar o servidor. Erro de rede/transitório não gira a lista:
     *  trocar de usuário não conserta falta de internet. O usuário que
     *  funcionou fica guardado para a próxima abertura. Carlão: login
     *  único, sem rodízio. */
    private fun loginComRodizio(
        cfg: MercadoConfig,
        ehB: Boolean,
        usuarioInicial: String = cfg.usuario
    ): Result<CartazFacilClient> {
        if (!ehB) {
            return runCatching {
                CartazFacilClient(userAgent, cfg.baseUrl).also { it.login(cfg.usuario, cfg.senha) }
            }
        }
        var usuario = usuarioInicial.takeIf { it in MarketStore.USUARIOS_REDE }
            ?: store.usuarioRedeInicial(cfg.usuario)
        var ultimoErro: Throwable? = null
        repeat(MarketStore.USUARIOS_REDE.size) { tentativa ->
            if (tentativa > 0) {
                try { Thread.sleep(400L) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return Result.failure(ultimoErro ?: RuntimeException("Login interrompido"))
                }
            }
            val r = runCatching {
                CartazFacilClient(userAgent, cfg.baseUrl).also { it.login(usuario, cfg.senha) }
            }
            r.getOrNull()?.let { novo ->
                usuarioAtualB = usuario
                store.registrarUsuarioRedeOk(usuario)
                return Result.success(novo)
            }
            ultimoErro = r.exceptionOrNull()
            if (ultimoErro !is CartazLoginException) {
                return Result.failure(ultimoErro ?: RuntimeException("Falha ao conectar"))
            }
            usuario = MarketStore.proximoUsuarioRede(usuario)
        }
        return Result.failure(ultimoErro ?: RuntimeException("Falha ao conectar"))
    }

    /** v2.44: relogin após sessão caída. No Redemarket pula para o
     *  PRÓXIMO usuário do rodízio (não o mesmo): se outro aparelho
     *  derrubou esta sessão ao entrar com o mesmo login, voltar com o
     *  mesmo usuário derrubaria o outro de volta. No Carlão, reloga no
     *  mesmo cliente, como antes. */
    private fun relogarAposQueda(
        cliente: CartazFacilClient,
        cfg: MercadoConfig,
        ehB: Boolean
    ): Result<CartazFacilClient> {
        if (!ehB) {
            return runCatching { cliente.login(cfg.usuario, cfg.senha) }.map { cliente }
        }
        val proximo = MarketStore.proximoUsuarioRede(usuarioAtualB ?: cfg.usuario)
        return loginComRodizio(cfg, ehB = true, usuarioInicial = proximo)
            .onSuccess { clientB = it }
    }

    /** v2.44: busca por nome com relogin — sessão caída reloga (com
     *  rodízio no Redemarket) e repete a busca uma vez. Vale para
     *  sugestões, pesquisa por nome e fallback. Qualquer outra falha
     *  devolve null, como antes. */
    private fun buscarComRelogin(
        client: CartazFacilClient?,
        ehB: Boolean,
        termo: String,
        timeoutMs: Int = 0
    ): List<CartazProduct>? {
        val cliente = client ?: return null
        fun buscar(c: CartazFacilClient): List<CartazProduct> =
            if (timeoutMs > 0) c.searchProducts(termo, timeoutMs) else c.searchProducts(termo)
        return try {
            buscar(cliente)
        } catch (e: CartazLoginException) {
            val cfg = if (ehB) store.mercadoB() else store.mercadoA()
            val novo = relogarAposQueda(cliente, cfg, ehB).getOrNull() ?: return null
            runCatching { buscar(novo) }.getOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun reconectarMercado(cfg: MercadoConfig): Result<CartazFacilClient> {
        val ehB = cfg.baseUrl.contains("rmarket", ignoreCase = true)
        val atual = if (ehB) clientB else clientA
        if (atual != null) return Result.success(atual)
        val agora = System.currentTimeMillis()
        val ultima = if (ehB) ultimaReconexaoB else ultimaReconexaoA
        if (agora - ultima < RECONEXAO_INTERVALO_MS) {
            return Result.failure(RuntimeException("Mercado não conectado"))
        }
        if (ehB) ultimaReconexaoB = agora else ultimaReconexaoA = agora
        return loginComRodizio(cfg, ehB).onSuccess { novo ->
            if (ehB) clientB = novo else clientA = novo
        }
    }

    /**
     * Consulta com reconexão: se a sessão caiu (outro funcionário logou em outro PC),
     * faz login de novo e repete a consulta automaticamente.
     */
    private fun consultarSeguro(client: CartazFacilClient?, cfg: MercadoConfig, codigo: String): Result<PriceLookupResult> {
        // Redemarket: dentro da loja, tenta primeiro o servidor Gertec do
        // terminal de consulta de preço (TCP 10.10.56.103:6500) — sem login
        // e sem sessão que expira. Null = fora da loja ou qualquer falha:
        // cai no Cartaz Fácil, como antes, sem mudar nada no fluxo.
        if (cfg.baseUrl.contains("rmarket", ignoreCase = true)) {
            GertecClient.lookupPrice(applicationContext, codigo)?.let {
                // O preço do Gertec volta na hora — o Plus é buscado em
                // background e anexado depois (ver buscarPlusGertec), em
                // vez de segurar o preço esperando o Cartaz (até 5 s).
                salvarPrecoTerminal(codigo, it.price.amount)
                return Result.success(it)
            }
        }
        // Sem cliente, o mercado está "não conectado" desde a abertura do
        // app — tenta reconectar agora, em vez de falhar até reabrir o app.
        val cliente = client
            ?: reconectarMercado(cfg).getOrElse { return Result.failure(it) }
        val r1 = runCatching { cliente.lookupPrice(codigo) }
        val err = r1.exceptionOrNull()
        if (err is CartazLoginException) {
            val ehB = cfg.baseUrl.contains("rmarket", ignoreCase = true)
            val relogin = relogarAposQueda(cliente, cfg, ehB)
            // Se o relogin falhar, mostra o motivo real (ex.: senha
            // recusada) em vez do erro original da sessão expirada.
            val novo = relogin.getOrElse {
                return Result.failure(relogin.exceptionOrNull() ?: err)
            }
            return aplicarCacheTerminal(cfg, codigo, runCatching { novo.lookupPrice(codigo) })
        }
        if (err !is CartazTransientException && err !is java.io.IOException) return aplicarCacheTerminal(cfg, codigo, r1)
        try {
            Thread.sleep(350L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return aplicarCacheTerminal(cfg, codigo, r1)
        }
        return aplicarCacheTerminal(cfg, codigo, runCatching { cliente.lookupPrice(codigo) })
    }


    /** Preço do terminal guardado no aparelho (v2.60, pedido do Felipe):
     *  dentro da loja o Gertec devolve o preço do caixa, que às vezes é
     *  menor que o do sistema (Chamyto 6,49 x 8,98). Fora da loja (4G/5G)
     *  não há terminal, então o app guarda o último preço do terminal por
     *  código e, por até 7 dias, mostra o menor entre ele e o sistema —
     *  mesma regra da v2.59. Cada leitura nova na loja renova o prazo;
     *  vencido, volta a valer só o sistema. */
    private fun salvarPrecoTerminal(codigo: String, valor: BigDecimal, vararg chavesExtras: String?) {
        // v2.63: guarda sob TODAS as chaves do produto (EAN bipado,
        // código interno, variante com/sem zero). Antes guardava só
        // sob o código consultado na loja: bipar dentro (EAN) e
        // consultar fora pelo código interno/nome não achava o preço
        // guardado e voltava o preço maior do sistema (Frimesa
        // 5,98 na loja x preço normal fora, 21/12).
        runCatching {
            val editor = getSharedPreferences("preco_terminal", MODE_PRIVATE).edit()
            val registro = "$valor|${System.currentTimeMillis()}"
            val chaves = (listOf(codigo) + chavesExtras.filterNotNull())
                .flatMap { listOf(it, varianteZeroEsquerda(it)) }
                .filterNotNull().filter { it.isNotBlank() }.distinct()
            chaves.forEach { editor.putString(it, registro) }
            editor.apply()
        }
    }

    private fun aplicarCacheTerminal(
        cfg: MercadoConfig,
        codigo: String,
        resultado: Result<PriceLookupResult>
    ): Result<PriceLookupResult> {
        if (!cfg.baseUrl.contains("rmarket", ignoreCase = true)) return resultado
        val atual = resultado.getOrNull() ?: return resultado
        // v2.63: procura o preço guardado por qualquer chave do
        // produto (código consultado, código interno do cadastro,
        // código de barras do resultado, variante com/sem zero) e
        // vale o menor vigente — a consulta fora da loja pode vir
        // por bip, código interno ou nome.
        val prefs = runCatching {
            getSharedPreferences("preco_terminal", MODE_PRIVATE)
        }.getOrNull() ?: return resultado
        // v2.64: resgata também o preço guardado em versões anteriores
        // só sob o EAN — o mapa aprendido código interno -> EAN
        // ("E:B:4212") e a descrição do cadastro apontam para ele.
        val chaves = (listOf(
            codigo, atual.product.code, atual.barcode,
            eanCache["E:B:$codigo"], eanCache["E:B:${atual.product.code}"],
            "desc:" + normDesc(atual.product.description)
        )).flatMap { listOf(it, it?.let { c -> varianteZeroEsquerda(c) }) }
            .filterNotNull().filter { it.isNotBlank() }.distinct()
        val valor = chaves.mapNotNull { chave ->
            val salvo = prefs.getString(chave, null) ?: return@mapNotNull null
            val partes = salvo.split("|")
            if (partes.size != 2) return@mapNotNull null
            val v = partes[0].toBigDecimalOrNull() ?: return@mapNotNull null
            val quando = partes[1].toLongOrNull() ?: return@mapNotNull null
            if (System.currentTimeMillis() - quando > 7L * 24 * 60 * 60 * 1000) null else v
        }.minOrNull() ?: return resultado
        if (valor >= atual.price.amount) return resultado
        // display sem "R$": a UI prefixa (senão "R$ R$ 5,98", print 21/12)
        val display = String.format(Locale("pt", "BR"), "%,.2f", valor)
        return Result.success(
            atual.copy(
                price = atual.price.copy(
                    amount = valor,
                    display = display,
                    plus = atual.price.plus?.takeIf { it.amount < valor },
                    elo = atual.price.elo?.takeIf { it.amount < valor }
                )
            )
        )
    }

    /**
     * Preço Plus e ELO no caminho Gertec: o terminal só devolve um preço
     * (o cheio), então busca também o Cartaz para trazer o Plus e o ELO
     * da mesma consulta e anexá-los ao resultado do Gertec. Qualquer
     * falha (fora da loja sem sessão, Cartaz fora, produto sem segundo
     * valor) devolve o resultado do Gertec sem Plus/ELO — o caminho
     * rápido nunca quebra por causa do Plus ou do ELO. Timeout curto
     * (5 s, igual ao do fallback por nome) e um único relogin se a
     * sessão expirou.
     */
    private fun anexarPlusDoCartaz(
        gertec: PriceLookupResult,
        client: CartazFacilClient?,
        cfg: MercadoConfig,
        codigo: String
    ): PriceLookupResult {
        val cliente = client ?: reconectarMercado(cfg).getOrNull() ?: return gertec
        val cartaz = runCatching {
            try {
                cliente.lookupPrice(codigo, timeoutMs = PLUS_TIMEOUT_MS)
            } catch (e: CartazLoginException) {
                val novo = relogarAposQueda(cliente, cfg, ehB = true).getOrThrow()
                novo.lookupPrice(codigo, timeoutMs = PLUS_TIMEOUT_MS)
            }
        }.getOrNull() ?: return gertec
        // Divergência terminal x sistema (decisão do Felipe, 20/12/2026):
        // quando os dois preços cheios divergem, vale o MENOR. Casos:
        // Serramar terminal desatualizado (app 10,99 x sistema 14,99) e
        // Chamyto caixa mais barato que o sistema (6,49 x 8,98). O preço
        // do terminal continua aparecendo na hora; esta conferência em
        // background corrige o cartão se o sistema estiver mais barato.
        // Plus/ELO só ficam se forem menores que o preço cheio escolhido
        // (registro com base no cheio antigo não pode aparecer acima dele).
        val escolhido = minOf(gertec.price.amount, cartaz.price.amount)
        // v2.63: o menor preço da loja fica guardado sob o EAN e o
        // código interno do cadastro, para valer fora da loja em
        // qualquer caminho de consulta (bip, código, nome).
        salvarPrecoTerminal(
            codigo, escolhido, cartaz.product.code, cartaz.barcode, gertec.barcode,
            "desc:" + normDesc(cartaz.product.description)
        )
        val plus = cartaz.price.plus?.takeIf { it.amount < escolhido }
        val elo = cartaz.price.elo?.takeIf { it.amount < escolhido }
        if (escolhido == gertec.price.amount && plus == null && elo == null) return gertec
        val base = if (cartaz.price.amount < gertec.price.amount) cartaz.price else gertec.price
        return gertec.copy(price = base.copy(plus = plus, elo = elo))
    }

    /** Plus e ELO do Gertec em background: o preço do terminal já foi
     *  mostrado; o Plus e o ELO (que vêm do Cartaz) são anexados ao
     *  cartão do Redemarket quando chegarem. Só vale para a consulta
     *  atual (mesmo requestId e mesmo código) e só se o cartão ainda
     *  for o do Gertec — o fallback por nome pode ter trocado o
     *  resultado dele. A re-renderização é só dos cartões
     *  (efeitosFinais = false): histórico, som, cesta e item da lista
     *  não rodam de novo. */
    private fun buscarPlusGertec(requestId: Int, codigo: String, gertec: PriceLookupResult) {
        pool.execute {
            val cfg = store.mercadoB()
            val comPlus = anexarPlusDoCartaz(gertec, clientB, cfg, codigo)
            // Sem Plus/ELO e sem correção do preço cheio: nada mudou.
            if (comPlus.price.plus == null && comPlus.price.elo == null &&
                comPlus.price.amount == gertec.price.amount) return@execute
            runOnUiThread {
                if (requestId != lookupRequestId || isFinishing || isDestroyed) return@runOnUiThread
                if (codigo != consultaCodigo) return@runOnUiThread
                val atual = consultaResB?.getOrNull() ?: return@runOnUiThread
                if (!atual.viaGertec || (atual.price.plus != null && atual.price.elo != null)) return@runOnUiThread
                consultaResB = Result.success(comPlus)
                mostrarResultado(codigo, consultaResA, consultaResB, efeitosFinais = false)
            }
        }
    }

    /**
     * Fallback por nome: quando um mercado não achou o produto pelo código
     * mas o outro achou, busca no mercado que falhou pelo nome do produto.
     * Resolve o caso do produto cadastrado lá sem o EAN (só com o código
     * interno) — antes ele aparecia como "Não encontrado" mesmo existindo.
     *
     * Entra quando a falha foi ProductNotFound (produto ausente) ou erro de
     * transporte (redirect recusado, timeout, 5xx): o produto pode existir
     * com outro código interno, e a busca por nome é a chance de achá-lo.
     * Erro de login ou de credenciais nunca entra aqui — esse precisa de
     * relogin, não de outra busca. Roda em background, antes de mostrar o
     * resultado, e qualquer falha aqui só mantém o erro original.
     *
     * P6: PriceNotFound também entra — o produto foi achado por EAN, mas
     * sem preço. A descrição do produto achado vira a referência da busca
     * por nome no mesmo mercado, para achar outro cadastro dele com preço
     * (ex.: um segundo registro do mesmo EAN além do limite de 4
     * candidatos da busca por código). Só vale um match com preço e com
     * score aprovado, como no fallback normal.
     */
    private fun aplicarFallbackPorNome(
        codigo: String,
        clientA: CartazFacilClient?,
        clientB: CartazFacilClient?,
        resA: Result<PriceLookupResult>,
        resB: Result<PriceLookupResult>
    ): Pair<Result<PriceLookupResult>, Result<PriceLookupResult>> {
        val okA = resA.getOrNull()
        val okB = resB.getOrNull()
        if (falhaPermiteFallback(resA.exceptionOrNull()) && okB != null) {
            buscarPrecoPorNome(clientA, ehB = false, codigo, okB.product.description)
                ?.let { return Result.success(it) to resB }
        }
        if (falhaPermiteFallback(resB.exceptionOrNull()) && okA != null) {
            buscarPrecoPorNome(clientB, ehB = true, codigo, okA.product.description)
                ?.let { return resA to Result.success(it) }
        }
        // P6: produto achado por EAN mas sem preço — tenta por nome no
        // mesmo mercado, usando a descrição do produto achado.
        (resA.exceptionOrNull() as? PriceNotFoundException)?.product?.description?.let { desc ->
            buscarPrecoPorNome(clientA, ehB = false, codigo, desc)
                ?.let { return Result.success(it) to resB }
        }
        (resB.exceptionOrNull() as? PriceNotFoundException)?.product?.description?.let { desc ->
            buscarPrecoPorNome(clientB, ehB = true, codigo, desc)
                ?.let { return resA to Result.success(it) }
        }
        return resA to resB
    }

    /** Trava de colisão de código interno (v2.28): códigos internos
     *  (PLU) valem por mercado — o mesmo código pode ser outro produto
     *  no outro mercado (6231 é tomate no Carlão e farofa no
     *  Redemarket). Quando os dois mercados responderam com sucesso
     *  mas as descrições não compartilham NENHUM token relevante, são
     *  produtos diferentes e o preço do mercado B seria o de outro
     *  produto. Nesse caso, mantém o resultado de A como referência
     *  (escolha arbitrária: A é o primeiro mercado — heurística, não
     *  verdade de catálogo) e resolve B de novo pelo nome, usando a
     *  descrição de A; se o fallback não achar nada, B fica "Não
     *  encontrado" em vez de mostrar o preço errado.
     *  Não dispara quando as descrições são compatíveis (compartilham
     *  a marca/token principal) — produtos normais, com o nome escrito
     *  diferente em cada mercado, passam direto. */
    private fun resolverColisaoCodigo(
        codigo: String,
        clientA: CartazFacilClient?,
        clientB: CartazFacilClient?,
        resA: Result<PriceLookupResult>,
        resB: Result<PriceLookupResult>
    ): Pair<Result<PriceLookupResult>, Result<PriceLookupResult>> {
        val okA = resA.getOrNull() ?: return resA to resB
        val okB = resB.getOrNull() ?: return resA to resB
        if (!descricoesDivergentes(okA.product.description, okB.product.description)) return resA to resB
        val reResolvido = buscarPrecoPorNome(clientB, ehB = true, codigo, okA.product.description)
        return resA to (reResolvido?.let { Result.success(it) } ?: Result.failure(ProductNotFoundException()))
    }

    /** Duas descrições divergem quando não compartilham nenhum token
     *  relevante (a marca/token principal tem que bater). Sem tokens
     *  de um dos lados, não dá para afirmar divergência. */
    private fun descricoesDivergentes(descA: String, descB: String): Boolean {
        val tokA = tokensRelevantes(descA)
        val tokB = tokensRelevantes(descB)
        if (tokA.isEmpty() || tokB.isEmpty()) return false
        return tokA.none { a -> tokB.any { b -> tokensIguais(a, b) } }
    }

    /** O fallback por nome também roda quando a busca por código falhou por
     *  erro de transporte (redirect recusado, timeout, 5xx) e o outro
     *  mercado achou o produto: o produto pode existir com outro código
     *  interno, e a busca por nome é a chance de achá-lo. Erro de login
     *  ou de credenciais nunca entra aqui — esse precisa de relogin, não
     *  de outra busca. Se o fallback também falhar, o erro original é
     *  mantido. */
    private fun falhaPermiteFallback(e: Throwable?) =
        e is ProductNotFoundException || e is PriceNotFoundException ||
            e is CartazTransientException || e is java.io.IOException

    /** Busca o preço de um produto pelo nome no mercado que falhou por código.
     *  Em 2 etapas: (1) busca pela frase com os 3 primeiros termos relevantes
     *  (ex.: "iogurte chamyto confeito"); (2) se vier vazia, busca só pela
     *  marca (ex.: "chamyto") e avalia os candidatos localmente. A busca do
     *  Cartaz é por trecho exato e cada mercado abrevia a descrição do seu
     *  jeito ("IOG CHAMYTO 1+1 130G CEREAL CHOCOLAT"), então a comparação
     *  normaliza abreviações e aceita por prefixo. Só aceita o candidato se
     *  bater marca + tamanho e pelo menos 2 tokens além da marca (ou todos,
     *  quando só há 1), com 50% ou mais deles — evita trazer o preço de
     *  outro sabor ou tamanho. Testa no máximo 2 candidatos com preço,
     *  com timeout de 5 s por busca.
     *  v2.27 (hortifruti): produto sem marca ("Tomate Kg") tem 1 token só
     *  e a marca é null — o fallback nem rodava. Agora o primeiro token
     *  relevante vira a marca (a palavra do produto É o identificador) e
     *  o fallback aceita 1 token de 4+ letras; com demais vazio o score
     *  já é 1.0 no critério atual. */
    private fun buscarPrecoPorNome(
        client: CartazFacilClient?,
        ehB: Boolean,
        codigo: String,
        descricaoReferencia: String
    ): PriceLookupResult? {
        if (client == null) return null
        val refTokens = tokensRelevantes(descricaoReferencia)
        if (refTokens.isEmpty() || (refTokens.size < 2 && refTokens[0].length < 4)) return null
        // Hortifruti: sem marca, o primeiro token relevante vira a marca.
        val marca = marcaDaDescricao(descricaoReferencia) ?: refTokens[0]
        val refTamanho = tamanhoDe(descricaoReferencia)
        // v2.51: candidatos já tentados (sem preço) não são repetidos
        // na etapa seguinte — a etapa "marca kg" pode gastar as
        // tentativas em cadastros exatos sem preço e a etapa da marca
        // sozinha repetia os mesmos, nunca chegando ao cadastro com
        // preço mais abaixo na lista (abacaxi: exato na posição 9).
        val tentados = mutableSetOf<String>()
        // v2.47 (hortifruti 1 token): "Cenoura Kg Kg" (Carlão) vira só
        // [cenoura] — a frase da etapa 1 nem existia e a etapa 2 buscava
        // "cenoura" sozinha, que devolve centenas de resultados e o
        // "CENOURA KG" exato do Redemarket ficava fora da lista
        // retornada. Com 1 token, a etapa 1 busca "marca + kg" (frase
        // exata da plataforma estreita p/ o item por kg) antes da
        // marca sozinha.
        if (refTokens.size == 1) {
            avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, "$marca kg", descricaoReferencia, tentados)?.let { return it }
        }
        // Etapa 1: frase com os 3 primeiros termos.
        termoBuscaPorNome(descricaoReferencia)?.let { termo ->
            avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, termo, descricaoReferencia, tentados)?.let { return it }
        }
        // v2.55: ordem trocada entre mercados ("Oleo Abc Soja" x "Oleo
        // de Soja ABC"): a frase da etapa 1 é trecho exato e não acha;
        // marca curta de 3 letras ("abc") sozinha devolve lista enorme
        // ou nada. Busca marca+token e token+marca estreita sem
        // afrouxar o critério de aceite.
        if (marca != null) {
            for (token in refTokens.filter { !tokensIguais(it, marca) }) {
                avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, "$marca $token", descricaoReferencia, tentados)?.let { return it }
                avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, "$token $marca", descricaoReferencia, tentados)?.let { return it }
            }
        }
        // Etapa 2: só a marca (primeiro token que não seja palavra genérica).
        marca?.let {
            avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, it, descricaoReferencia, tentados)?.let { return it }
        }
        // v2.53: grafia diferente no outro mercado (berinjela x
        // beringela) — a busca da plataforma é por trecho exato, então
        // o canonico sozinho não acha o cadastro; busca também pela
        // variante de grafia da marca.
        val variante = when (marca) {
            "berinjela" -> "beringela"
            "beringela" -> "berinjela"
            "chuchu" -> "xuxu"
            "xuxu" -> "chuchu"
            else -> null
        }
        if (variante != null) {
            avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, "$variante kg", descricaoReferencia, tentados)?.let { return it }
            avaliarCandidatos(client, ehB, codigo, refTokens, refTamanho, marca, variante, descricaoReferencia, tentados)?.let { return it }
        }
        return null
    }

    /** Avalia os candidatos de uma busca por nome e devolve o preço do
     *  melhor deles, ou null se nenhum passar no critério.
     *  Desempate (v2.27): em empate de score, prefere o candidato com menos
     *  palavras a mais que a referência — o produto exato ("TOMATE KG",
     *  zero extras) antes de um molho de tomate qualquer (vários extras).
     *  Sem isso, com demais vazio todo candidato com "tomate" empata em 1.0
     *  e a ordem da plataforma decidia (a busca por "tomate" devolve 512). */
    private fun avaliarCandidatos(
        client: CartazFacilClient,
        ehB: Boolean,
        codigo: String,
        refTokens: List<String>,
        refTamanho: String?,
        marca: String?,
        termo: String,
        refDescricao: String,
        tentados: MutableSet<String> = mutableSetOf()
    ): PriceLookupResult? {
        val candidatos = buscarComRelogin(client, ehB, termo, timeoutMs = 5000) ?: return null
        val ordenados = candidatos.distinctBy { it.id }
            .mapNotNull { produto ->
                val tokens = tokensRelevantes(produto.description)
                if (tokens.isEmpty()) return@mapNotNull null
                val score = pontuarCandidato(refTokens, refTamanho, marca, tokens, tamanhoDe(produto.description), refDescricao, produto.description)
                    ?: return@mapNotNull null
                val extras = tokens.count { cand -> refTokens.none { tokensIguais(it, cand) } }
                // v2.51: candidato exato = mesmos tokens da referência
                // depois de normalizar unidade (ABACAXI UND x Abacaxi
                // un). Exato vem antes de qualquer outro aceito.
                val exato = tokens.size == refTokens.size &&
                    tokens.all { cand -> refTokens.any { tokensIguais(it, cand) } }
                Triple(produto, score, extras) to exato
            }.sortedWith(
                compareByDescending<Pair<Triple<CartazProduct, Double, Int>, Boolean>> { it.second }
                    .thenByDescending { it.first.second }
                    .thenBy { it.first.third }
            )
        // v2.47/v2.51: hortifruti de 1 token (demais vazio) testa até
        // 12 candidatos exatos — a busca "abacaxi" devolve 225 linhas
        // e o cadastro com preço (ABACAXI UND 1339) estava na posição
        // 9, atrás de cadastros exatos sem preço que esgotavam o
        // limite antigo de 4; no geral continua 2. Quem já foi tentado
        // numa etapa anterior não conta de novo.
        val demaisVazio = refTokens.none { !tokensIguais(it, marca ?: "") }
        var tentativas = 0
        for ((triple, _) in ordenados) {
            if (tentativas >= if (demaisVazio) 12 else 2) break
            val produto = triple.first
            if (!tentados.add(produto.id)) continue
            tentativas++
            // Se a busca relogou (rodízio), o cliente válido é o atual
            // do mercado, não o capturado com a sessão caída.
            val clientePreco = (if (ehB) clientB else clientA) ?: client
            val achado = runCatching { clientePreco.lookupPriceForProduct(produto, codigo, timeoutMs = 5000) }.getOrNull()
            if (achado != null) {
                // v2.63: fallback por nome também respeita o preço da
                // loja guardado — antes só a consulta direta por
                // código aplicava, e buscar pelo nome fora da loja
                // voltava o preço maior do sistema.
                return if (ehB) {
                    aplicarCacheTerminal(store.mercadoB(), codigo, Result.success(achado))
                        .getOrNull() ?: achado
                } else achado
            }
        }
        return null
    }

    /** Critério de aceite do fallback por nome. Portas: a marca tem que
     *  bater, e o tamanho, quando os dois lados têm, tem que ser igual.
     *  P2: "com" x "sem" também é porta — um lado "COM SAL" e o outro
     *  "SEM SAL" (ou "C/ SAL" x "SEM SAL") são produtos diferentes, e o
     *  mesmo vale para "sem glúten/lactose". Depois conta quantos tokens
     *  além da marca batem (sabor, tipo): exige pelo menos 2 — ou todos,
     *  quando só há 1 — e 50% ou mais. Ex.: "Iogurte Chamyto Confeito
     *  130g Morango Choc" aceita "IOG CHAMYTO 1+1 130G CEREAL CHOCOLAT"
     *  (iogurte~iog, choc~chocolat), mas rejeita "IOG CHAMYTO 1+1 130G
     *  CEREAL COLORIDO" (só iogurte bate) e qualquer outro tamanho
     *  (170g, 360g...). */
    private fun pontuarCandidato(
        refTokens: List<String>,
        refTamanho: String?,
        marca: String?,
        candTokens: List<String>,
        candTamanho: String?,
        refDescricao: String,
        candDescricao: String
    ): Double? {
        if (marca == null) return null
        if (!candTokens.any { tokensIguais(it, marca) }) return null
        if (refTamanho != null && candTamanho != null && refTamanho != candTamanho) return null
        // P2: guarda de negação — rejeita quando um lado diz "com" e o
        // outro diz "sem". Só há desacordo quando os dois lados têm
        // marcador: se um lado omite o qualificador, não dá para afirmar
        // que são produtos diferentes.
        val sinalRef = sinalComSem(refDescricao)
        val sinalCand = sinalComSem(candDescricao)
        if (sinalRef != null && sinalCand != null && sinalRef != sinalCand) return null
        val demais = refTokens.filter { !tokensIguais(it, marca) }
        // v2.27 (hortifruti): quando não há tokens além da marca (a
        // referência é só a palavra do produto, ex. "tomate"), o
        // candidato não pode ter palavra a mais — senão um molho de
        // tomate pontuaria 1.0 para o tomate. O exato ("TOMATE KG")
        // passa; "MOLHO DE TOMATE" e "TOMATE CEREJA" são rejeitados.
        // v2.53: qualificador genérico de origem/cor no candidato
        // ("AMEIXA NACIONAL" x referência "Ameixa Kg") não é outro
        // produto — mas só quando a referência é a palavra pura; se a
        // referência traz o qualificador, ele continua distinguindo
        // (nacional x importada não casa). "seca" NÃO entra: ameixa
        // seca é outro produto.
        val qualificadoresGenericos = setOf(
            "nacional", "importada", "importado", "vermelha", "vermelho",
            "fresca", "fresco"
        )
        if (demais.isEmpty() && candTokens.any {
                !tokensIguais(it, marca) && it !in qualificadoresGenericos
            }) return null
        val acertos = demais.count { ref -> candTokens.any { tokensIguais(it, ref) } }
        val minimo = minOf(2, demais.size)
        if (acertos < minimo) return null
        val score = if (demais.isEmpty()) 1.0 else acertos.toDouble() / demais.size
        return if (score >= 0.5) score else null
    }

    /** Sinal com/sem da descrição: 'C' para "com" (ou "C/", ex. "C/ SAL",
     *  "C/OVOS") e 'S' para "sem" (ou "S/", ex. "S/ SAL"). Quando os dois
     *  marcadores aparecem na mesma descrição, vale o primeiro. Null
     *  quando a descrição não traz nenhum dos dois. */
    private fun sinalComSem(descricao: String): Char? {
        val s = limparDescricao(descricao).lowercase()
        val marcadores = listOf(
            Regex("\\bsem\\b") to 'S',
            Regex("\\bs/") to 'S',
            Regex("\\bcom\\b") to 'C',
            Regex("\\bc/") to 'C'
        )
        var melhor: Pair<Int, Char>? = null
        for ((re, sinal) in marcadores) {
            re.find(s)?.let { m ->
                if (melhor == null || m.range.first < melhor!!.first) melhor = m.range.first to sinal
            }
        }
        return melhor?.second
    }

    /** Dois tokens batem quando são iguais depois de normalizar as
     *  abreviações mais comuns, ou quando um é prefixo do outro com pelo
     *  menos 4 letras (choc ~ chocolat, nestl ~ nestle). P3: o plural
     *  também é normalizado antes de comparar — "ovo" = "ovos",
     *  "cereal" = "cereais" (só para tokens com 4+ letras). */
    private fun tokensIguais(a: String, b: String): Boolean {
        val na = singular(a)
        val nb = singular(b)
        if (na == nb) return true
        if (canonico(na) == canonico(nb)) return true
        val menor = minOf(na.length, nb.length)
        return menor >= 4 && (na.startsWith(nb) || nb.startsWith(na))
    }

    /** Singular de um token: remove o "s" final de tokens com 4+ letras. */
    private fun singular(token: String): String =
        if (token.length >= 4 && token.endsWith("s")) token.dropLast(1) else token

    /** Forma canônica das abreviações que cada mercado usa de um jeito. */
    private fun canonico(token: String): String = when (token) {
        "iog", "iogurte" -> "iogurte"
        "choc", "chocolat", "chocolate" -> "choc"
        "mor", "morango" -> "morango"
        "trad", "tradicional" -> "trad"
        "liq", "liquido" -> "liq"
        "ferm", "fermentado" -> "ferm"
        "prot", "proteina" -> "prot"
        // v2.43: "Req" (Carlão) x "Requeijao" (Redemarket) — Pedra Selada
        "req", "requeijao" -> "requeijao"
        // v2.53: grafia diferente do mesmo hortifruti entre mercados
        // (Carlão "Beringela" com G x Redemarket "Berinjela" com J)
        "beringela", "berinjela" -> "berinjela"
        "xuxu", "chuchu" -> "chuchu"
        else -> token
    }

    /** v2.49: unidade por extenso vira abreviação — o Carlão escreve
     *  "Laranja Pera Kilo" e o Redemarket "LARANJA PERA KG"; sem isso
     *  "kilo" (4 letras) virava token relevante, entrava nos "demais"
     *  e o candidato certo era rejeitado (só "pera" batia, mínimo 2).
     *  Com número grudado ou separado vira tamanho ("5 kilos" -> "5kg",
     *  "500 gramas" -> "500g"); solta vira a abreviação, que o filtro
     *  de tokens já descarta ("kilo" -> "kg", "duzia" -> "dz").
     *  "pacote" -> "pct" pelo mesmo motivo do "pct" já ser stopword:
     *  é embalagem genérica, um mercado escreve e o outro não. */
    private fun normalizarUnidades(s: String): String {
        var t = semAcentos(s)
        // "1,250g"/"1.250ml" = 1250 (milhar): sem juntar, o split por
        // não-alfanumérico virava tamanho "250g" e o matcher rejeitava
        // o candidato certo do outro mercado ("1250g") na porta do
        // tamanho — Iogurte Nestlé Gar 1,250g não achava no Redemarket.
        t = Regex("\\b(\\d+)[.,](\\d{3})\\s*(g|gr|ml)\\b").replace(t, "$1$2$3")
        t = Regex("\\b(\\d+)\\s*(?:kilos?|quilos?)\\b").replace(t, "$1kg")
        t = Regex("\\b(\\d+)\\s*gramas?\\b").replace(t, "$1g")
        t = Regex("\\b(\\d+)\\s*litros?\\b").replace(t, "$1l")
        t = Regex("\\b(\\d+)\\s*unidades?\\b").replace(t, "$1un")
        t = Regex("\\b(?:kilos?|quilos?)\\b").replace(t, "kg")
        t = Regex("\\bgramas?\\b").replace(t, "g")
        t = Regex("\\blitros?\\b").replace(t, "l")
        t = Regex("\\bunidades?\\b").replace(t, "un")
        t = Regex("\\bduzias?\\b").replace(t, "dz")
        t = Regex("\\bpacotes?\\b").replace(t, "pct")
        // v2.50: unidade abreviada de hortifruti — o Redemarket cadastra
        // "ABACAXI UND" (cód. 1339) e o Carlão "Abacaxi Kg"; "und"
        // (3 letras) virava token relevante e, com demais vazio, o
        // candidato exato era rejeitado por "palavra a mais". Idem
        // maço/peça (coentro, alface): são unidade de venda, não
        // parte do nome do produto.
        t = Regex("\\bund\\b").replace(t, "un")
        t = Regex("\\bmacos?\\b").replace(t, "un")
        t = Regex("\\bpecas?\\b").replace(t, "un")
        return t
    }

    /** Tamanho da descrição (130g, 1l, 12un...), normalizado (130gr vira
     *  130g). P5: "12un"/"6un" também é tamanho — protege a quantidade
     *  de unidades (12un x 6un não é o mesmo produto) e tira o "12un"
     *  dos tokens descritivos. */
    private fun tamanhoDe(descricao: String): String? =
        normalizarUnidades(limparDescricao(descricao).lowercase()).split(Regex("[^a-z0-9]+"))
            .firstOrNull { it.matches(Regex("\\d+(g|gr|kg|ml|l|lt|un)")) }
            ?.replace(Regex("gr$"), "g")
            ?.replace(Regex("lt$"), "l")

    /** Tokens relevantes da descrição: minúsculos, sem tamanhos, sem
     *  embalagem (un/bdj/pct/cx/pt) e sem stopwords. "alimen/alim" e
     *  "inf/infantil" também são stopwords: são descritores genéricos
     *  que mudam de mercado para mercado (o Carlão escreve "Alimen Inf
     *  Neston", o Redemarket escreve "Cereal Neston") e, sem isso, o
     *  "alimen" era escolhido como marca e a busca por nome não achava
     *  nada — foi o caso do Neston 210g 3 Cereais no Redemarket. P4:
     *  "emb", "sache" e "gar" também são stopwords de embalagem.
     *  v2.32: "dona" é stopword — o Redemarket cadastra "FARINHA D
     *  BENTA TRIGO" (o "d" some pelo tamanho mínimo) e o Carlão
     *  "FARINHA DONA BENTA TRIGO"; sem isso "dona" virava a marca da
     *  referência e o candidato do Redemarket era rejeitado na porta
     *  da marca. Com a stopword os dois lados viram [farinha, benta,
     *  trigo] e a marca passa a ser "benta".
     *  v2.52: "comum" também é stopword — é qualificador genérico da
     *  variedade padrão, não distintivo: o Carlão cadastra "Brocolis
     *  Comum un" e o Redemarket só "BROCOLIS UND" (cód. 8947). Sem
     *  isso a referência virava [brocolis, comum], o candidato puro
     *  batia 0 dos "demais" e era rejeitado; a busca "brocolis comum"
     *  também devolve 0 linhas lá. Com a stopword os dois lados viram
     *  [brocolis] e a regra de demais vazio continua barrando o
     *  "BROCOLIS AMERICANO UND"/orgânico (palavra a mais). */
    private fun tokensRelevantes(descricao: String): List<String> =
        normalizarUnidades(limparDescricao(descricao).lowercase())
            .split(Regex("[^a-z0-9]+"))
            .filter { token ->
                token.length >= 3 &&
                    token !in listOf("un", "unid", "familia", "bdj", "bj", "pct", "cx", "pt", "alimen", "alim", "inf", "infantil", "emb", "sache", "gar", "garrafa", "frasco", "dona", "comum") &&
                    !token.matches(Regex("\\d+(g|gr|kg|ml|l|lt|un)"))
            }
            // v2.47: token repetido na descrição ("Cenoura Kg Kg",
            // palavra duplicada do cadastro) conta uma vez só — sem
            // isso o score e os "demais" inflam e o exato perde.
            .distinct()

    /** Marca provável: primeiro token relevante que não seja palavra
     *  genérica de tipo de produto. Ex.: em "iogurte chamyto confeito"
     *  a marca é "chamyto"; em "leite ninho 400g" é "ninho". P1: a lista
     *  inclui as abreviaturas que os catálogos usam no lugar do tipo
     *  ("deterg", "sabao", "lava", "roupa", "sobremesa", "forma"...),
     *  senão a "marca" virava palavra de tipo e a busca no outro mercado
     *  procurava a palavra errada — foi o caso do Tixan ("lava") e do
     *  Omo ("deterg"). "tio" também é genérico, para "Tio João" virar
     *  "joao", o token mais distintivo. */
    private fun marcaDaDescricao(descricao: String): String? {
        val genericos = setOf(
            "iog", "iogurte", "leite", "arroz", "feijao", "acucar", "oleo", "cafe",
            "cha", "suco", "nectar", "biscoito", "bolacha", "chocolate", "sabonete",
            "shampoo", "detergente", "agua", "refrigerante", "cerveja", "vinho",
            "massa", "macarrao", "farinha", "manteiga", "queijo", "presunto",
            "frango", "carne", "peixe", "pao", "bolo", "sorvete", "petit", "suisse",
            "creme", "doce", "geleia", "molho", "tempero", "sal", "azeite", "vinagre",
            "milho", "ervilha", "sardinha", "atum", "achocolatado", "cereal", "confeito",
            "deterg", "sabao", "bisc", "achoc", "lava", "roupa", "tomate", "forma",
            "ovo", "ovos", "sobremesa", "verde", "mandioca", "alcool", "tio",
            "trad", "tradicional", "req", "requeijao"
        )
        return tokensRelevantes(descricao).firstOrNull { it !in genericos }
    }

    /** Termo de busca a partir da descrição: 3 primeiros tokens relevantes,
     *  sem tamanhos (130g, 1l), sem "un/bdj/pct" e sem stopwords. */
    private fun termoBuscaPorNome(descricao: String): String? {
        val tokens = tokensRelevantes(descricao)
        if (tokens.size < 2) return null
        return tokens.take(3).joinToString(" ")
    }

    /** Nome do clube de cada mercado na caixa preta: o segundo preço
     *  vem do sistema dos dois (Plus no Redemarket, Clube Carlão no
     *  Carlão — confirmado em campo em 2026-12-14, a caixa já aparecia
     *  no cartão do Carlão escrita "cliente plus"). */
    private fun rotuloClube(baseUrl: String): String =
        if (baseUrl.contains("carlao", ignoreCase = true)) "clube carlão" else "cliente plus"

    /** Etiqueta de desconto do cartão (Plus e/ou ELO): substitui a linha
     *  do preço cheio. O cheio vai na caixa vermelha e cada desconto
     *  ganha a sua caixa — preta "cliente plus", verde escura "elo".
     *  Só Plus ou só ELO: as duas caixas lado a lado, no padrão da
     *  etiqueta Plus. Os dois juntos: o ELO desce para a segunda linha
     *  (o cheio aparece uma só vez). Sem desconto: volta o preço cheio
     *  simples. Mercado pendente: mantém o skeleton, sem tocar no preço. */
    private fun aplicarEtiquetaDesconto(
        preco: TextView,
        tag: LinearLayout,
        cheio: TextView,
        boxPlus: LinearLayout,
        rotuloPlus: TextView,
        valorPlus: TextView,
        boxElo1: LinearLayout,
        valorElo1: TextView,
        linhaElo: LinearLayout,
        valorElo2: TextView,
        precoTxt: String,
        rotuloPlusTxt: String,
        plusValor: String?,
        eloValor: String?,
        pendente: Boolean
    ) {
        if (pendente) {
            // Mercado ainda não respondeu: o preço continua com o
            // skeleton, sem texto de erro — a resposta chega depois.
            preco.visibility = View.VISIBLE
            tag.visibility = View.GONE
            return
        }
        if (plusValor == null && eloValor == null) {
            preco.visibility = View.VISIBLE
            tag.visibility = View.GONE
            preco.text = precoTxt
            return
        }
        preco.visibility = View.GONE
        tag.visibility = View.VISIBLE
        cheio.text = precoTxt
        val soElo = plusValor == null
        boxPlus.visibility = if (plusValor != null) View.VISIBLE else View.GONE
        if (plusValor != null) { valorPlus.text = plusValor; rotuloPlus.text = rotuloPlusTxt }
        // ELO sozinho ocupa o lugar do Plus na 1ª linha; com Plus junto,
        // desce para a 2ª linha.
        boxElo1.visibility = if (eloValor != null && soElo) View.VISIBLE else View.GONE
        if (eloValor != null && soElo) valorElo1.text = eloValor
        linhaElo.visibility = if (eloValor != null && !soElo) View.VISIBLE else View.GONE
        if (eloValor != null && !soElo) valorElo2.text = eloValor
    }

    /**
     * Renderiza os cartões com o que já chegou. Na renderização parcial
     * (efeitosFinais = false) o mercado que ainda não respondeu fica com
     * o skeleton, sem texto de erro; na final (efeitosFinais = true) roda
     * também tudo o que só pode acontecer uma vez por consulta (alerta de
     * queda, histórico, som, cesta, item da lista e busca de foto em
     * segundo plano). A ordenação, o selo e a diferença usam o PREÇO
     * CHEIO: o Plus e o ELO são condicionais (clube, cartão de crédito),
     * então são só exibição.
     */
    private fun mostrarResultado(
        codigo: String,
        resA: Result<PriceLookupResult>?,
        resB: Result<PriceLookupResult>?,
        efeitosFinais: Boolean = true
    ) {
        val ma = store.mercadoA()
        val mb = store.mercadoB()

        val okA = resA?.getOrNull()
        val okB = resB?.getOrNull()
        val precoValA = okA?.price?.amount
        val precoValB = okB?.price?.amount
        // Mercado pendente (ainda sem resposta): fica por último na
        // ordenação e mantém o skeleton até responder.
        val pendenteA = resA == null
        val pendenteB = resB == null
        val aguardando = pendenteA || pendenteB

        // Ordena: o MENOR preço sempre fica em cima.
        data class Item(val nome: String, val precoTxt: String, val valor: BigDecimal?, val plusValor: String?, val eloValor: String?, val rotuloPlus: String, val pendente: Boolean = false, val unitario: String? = null, val minMax: String? = null)
        val itens = listOf(
            Item(ma.nome, okA?.let { "R$ ${it.price.display}" } ?: erroCurto(resA), precoValA,
                okA?.price?.plus?.let { "R$ ${it.display}" },
                okA?.price?.elo?.let { "R$ ${it.display}" }, rotuloClube(ma.baseUrl), pendenteA,
                unitario = okA?.let { precoUnitario(it.product.description, precoValA!!) },
                minMax = okA?.let { minMaxTexto(codigo, ma.nome, precoValA!!) }),
            Item(mb.nome, okB?.let { "R$ ${it.price.display}" } ?: erroCurto(resB), precoValB,
                okB?.price?.plus?.let { "R$ ${it.display}" },
                okB?.price?.elo?.let { "R$ ${it.display}" }, rotuloClube(mb.baseUrl), pendenteB,
                unitario = okB?.let { precoUnitario(it.product.description, precoValB!!) },
                minMax = okB?.let { minMaxTexto(codigo, mb.nome, precoValB!!) })
        ).sortedWith(compareBy({ it.pendente }, { it.valor == null }, { it.valor ?: BigDecimal.ZERO }))

        val top = itens[0]
        val bottom = itens[1]
        val soUm = (precoValA != null) != (precoValB != null)

        // Skeleton: na final, para tudo (como antes). Na parcial, para só
        // o que já chegou — o cartão de cima é sempre um mercado que já
        // respondeu; o de baixo só para quando ele também responder.
        if (efeitosFinais) {
            pararSkeletonDados()
        } else {
            val descricaoParcial = okA?.product?.description ?: okB?.product?.description
            if (descricaoParcial != null) pararSkeletonDe(txtProduto)
            if (!top.pendente) pararSkeletonDe(precoA)
            if (!bottom.pendente) pararSkeletonDe(precoB)
        }

        val codProduto = okA?.product?.code ?: okB?.product?.code ?: "-"
        txtCodigo.text = if (codProduto == "-") codigo
            else if (codProduto == codigo) codigo else "$codProduto · $codigo"
        val descricao = okA?.product?.description ?: okB?.product?.description
        if (descricao != null) {
            txtProduto.text = bonito(limparDescricao(descricao))
        } else if (efeitosFinais) {
            txtProduto.text = bonito(limparDescricao("Produto não encontrado nos mercados."))
        }

        nomeA.text = top.nome
        aplicarEtiquetaDesconto(precoA, tagPlusA, cheioA, boxPlusA, rotuloPlusA, valorPlusA, boxEloA, valorEloA, linhaEloA, valorElo2A, top.precoTxt, top.rotuloPlus, top.plusValor, top.eloValor, top.pendente)
        if (!top.pendente && top.plusValor == null && top.eloValor == null) {
            precoA.setTextColor(if (top.valor != null) 0xFF4ADE80.toInt() else 0xFFD7DBEA.toInt())
        }
        nomeB.text = bottom.nome
        aplicarEtiquetaDesconto(precoB, tagPlusB, cheioB, boxPlusB, rotuloPlusB, valorPlusB, boxEloB, valorEloB, linhaEloB, valorElo2B, bottom.precoTxt, bottom.rotuloPlus, bottom.plusValor, bottom.eloValor, bottom.pendente)

        // v2.29: R$/kg (ou R$/L) e menor/maior preço do histórico — linhas
        // discretas abaixo do preço (ou da etiqueta Plus/ELO) de cada
        // cartão. Só aparecem quando há o que mostrar; mercado pendente
        // ou sem preço não mostra nada.
        aplicarLinhaExtra(txtUnitarioA, top.unitario)
        aplicarLinhaExtra(txtMinMaxA, top.minMax)
        aplicarLinhaExtra(txtUnitarioB, bottom.unitario)
        aplicarLinhaExtra(txtMinMaxB, bottom.minMax)

        // A logo acompanha o mercado (não o cartão)
        val urlTop = if (itens[0].nome == ma.nome) ma.baseUrl else mb.baseUrl
        val urlBottom = if (itens[1].nome == ma.nome) ma.baseUrl else mb.baseUrl
        aplicarLogo(logoA, urlTop)
        aplicarLogo(logoB, urlBottom)

        cardA.setBackgroundResource(
            if (top.valor != null) R.drawable.bg_card_vencedor else R.drawable.bg_card_normal
        )
        // Sem selo enquanto o outro mercado não respondeu: o "MENOR
        // PREÇO" só é verdade quando os dois preços já chegaram.
        seloA.visibility = if (!aguardando && top.valor != null) View.VISIBLE else View.INVISIBLE
        seloA.text = if (soUm) "ÚNICO PREÇO" else "★ MENOR PREÇO"

        cardB.setBackgroundResource(R.drawable.bg_card_normal)
        seloB.visibility = if (top.valor != null && bottom.valor != null) View.VISIBLE else View.INVISIBLE

        // Na renderização intermediária (os dois responderam, mas o
        // fallback por nome ainda vai rodar), não afirmar "Só X tem": o
        // outro mercado pode achar o produto pelo nome.
        val fallbackPendente = !efeitosFinais && !aguardando && !consultaFinalizada &&
            ((falhaPermiteFallback(resA?.exceptionOrNull()) && okB != null) ||
                (falhaPermiteFallback(resB?.exceptionOrNull()) && okA != null))

        txtDiff.text = when {
            aguardando -> "Aguardando o outro mercado…"
            fallbackPendente -> "Verificando o outro mercado…"
            precoValA != null && precoValB != null -> {
                val dif = (precoValA - precoValB).abs()
                val venc = if (precoValA <= precoValB) ma.nome else mb.nome
                "Diferença de R$ ${fmt(dif)} — melhor preço: $venc"
            }
            precoValA != null -> "Só ${ma.nome} tem este produto."
            precoValB != null -> "Só ${mb.nome} tem este produto."
            else -> "Preço indisponível nos dois mercados."
        }

        // Alerta de queda e histórico: uma única vez por consulta, na
        // renderização final — senão o mesmo preço seria registrado e
        // comparado várias vezes.
        val descHist = okA?.product?.description ?: okB?.product?.description ?: ""
        if (efeitosFinais) {
            // Alerta de queda de preço (compara com o histórico local)
            val alertas = mutableListOf<String>()
            if (okA != null) alertas += alertaQueda(codigo, ma.nome, precoValA!!)
            if (okB != null) alertas += alertaQueda(codigo, mb.nome, precoValB!!)
            alertas.filter { it.isNotEmpty() }.forEach { txtDiff.append("\n" + it) }

            // Grava o preço atual no histórico (para comparações futuras)
            val agora = System.currentTimeMillis()
            if (okA != null) historicoStore.registrar(RegistroPreco(codigo, descHist, ma.nome, precoValA!!.toDouble(), agora))
            if (okB != null) historicoStore.registrar(RegistroPreco(codigo, descHist, mb.nome, precoValB!!.toDouble(), agora))
        }

        if (efeitosFinais && (okA != null || okB != null)) {
            // som diferente quando a diferença entre mercados é significativa
            val temOferta = precoValA != null && precoValB != null &&
                kotlin.math.abs(precoValA.subtract(precoValB).toDouble()) /
                maxOf(precoValA.toDouble(), precoValB.toDouble()) >= 0.03
            soundPool?.play(if (temOferta) alertaId else bipId, 1f, 1f, 1, 0, 1f)
            // soma na cesta do dia
            if (precoValA != null) cestaA += precoValA.toDouble()
            if (precoValB != null) cestaB += precoValB.toDouble()
            atualizarCesta()
            // Aprende o EAN dos códigos internos (foto funciona ao buscar pelo código do mercado).
            // v2.28: a chave leva o mercado junto ("E:A:6231" / "E:B:6231") — o código
            // interno sozinho não identifica o produto (6231 é tomate no Carlão e
            // farofa no Redemarket) e um E: antigo podia devolver o EAN errado.
            if (eanValido(codigo)) {
                okA?.product?.code?.let { eanCache["E:A:$it"] = codigo }
                okB?.product?.code?.let { eanCache["E:B:$it"] = codigo }
                salvarEanCache()
            }
        }
        if (okA != null || okB != null) {
            // Foto prioriza: imagem já aprendida por descrição > EAN digitado > EAN aprendido > busca por nome
            val normA = okA?.product?.description?.let { normDesc(it) }
            val normB = okB?.product?.description?.let { normDesc(it) }
            // v2.28: as descrições divergem quando os dois mercados
            // trouxeram produtos diferentes pelo mesmo código (colisão
            // de PLU — 6231 é tomate no Carlão e farofa no Redemarket).
            // Nesse caso a foto não pode vir do outro mercado: ela
            // pertence a um dos dois produtos, não se sabe a qual.
            val divergentes = okA != null && okB != null &&
                descricoesDivergentes(okA.product.description, okB.product.description)
            // A imagem da plataforma é de UM mercado só: aprende e
            // mostra sob a descrição DESSE mercado. Antes, a imagem do
            // B era aprendida sob a norma de A — numa colisão, a foto
            // da farofa ficava gravada como foto do tomate e repetia em
            // toda consulta seguinte.
            val imagemCartaz: String?
            val normImagem: String?
            if (okB?.product?.imageUrl != null) {
                imagemCartaz = okB.product.imageUrl
                normImagem = normB
            } else if (okA?.product?.imageUrl != null) {
                imagemCartaz = okA.product.imageUrl
                normImagem = normA
            } else {
                imagemCartaz = null
                normImagem = null
            }
            // Foto aprendida: com descrições divergentes, só vale a do
            // produto do título (normA); a do outro mercado é a foto de
            // outro produto.
            val normTitulo = normA ?: normB
            val imgAprendida = if (divergentes) {
                normTitulo?.let { eanCache["I:$it"] }
            } else {
                normA?.let { eanCache["I:$it"] }
                    ?: normB?.let { eanCache["I:$it"] }
            }
            // v2.28: o mapa E: agora leva o mercado junto ("E:A:6231" /
            // "E:B:6231") — o código interno sozinho não identifica o
            // produto, e um E: antigo podia devolver o EAN da farofa
            // numa consulta de tomate.
            val eanImagem = when {
                eanValido(codigo) -> codigo
                else -> eanCache["E:${if (okA?.product?.code != null) "A" else "B"}:$codProduto"]
                    ?: normA?.let { eanCache["N:$it"] }
                    ?: normB?.let { eanCache["N:$it"] }
                    // v2.37: catálogo embutido (descrição/código do
                    // Redemarket -> EAN) — busca escrita sem EAN
                    // aprendido ainda acha a foto pelo código de barras.
                    ?: eanDoCatalogo(okB?.product?.code, normA, normB)
                    ?: codigo
            }
            when {
                !imagemCartaz.isNullOrBlank() && !divergentes -> {
                    if (!normImagem.isNullOrBlank()) {
                        eanCache["I:$normImagem"] = imagemCartaz
                        if (eanValido(codigo)) eanCache["N:$normImagem"] = codigo
                        salvarEanCache()
                    }
                    mostrarImagem(imagemCartaz)
                }
                imgAprendida != null -> {
                    mostrarImagem(imgAprendida)
                    // v2.62: foto aprendida (URL) entra para o banco
                    // offline do aparelho, se o EAN é conhecido.
                    if (eanValido(eanImagem)) {
                        FotosEmbutidas.salvarNoBanco(this, eanImagem, imgAprendida)
                    }
                }
                // v2.35: foto da linha escolhida na busca por nome (a
                // plataforma já a mostrava; sem EAN não há OFF/OPF).
                // Aprende sob a descrição de origem p/ repetir depois.
                !fotoOrigemConsulta.isNullOrBlank() -> {
                    descricaoOrigemConsulta?.let { desc ->
                        eanCache["I:${normDesc(desc)}"] = fotoOrigemConsulta!!
                        salvarEanCache()
                    }
                    mostrarImagem(fotoOrigemConsulta)
                }
                // v2.62: foto offline pelo EAN resolvido — cobre a
                // busca por nome/código interno, em que o EAN só é
                // conhecido depois da resposta do mercado/catálogo.
                // Sem rede e já na renderização parcial.
                eanValido(eanImagem) &&
                    FotosEmbutidas.caminhoPara(this, eanImagem) != null ->
                    mostrarImagem(FotosEmbutidas.caminhoPara(this, eanImagem))
                // Busca em segundo plano (imagePool): ANTES essa chamada
                // travava a tela por até 2,5 s, porque o loop de espera
                // rodava na thread da interface. O preço já aparece na
                // hora; a foto chega depois, via mostrarImagem — que já
                // preenche ultimoItem.imagem quando ela chega.
                // Só começa na renderização final: na parcial ela
                // disputaria com a foto direta do mercado que ainda vai
                // responder (a foto do Cartaz e a aprendida já valem
                // desde a primeira resposta, acima).
                efeitosFinais -> imageLookupFuture = imagePool.submit { buscarImagemProduto(eanImagem, descHist) }
            }
        } else {
            // Nenhum mercado achou o produto: limpa a foto da consulta
            // anterior, senão ela fica na tela como se fosse deste produto.
            mostrarImagem(null)
        }


        // Prepara o item para a lista de compras (uma única vez, na final)
        if (efeitosFinais) {
            val desc = okA?.product?.description ?: okB?.product?.description ?: ""
            ultimoItem = when {
                precoValA != null && precoValB != null -> {
                    val vencA = precoValA <= precoValB
                    ItemLista(
                        descricao = desc, codigo = codigo,
                        precoDisplay = "R$ ${(if (vencA) okA else okB)!!.price.display}",
                        precoValor = (if (vencA) precoValA else precoValB).toDouble(),
                        mercado = if (vencA) ma.nome else mb.nome,
                        economiaDisplay = "R$ ${fmt((precoValA - precoValB).abs())}",
                        economiaValor = (precoValA - precoValB).abs().toDouble(),
                        imagem = ultimaImagem ?: ""
                    )
                }
                precoValA != null -> ItemLista(desc, codigo, "R$ ${okA!!.price.display}",
                    precoValA.toDouble(), ma.nome, "", 0.0, ultimaImagem ?: "")
                precoValB != null -> ItemLista(desc, codigo, "R$ ${okB!!.price.display}",
                    precoValB.toDouble(), mb.nome, "", 0.0, ultimaImagem ?: "")
                else -> null
            }
            btnSalvar.visibility = if (ultimoItem != null) View.VISIBLE else View.GONE
        }

        atualizarIndicadorConexao()
        // Rola para o resultado uma única vez por consulta (na primeira
        // resposta com preço); a etiqueta Plus que chega depois não rola
        // a tela de novo.
        if ((okA != null || okB != null) && !consultaEnquadrada) {
            consultaEnquadrada = true
            enquadrarResultado()
        }
    }

    private fun enquadrarResultado() {
        mainScrollView.post {
            val conteudo = mainScrollView.getChildAt(0) ?: return@post
            val maxScroll = (conteudo.height - mainScrollView.height).coerceAtLeast(0)
            val destino = (productImageFrame.top - dp(8)).coerceIn(0, maxScroll)
            mainScrollView.smoothScrollTo(0, destino)
        }
    }

    private fun salvarNaLista() {
        val item = ultimoItem ?: return
        val somou = listaStore.incrementarSeExistir(item.codigo, item.mercado, item.precoDisplay)
        if (!somou) listaStore.adicionar(item)
        btnSalvar.visibility = View.GONE
        ultimoItem = null
        atualizarBadgeLista()
        Toast.makeText(this,
            if (somou) "Quantidade atualizada 🛒" else "Salvo na lista 🛒",
            Toast.LENGTH_SHORT).show()
    }

    /** Mostra o total acumulado da sessão nos dois mercados (segure pra zerar). */
    private fun atualizarCesta() {
        val ma = store.mercadoA()
        val mb = store.mercadoB()
        if (cestaA <= 0 && cestaB <= 0) {
            txtCesta.visibility = View.GONE
            return
        }
        txtCesta.text = "🧺 Cesta: ${ma.nome} " + moeda(cestaA) + " · ${mb.nome} " + moeda(cestaB) +
            "  (segure p/ zerar)"
        txtCesta.visibility = View.VISIBLE
    }

    private fun moeda(v: Double): String =
        String.format(Locale("pt", "BR"), "R$ %.2f", v)

    /** Uma vez por dia: mostra produtos consultados cujo preço caiu hoje.
     *  Roda em segundo plano: antes lia e agrupava o histórico inteiro na
     *  thread da interface, na abertura do app. */
    private fun verificarOfertasDoDia() {
        pool.execute {
            try {
                val hoje = System.currentTimeMillis() / 86_400_000L
                val marcador = getSharedPreferences("app_lock", MODE_PRIVATE)
                if (marcador.getLong("ofertas_dia", 0) == hoje) return@execute
                marcador.edit().putLong("ofertas_dia", hoje).apply()

                val registros = historicoStore.todos()
                val ofertas = mutableListOf<String>()
                registros.groupBy { it.codigo + "|" + it.mercado }.forEach { (_, lista) ->
                    val doDia = lista.filter { it.data / 86_400_000L == hoje }
                    if (doDia.isNotEmpty()) {
                        val minAnterior = lista.filter { it.data / 86_400_000L < hoje }
                            .minOfOrNull { it.preco } ?: return@forEach
                        val menorHoje = doDia.minOf { it.preco }
                        val pct = (minAnterior - menorHoje) / minAnterior * 100.0
                        if (pct >= 3.0) {
                            ofertas.add(
                                "\uD83D\uDD25 " + lista.first().descricao + "\n" +
                                    "   " + lista.first().mercado + " — " +
                                    moeda(menorHoje) + " (-" +
                                    String.format(Locale("pt", "BR"), "%.0f", pct) + "%)"
                            )
                        }
                    }
                }
                if (ofertas.isNotEmpty()) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        AlertDialog.Builder(this)
                            .setTitle("\uD83D\uDD25 Ofertas de hoje (" + ofertas.size + ")")
                            .setMessage(ofertas.take(10).joinToString("\n\n"))
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun atualizarBadgeLista() {
        btnLista.text = "🛒 Lista (${listaStore.tamanho()})"
    }

    /** EAN válido tem 8 a 14 dígitos (EAN-8, UPC-A, EAN-13/14). */
    /** Código de barras válido para foto e aprendizado de EAN: EAN-8,
     *  UPC-A (12) ou EAN-13. v2.27: antes valia qualquer tamanho de 8 a 14
     *  dígitos — um código de 9, 10, 11 ou 14 dígitos não é EAN de produto
     *  de prateleira e não pode alimentar OFF/OPF/BeepScan nem o cache. */
    private fun eanValido(s: String) = s.length in setOf(8, 12, 13) && s.all { it.isDigit() }

    /** Descrição normalizada: limpa, tira stopwords e ORDENA os tokens
     *  (assim "Sagu Yoki Uva 250g" = "Sagu Yoki 250g Uva", de mercados diferentes). */
    private fun normDesc(d: String): String =
        normalizarUnidades(limparDescricao(d).lowercase())
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && it !in listOf("un", "unid", "familia") }
            .sorted()
            .joinToString(" ")

    /** Cache EAN aprendido por código interno (gravado no aparelho). */
    private fun carregarEanCache(): MutableMap<String, String> {
        val prefs = getSharedPreferences("ean_cache", MODE_PRIVATE)
        val mapa = mutableMapOf<String, String>()
        prefs.all.forEach { (k, v) -> if (v is String) mapa[k] = v as String }
        return mapa
    }

    private fun salvarEanCache() {
        // Teto de 500 entradas: antes o cache crescia sem limite e era
        // reescrito inteiro a cada foto aprendida. Ao passar do teto,
        // descarta as mais antigas (o mapa é reaprendido com o uso).
        if (eanCache.size > 500) {
            val excesso = eanCache.size - 500
            eanCache.keys.take(excesso).toList().forEach { eanCache.remove(it) }
        }
        val ed = getSharedPreferences("ean_cache", MODE_PRIVATE).edit()
        ed.clear()
        eanCache.forEach { (k, v) -> ed.putString(k, v) }
        ed.apply()
    }

    // v2.37: mapa descrição normalizada/código Redemarket -> EAN,
    // gerado do catálogo do App de Ruptura (assets/ean_catalogo.txt).
    @Volatile private var catalogoEan: Map<String, String>? = null

    private fun carregarCatalogoEan(): Map<String, String> {
        catalogoEan?.let { return it }
        val mapa = mutableMapOf<String, String>()
        runCatching {
            assets.open("ean_catalogo.txt").bufferedReader().useLines { linhas ->
                linhas.forEach { linha ->
                    val i = linha.lastIndexOf('|')
                    if (i > 0) mapa[linha.substring(0, i)] = linha.substring(i + 1)
                }
            }
        }
        catalogoEan = mapa
        return mapa
    }

    /** EAN pelo catálogo embutido: código do Redemarket direto, ou
     *  descrição normalizada exata, ou descrição do catálogo contida
     *  na do mercado (ex.: "lasanha sadia cx 600g 4 queijos" contém
     *  "600g 4 lasanha queijos sadia") — só aceita o maior encaixe
     *  único, para não pegar o sabor/tamanho errado. */
    /** v2.39: normaliza unidade/embalagem p/ casar com o catálogo:
     *  "600gr"->"600g", "1lt"->"1l", e some cx/cp/gf/pct (embalagem
     *  que um mercado escreve e o outro não). */
    private fun normCatalogo(norma: String): String =
        norma.split(" ").mapNotNull { t ->
            when {
                t in setOf("cx", "cp", "gf", "pct", "un", "unid") -> null
                t.endsWith("gr") && t.dropLast(2).all { it.isDigit() } -> t.dropLast(1)
                t.endsWith("lt") && t.dropLast(2).all { it.isDigit() } -> t.dropLast(1)
                else -> t
            }
        }.sorted().joinToString(" ")

    private fun eanDoCatalogo(codigoB: String?, vararg normasBrutas: String?): String? {
        val mapa = carregarCatalogoEan()
        if (mapa.isEmpty()) return null
        codigoB?.let { mapa["#$it"]?.let { ean -> return ean } }
        val normas = normasBrutas.map { it?.let(::normCatalogo) }.toTypedArray()
        for (norma in normas) {
            if (norma.isNullOrBlank()) continue
            mapa[norma]?.let { return it }
        }
        var melhor: String? = null
        var melhorTam = 2
        var empate = false
        for (norma in normas) {
            if (norma.isNullOrBlank()) continue
            val tokens = norma.split(" ").toSet()
            for ((desc, ean) in mapa) {
                if (desc.startsWith("#")) continue
                val dt = desc.split(" ")
                if (dt.size < 3 || dt.size <= melhorTam && dt.size < tokens.size) {
                    if (dt.size < 3) continue
                }
                if (dt.size > tokens.size) continue
                if (!tokens.containsAll(dt)) continue
                when {
                    dt.size > melhorTam -> { melhor = ean; melhorTam = dt.size; empate = false }
                    dt.size == melhorTam && ean != melhor -> empate = true
                }
            }
        }
        return if (empate) null else melhor
    }

    /** Busca a foto no Open Food Facts pelo NOME do produto (busca por voz/texto).
     * Só aceita se o nome retornado tiver alta similaridade com o buscado (evita foto errada). */
    private fun buscarImagemPorNome(descricao: String): String? {
        val limpa = limparPraBusca(descricao)
        if (limpa.length < 4) return null
        // tokens só com letras (sem tamanhos tipo "170g"), sem acentos
        val tokens = semAcentos(limpa).lowercase()
            .split(Regex("[^a-z]+")).filter { it.length >= 3 }
        if (tokens.isEmpty()) return null
        // 1ª tentativa com todos os termos; se não achar, 2ª com só os 3 principais
        return buscarOff(tokens) ?: buscarOff(tokens.take(3))
    }

    /** Consulta o Open Food Facts e devolve a foto do MELHOR match (>= metade dos termos).
     *  v2.27: o melhor match tem que conter o PRIMEIRO token (a palavra principal do
     *  produto). Antes bastava metade dos termos: "tomate familia" aceitava qualquer
     *  produto com "tomate" no nome (1 de 2) — e o tomate mostrou foto de farofa Yoki. */
    private fun buscarOff(tokens: List<String>): String? {
        return try {
            val url = "https://world.openfoodfacts.org/cgi/search.pl?search_terms=" +
                java.net.URLEncoder.encode(tokens.joinToString(" "), "UTF-8") +
                "&search_simple=1&action=process&json=1&page_size=3&fields=product_name,image_front_url"
            val resp = org.jsoup.Jsoup.connect(url)
                .userAgent("ComparaPreco/2.0 (consulta de precos pessoal)")
                .timeout(4000)
                .ignoreContentType(true)
                .execute()
            val arr = org.json.JSONObject(resp.body()).optJSONArray("products") ?: return null
            var melhorUrl: String? = null
            var melhorScore = 0.0
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val nome = p.optString("product_name")
                val img = p.optString("image_front_url")
                if (nome.isEmpty() || img.isEmpty()) continue
                val nomeNorm = semAcentos(nome).lowercase()
                if (tokens.isNotEmpty() && tokens[0] !in nomeNorm) continue
                val score = tokens.count { it in nomeNorm }.toDouble() / tokens.size
                if (score > melhorScore) { melhorScore = score; melhorUrl = img }
            }
            if (melhorScore >= 0.5) ImageUrl.otimizar(melhorUrl, ImageUrl.LARGURA_DETALHE) else null
        } catch (e: Exception) { null }
    }

    /** Remove acentos pra comparar nomes (nestle = nestlé). */
    private fun semAcentos(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")

    private fun limparPraBusca(d: String): String {
        // v2.27: mesmo conserto do limparDescricao — "| - Kg Familia:"
        // tem "Kg" entre o separador e o "Familia:", e o regex antigo
        // não removia; "familia" virava token da busca de foto.
        var s = Regex("\\s*[-|][^-|]*Familia:.*$", RegexOption.IGNORE_CASE).replace(d, "")
        s = Regex("\\b(UN|UNID)\\b", RegexOption.IGNORE_CASE).replace(s, "")
        s = Regex("\\s+").replace(s, " ").trim()
        s = Regex("\\s*[-|]\\s*$").replace(s, "")
        return s.trim()
    }

    /** Open Food Facts: foto frontal do produto por EAN (timeout 3s, payload minimo).
     *  Usa ?fields= (186 B vs 24 KB) e pede a versao .200.jpg (8 KB, ~0.9s). */
    private fun buscarImagemOFF(codigoBarras: String): String? {
        return try {
            val resp = org.jsoup.Jsoup
                .connect("https://world.openfoodfacts.org/api/v2/product/$codigoBarras?fields=image_front_url,image_url,status")
                .userAgent("ComparaPreco/2.0 (consulta de precos pessoal)")
                .timeout(5000)
                .ignoreContentType(true)
                .execute()
            val json = org.json.JSONObject(resp.body())
            if (json.optInt("status") == 1) {
                val prod = json.optJSONObject("product")
                val img = prod?.optString("image_front_url")?.takeIf { it.isNotEmpty() }
                    ?: prod?.optString("image_url")
                if (!img.isNullOrEmpty()) ImageUrl.otimizar(img, ImageUrl.LARGURA_DETALHE) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /** Open Products Facts: mesma API da OFF, para produtos NAO alimenticios
     *  (limpeza, higiene, cosmeticos) — 3a fonte de foto. A OFF e so comida:
     *  o Omo 500g (EAN 7891038001205) nao existe nela nem no BeepScan, e a
     *  OPF e a base que cobre essa categoria. Validado 05/12/2026: a busca
     *  por "omo" na OPF devolve produtos com image_front_url (ex.: Omo
     *  Lessive Liquide). Mesmo formato de resposta da OFF, mesmo timeout. */
    private fun buscarImagemOPF(codigoBarras: String): String? {
        return try {
            val resp = org.jsoup.Jsoup
                .connect("https://world.openproductsfacts.org/api/v2/product/$codigoBarras?fields=image_front_url,image_url,status")
                .userAgent("ComparaPreco/2.0 (consulta de precos pessoal)")
                .timeout(5000)
                .ignoreContentType(true)
                .execute()
            val json = org.json.JSONObject(resp.body())
            if (json.optInt("status") == 1) {
                val prod = json.optJSONObject("product")
                val img = prod?.optString("image_front_url")?.takeIf { it.isNotEmpty() }
                    ?: prod?.optString("image_url")
                if (!img.isNullOrEmpty()) ImageUrl.otimizar(img, ImageUrl.LARGURA_DETALHE) else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    /** Troca a imagem .400.jpg (lenta, 26 KB) pela .200.jpg (rapida, 8 KB). */
    private fun versaoRapida(url: String): String =
        ImageUrl.versaoRapida(url)

    /** BeepScan: foto do produto por código de barras (timeout 1.0s). */
    private fun buscarImagemBeep(codigoBarras: String): String? {
        return try {
            val document = org.jsoup.Jsoup.connect("https://www.beepscan.com/barcode/$codigoBarras")
                .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .timeout(4000)
                .get()
            val ogImg = document.selectFirst("meta[property=og:image]")?.attr("abs:content")
            val bruta = if (ogImg?.startsWith("http") == true) ogImg
            else {
                document.select("img[src]")
                    .map { it.attr("abs:src") }
                    .firstOrNull {
                        it.startsWith("http") &&
                                !it.endsWith(".svg", ignoreCase = true) &&
                                !it.contains("logo", ignoreCase = true)
                    }
            }
            ImageUrl.otimizar(bruta, ImageUrl.LARGURA_DETALHE)
        } catch (_: Exception) {
            null
        }
    }

    /** v2.47: foto de reserva — foto verificada da lista remota
     *  (fotos.json) se houver p/ o EAN, senão a ilustrativa de
     *  hortifruti. Nenhuma das duas é aprendida como foto do aparelho. */
    private fun mostrarFotoReserva(token: Int, codigoBarras: String, descricao: String) {
        // v2.62: foto offline (embutida/banco) ganha da remota.
        val local = if (eanValido(codigoBarras)) {
            FotosEmbutidas.caminhoPara(this, codigoBarras)
        } else null
        if (local != null) {
            runOnUiThread { if (token == imagemToken) mostrarImagem(local) }
            return
        }
        val verificada = if (eanValido(codigoBarras)) FotosRemotas.urlPara(codigoBarras) else null
        if (verificada != null) {
            val url = ImageUrl.otimizar(verificada, ImageUrl.LARGURA_DETALHE)
            // Foto nova da lista remota entra para o banco offline.
            FotosEmbutidas.salvarNoBanco(this, codigoBarras, verificada)
            runOnUiThread { if (token == imagemToken) mostrarImagem(url) }
            return
        }
        val generica = FotoHortifruti.urlPara(descricao)
        runOnUiThread {
            if (token == imagemToken) mostrarImagem(generica, ilustrativa = generica != null)
        }
    }

    /** Foto do produto: OFF + OPF + BeepScan em paralelo. A 1ª foto real é exibida na hora. */
    private fun buscarImagemProduto(codigoBarras: String, descricao: String) {
        ImagemFalha.limparSeVersaoMudou(this)
        val token = ++imagemToken
        imagemPreEmAndamento = true

        // Foto aprendida desde a última consulta (ou pela lista): usa
        // direto, sem rede — mostrarResultado já verifica, mas aqui a
        // função fica segura sozinha contra re-execução.
        val norm = normDesc(descricao)
        if (norm.isNotEmpty()) {
            eanCache["I:$norm"]?.let {
                finalizarImagem(token, it, codigoBarras, descricao)
                return
            }
        }
        // v2.62: foto offline (embutida no APK ou guardada no
        // aparelho) — sem rede, sem esperar OFF/OPF/BeepScan e sem
        // ser barrada por falha recente das fontes.
        if (eanValido(codigoBarras)) {
            FotosEmbutidas.caminhoPara(this, codigoBarras)?.let { local ->
                imagemPreEmAndamento = false
                runOnUiThread { if (token == imagemToken) mostrarImagem(local) }
                return
            }
        }
        // Sem EAN válido não há como buscar a foto: OFF, OPF e BeepScan são
        // por código de barras, e o código interno do mercado não é um
        // EAN — o BeepScan devolve a foto de outro produto qualquer para
        // ele (o código 28040, da Chandelle, vira "manteiga" lá). É o que
        // acontecia sempre na pesquisa por escrito: o produto vinha pelo
        // código interno, e a foto era de outro produto. Sem EAN, mostra
        // o placeholder em vez de uma foto errada; não memoriza falha,
        // para um scan posterior com o EAN de verdade ainda poder buscar.
        if (!eanValido(codigoBarras)) {
            // v2.45: hortifruti por kg (PLU) ganha foto ilustrativa
            // genérica em vez do placeholder — último recurso, sem
            // aprender nem memorizar falha (ver FotoHortifruti).
            imagemPreEmAndamento = false
            val generica = FotoHortifruti.urlPara(descricao)
            runOnUiThread {
                if (token == imagemToken) mostrarImagem(generica, ilustrativa = generica != null)
            }
            return
        }
        // Falha recente (OFF + OPF + Beep não acharam foto há menos de 2 h):
        // não re-executa a busca para descobrir o mesmo. Antes cada
        // novo scan do produto pagava os 2,5 s de novo.
        // v2.38: só a falha pelo CÓDIGO bloqueia. A falha pela descrição
        // bloqueava produto que ganhou EAN pelo catálogo embutido
        // (Brahma 473ml: foto existe no OFF, mas uma falha antiga da
        // descrição segurava o placeholder por 24 h).
        if (ImagemFalha.foiFalhaRecente(this, ImagemFalha.chaveCodigo(codigoBarras))) {
            imagemPreEmAndamento = false
            mostrarFotoReserva(token, codigoBarras, descricao)
            return
        }

        val offFuture = CompletableFuture.supplyAsync<String?>({ buscarImagemOFF(codigoBarras) }, offPool)
        val opfFuture = CompletableFuture.supplyAsync<String?>({ buscarImagemOPF(codigoBarras) }, offPool)
        val beepFuture = CompletableFuture.supplyAsync<String?>({ buscarImagemBeep(codigoBarras) }, beepPool)

        // Espera a primeira FOTO real. Aos 4s mostra o placeholder para
        // a tela não ficar no skeleton, mas NÃO desiste: continua
        // esperando as fontes terminarem (teto 12s) e, se a foto chegar
        // atrasada com o usuário ainda neste produto, exibe na hora.
        // Antes o prazo vencia e a foto que chegava depois era jogada
        // fora (Leite Ferm Frimesa sem foto na v2.41, 16/12 — OFF tinha
        // a foto, rede da loja só estava lenta).
        val inicio = SystemClock.elapsedRealtime()
        var placeholderMostrado = false
        while (SystemClock.elapsedRealtime() - inicio < 12000) {
            if (token != imagemToken) return
            if (!placeholderMostrado &&
                SystemClock.elapsedRealtime() - inicio >= 4000) {
                placeholderMostrado = true
                mostrarFotoReserva(token, codigoBarras, descricao)
            }
            val beepResult = if (beepFuture.isDone) beepFuture.join() else null
            if (!beepResult.isNullOrEmpty()) {
                finalizarImagem(token, beepResult, codigoBarras, descricao)
                return
            }
            val offResult = if (offFuture.isDone) offFuture.join() else null
            if (!offResult.isNullOrEmpty()) {
                finalizarImagem(token, offResult, codigoBarras, descricao)
                return
            }
            val opfResult = if (opfFuture.isDone) opfFuture.join() else null
            if (!opfResult.isNullOrEmpty()) {
                finalizarImagem(token, opfResult, codigoBarras, descricao)
                return
            }
            if (beepFuture.isDone && offFuture.isDone && opfFuture.isDone) break
            // Cancelado (novo scan): para sem esperar o prazo e sem
            // mostrar nada — o token já foi invalidado por quem cancelou.
            if (Thread.currentThread().isInterrupted) {
                imagemPreEmAndamento = false
                return
            }
            try { Thread.sleep(50) } catch (_: InterruptedException) {}
        }

        // Nenhuma fonte entregou foto: memoriza a falha por 2 h, para
        // o próximo scan (ou a lista) não pagar a busca de novo. Só se
        // todas terminaram — fonte pendente não é "sem foto".
        imagemPreEmAndamento = false
        if (beepFuture.isDone && offFuture.isDone && opfFuture.isDone) {
            ImagemFalha.registrarFalha(this, ImagemFalha.chaveCodigo(codigoBarras))
            if (norm.isNotEmpty()) {
                ImagemFalha.registrarFalha(this, ImagemFalha.chaveDescricao(norm))
            }
        }
        mostrarFotoReserva(token, codigoBarras, descricao)
    }

    private fun finalizarImagem(token: Int, imageUrl: String, codigoBarras: String, descricao: String) {
        if (token == imagemToken) imagemPreEmAndamento = false
        // Achou foto: apaga qualquer falha memorizada desse produto.
        ImagemFalha.limparFalha(this, ImagemFalha.chaveCodigo(codigoBarras))
        val normLimpo = normDesc(descricao)
        if (normLimpo.isNotEmpty()) {
            ImagemFalha.limparFalha(this, ImagemFalha.chaveDescricao(normLimpo))
        }
        // Aprende: descrição normalizada -> EAN + URL da foto
        if (eanValido(codigoBarras)) {
            val norm = normDesc(descricao)
            if (norm.isNotEmpty()) {
                eanCache["N:$norm"] = codigoBarras
                eanCache["I:$norm"] = imageUrl
                salvarEanCache()
            }
        }
        // v2.62: foto achada na internet fica guardada no aparelho
        // (banco offline) para as próximas consultas.
        if (eanValido(codigoBarras)) {
            FotosEmbutidas.salvarNoBanco(this, codigoBarras, imageUrl)
        }
        runOnUiThread { if (token == imagemToken) mostrarImagem(imageUrl) }
    }

    /** Foto com degradê estilo Netflix + fundo desfocado atrás.
     *  v2.45: [ilustrativa] é a foto genérica de hortifruti — leva
     *  legenda e NÃO vira foto do produto (não entra em ultimaImagem,
     *  lista nem cache aprendido; foto real futura ganha dela). */
    private fun mostrarImagem(model: String?, ilustrativa: Boolean = false) {
        if (::txtFotoIlustrativa.isInitialized) {
            txtFotoIlustrativa.visibility =
                if (ilustrativa && !model.isNullOrEmpty()) View.VISIBLE else View.GONE
        }
        if (ilustrativa) {
            if (isFinishing || isDestroyed) return
            if (model.isNullOrEmpty()) return
            val token = imagemToken
            imgProdutoGlow.load(model) {
                size(96, 96)
                scale(Scale.FILL)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
            }
            imgProduto.load(model) {
                size(600, 600)
                scale(Scale.FIT)
                transformations(NetflixEdgeTransformation())
                error(R.drawable.ic_placeholder_box)
                crossfade(220)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
                listener(
                    onSuccess = { _, _ -> runOnUiThread { if (token == imagemToken) pararSkeleton(imgSkeleton) } },
                    onError = { _, _ -> runOnUiThread {
                        if (token == imagemToken) {
                            pararSkeleton(imgSkeleton)
                            txtFotoIlustrativa.visibility = View.GONE
                        }
                    } },
                    onCancel = { runOnUiThread { if (token == imagemToken) pararSkeleton(imgSkeleton) } }
                )
            }
            imgBackdrop.load(model) {
                size(24, 48)
                scale(Scale.FILL)
                memoryCachePolicy(CachePolicy.ENABLED)
                diskCachePolicy(CachePolicy.ENABLED)
            }
            return
        }
        ultimaImagem = model
        // se o item ainda não foi salvo, guarda a foto nele para a lista
        ultimoItem?.let {
            if (it.imagem.isEmpty() && !model.isNullOrEmpty()) {
                ultimoItem = it.copy(imagem = model)
            }
        }
        // Foto chegou depois que o usuário já salvou: a busca de imagem
        // agora é assíncrona, então o item pode ter ido para a lista sem
        // foto. Preenche a foto no item salvo, sem sobrescrever foto boa.
        if (ultimoItem == null && !model.isNullOrEmpty() && ultimaConsulta.isNotEmpty()) {
            runCatching { listaStore.atualizarImagem(ultimaConsulta, model) }
        }
        if (isFinishing || isDestroyed) return
        if (model.isNullOrEmpty()) {
            pararSkeleton(imgSkeleton)
            imgBackdrop.load(null)
            imgProduto.load(null)
            imgProdutoGlow.load(null)
            imgBackdrop.setImageDrawable(null)
            imgProdutoGlow.setImageDrawable(null)
            imgProduto.setImageResource(R.drawable.ic_placeholder_box)
            return
        }
        val token = imagemToken
        iniciarSkeleton(imgSkeleton)

        // Versão baixa resolução da mesma foto: preenche o painel lateral como névoa,
        // enquanto a imagem principal usa fitCenter para mostrar a embalagem inteira.
        imgProdutoGlow.load(model) {
            size(96, 96)
            scale(Scale.FILL)
            memoryCachePolicy(CachePolicy.ENABLED)
            diskCachePolicy(CachePolicy.ENABLED)
        }
        imgProduto.load(model) {
            // Decodifica no máximo em 600px: a transformação Netflix rodava
            // sobre o bitmap original e triplicava o trabalho por foto.
            size(600, 600)
            scale(Scale.FIT)
            transformations(NetflixEdgeTransformation())
            error(R.drawable.ic_placeholder_box)
            crossfade(220)
            memoryCachePolicy(CachePolicy.ENABLED)
            diskCachePolicy(CachePolicy.ENABLED)
            listener(
                onSuccess = { _, _ -> runOnUiThread { if (token == imagemToken) pararSkeleton(imgSkeleton) } },
                onError = { _, _ ->
                    // URL aprendida que não carrega (404) não pode ficar
                    // no cache envenenando o produto para sempre.
                    val ruins = eanCache.filterValues { it == model }.keys
                    if (ruins.isNotEmpty()) { ruins.forEach { eanCache.remove(it) }; salvarEanCache() }
                    runOnUiThread { if (token == imagemToken) pararSkeleton(imgSkeleton) }
                },
                onCancel = { runOnUiThread { if (token == imagemToken) pararSkeleton(imgSkeleton) } }
            )
        }
        imgBackdrop.load(model) {
            size(24, 48)
            scale(Scale.FILL)
            memoryCachePolicy(CachePolicy.ENABLED)
            diskCachePolicy(CachePolicy.ENABLED)
        }
    }

    private fun erroCurto(r: Result<PriceLookupResult>?): String = when {
        r == null -> "Mercado não conectado"
        r.getOrNull() != null -> "R$ ${r.getOrNull()!!.price.display}"
        r.exceptionOrNull() is ProductNotFoundException -> "Não encontrado"
        r.exceptionOrNull() is AmbiguousProductException -> "Mais de um produto"
        // Senha recusada não é "sessão expirada": o usuário precisa saber
        // que é o login que está errado (conferir em Ajustes).
        r.exceptionOrNull() is CartazBadCredentialsException -> "Login recusado"
        r.exceptionOrNull() is CartazLoginException -> "Sessão expirou"
        else -> {
            val msg = r.exceptionOrNull()?.message ?: "sem detalhes"
            "Erro: " + msg.take(70)
        }
    }

    private fun fmt(v: BigDecimal): String {
        val parts = v.toPlainString().split(".")
        val inteiros = parts[0].reversed().chunked(3).joinToString(".").reversed()
        val dec = (parts.getOrNull(1) ?: "0").padEnd(2, '0').take(2)
        return "$inteiros,$dec"
    }

    /** Torna um painel arrastável: segura e arrasta pra mover; toque simples continua clicando. */
    private fun tornarArrastavel(toque: View, movido: View) {
        val parent = movido.parent as ViewGroup
        var downX = 0f; var downY = 0f
        var startX = 0f; var startY = 0f
        var arrastando = false
        val limiar = dp(14)
        toque.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = movido.x; startY = movido.y
                    arrastando = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!arrastando && (abs(dx) > limiar || abs(dy) > limiar)) arrastando = true
                    if (arrastando) {
                        val nx = (startX + dx).coerceIn(0f, (parent.width - movido.width).toFloat())
                        val ny = (startY + dy).coerceIn(0f, (parent.height - movido.height).toFloat())
                        movido.x = nx
                        movido.y = ny
                    }
                    arrastando
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val foiArraste = arrastando
                    arrastando = false
                    // se foi arraste, consome o evento; se não, deixa o clique passar
                    foiArraste
                }
                else -> false
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Abre o reconhecimento de voz do celular pra buscar produto falando. */
    private fun iniciarVoz() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale o nome do produto")
        }
        try {
            startActivityForResult(intent, REQ_VOZ)
        } catch (e: Exception) {
            Toast.makeText(this, "Comando de voz não disponível neste aparelho.",
                Toast.LENGTH_LONG).show()
        }
    }

    private fun abrirScanner() {
        esconderSugestoes()
        startActivityForResult(Intent(this, ScannerActivity::class.java), REQ_SCAN)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCAN && resultCode == RESULT_OK) {
            val codigo = data?.getStringExtra("codigo").orEmpty()
            edtCodigo.setText(codigo)
            if (codigo.isNotEmpty()) consultar(codigo)
        }
        if (requestCode == REQ_VOZ && resultCode == RESULT_OK) {
            val falado = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull().orEmpty().trim()
            if (falado.isEmpty()) return
            edtCodigo.setText(falado)
            if (falado.all { it.isDigit() }) consultar(falado) else pesquisarPorNome(falado)
        }
        // v2.29: a tela de Ajustes pediu para tentar conectar de novo.
        if (requestCode == REQ_AJUSTES && resultCode == RESULT_OK) {
            if (data?.getBooleanExtra("reconectar", false) == true) conectarTudo()
        }
    }

    /** Verifica se há versão nova no GitHub e, se houver, mostra a tela de
     *  atualização (obrigatória quando force=true). Roda em background e
     *  nunca trava a abertura: sem rede ou sem resposta, segue normal. */
    private fun verificarAtualizacao() {
        // v2.55: recheca também ao voltar ao app (onResume), no máximo a
        // cada 30 min. Antes só no onCreate: quem nunca fecha o app
        // (processo vivo por dias) nunca via a atualização — causa dos
        // aparelhos presos em versão antiga mesmo com force=true.
        val agora = System.currentTimeMillis()
        if (agora < atualizacaoIgnoradaAte) return
        if (agora - ultimaVerificacaoAtualizacao < 30 * 60 * 1000L) return
        ultimaVerificacaoAtualizacao = agora
        pool.execute {
            val info = UpdateChecker.check() ?: return@execute
            if (info.versionCode <= BuildConfig.VERSION_CODE) return@execute
            runOnUiThread { mostrarBannerAtualizacao(info) }
        }
    }

    /** v2.55: banner moderno (gradiente) no topo, com os benefícios da
     *  versão nova vindos do version.json (avisoTitulo/avisoTexto).
     *  Dispensável, mas volta depois de 4 h ou na próxima abertura. */
    private fun mostrarBannerAtualizacao(info: UpdateInfo) {
        if (isFinishing || updateDialog?.isShowing == true) return
        val banner = findViewById<View>(R.id.bannerAtualizacao) ?: return
        findViewById<TextView>(R.id.txtBannerTitulo).text =
            info.avisoTitulo.ifBlank { "Nova versão ${info.versionName} disponível!" }
        findViewById<TextView>(R.id.txtBannerTexto).text =
            info.avisoTexto.ifBlank { info.notes.ifBlank { "Atualize para ter fotos, busca melhor e preços dos clubes." } }
        val btnBanner = findViewById<Button>(R.id.btnBannerAtualizar)
        btnBanner.setOnClickListener {
            banner.visibility = View.GONE
            // v2.65: já baixado em segundo plano = instalador direto,
            // sem tela de download no meio.
            if (atualizacaoProntaCodigo == info.versionCode &&
                UpdateChecker.apkValido(this, arquivoApk(info), info)) {
                instalarApkDireto(info)
            } else {
                mostrarAtualizacao(info)
            }
        }
        baixarAtualizacaoEmSegundoPlano(info)
        findViewById<Button>(R.id.btnBannerFechar).setOnClickListener {
            banner.visibility = View.GONE
            atualizacaoIgnoradaAte = System.currentTimeMillis() + 4 * 60 * 60 * 1000L
        }
        banner.visibility = View.VISIBLE
    }

    /** v2.65 (pedido do Felipe): ao mostrar o banner, já baixa o APK
     *  em segundo plano. O banner avisa o progresso e, quando termina,
     *  o botão vira "Instalar agora" — clicar abre direto o
     *  instalador do sistema, sem esperar download. Se o download em
     *  segundo plano falhar, o banner volta ao normal e o clique cai
     *  na tela de atualização com retry, como antes. */
    private fun baixarAtualizacaoEmSegundoPlano(info: UpdateInfo) {
        if (atualizacaoProntaCodigo == info.versionCode) {
            atualizarBannerPronto(info)
            return
        }
        if (baixandoAtualizacaoCodigo == info.versionCode) return
        if (UpdateChecker.apkValido(this, arquivoApk(info), info)) {
            atualizacaoProntaCodigo = info.versionCode
            atualizarBannerPronto(info)
            return
        }
        baixandoAtualizacaoCodigo = info.versionCode
        val btnBanner = findViewById<Button>(R.id.btnBannerAtualizar)
        btnBanner.text = "Baixando..."
        pool.execute {
            val erro = UpdateChecker.baixarApk(info, arquivoApk(info)) { baixado, total ->
                if (total > 0) {
                    val pct = (baixado * 100 / total).toInt()
                    runOnUiThread {
                        if (!isFinishing && baixandoAtualizacaoCodigo == info.versionCode) {
                            btnBanner.text = "Baixando... $pct%"
                        }
                    }
                }
            }
            val pronto = erro == null &&
                UpdateChecker.apkValido(this, arquivoApk(info), info)
            baixandoAtualizacaoCodigo = 0
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (pronto) {
                    atualizacaoProntaCodigo = info.versionCode
                    atualizarBannerPronto(info)
                } else {
                    btnBanner.text = "Atualizar agora"
                }
            }
        }
    }

    /** Banner com a atualização já baixada: botão vira "Instalar agora". */
    private fun atualizarBannerPronto(info: UpdateInfo) {
        val banner = findViewById<View>(R.id.bannerAtualizacao) ?: return
        if (banner.visibility != View.VISIBLE) return
        findViewById<TextView>(R.id.txtBannerTexto).text =
            "Atualização ${info.versionName} já baixada — toque para instalar."
        findViewById<Button>(R.id.btnBannerAtualizar).text = "Instalar agora"
    }

    /** Abre o instalador direto com o APK já baixado (sem diálogo de
     *  download). Sem permissão de instalar desta fonte, cai na tela
     *  de atualização, que guia o usuário pelas configurações. */
    private fun instalarApkDireto(info: UpdateInfo) {
        val podeInstalar = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            packageManager.canRequestPackageInstalls()
        if (!podeInstalar) {
            mostrarAtualizacao(info)
            return
        }
        startActivity(UpdateChecker.intentInstalar(this, arquivoApk(info)))
    }

    /** Tela de atualização: quando force=true não há botão de dispensar —
     *  o usuário só sai dela instalando. Se o download falhar, o app tenta
     *  de novo sozinho até 8 vezes (a cada 30 s) antes de mostrar o erro —
     *  a corrida clássica é a release recém-publicada, cujo APK ainda está
     *  sendo enviado ao GitHub. "Continuar sem atualizar" aparece já
     *  durante as tentativas, para o app nunca ficar travado por um link
     *  quebrado ou sem internet. */
    private fun mostrarAtualizacao(info: UpdateInfo) {
        if (isFinishing || updateDialog?.isShowing == true) return
        tentativasDownloadAtualizacao = 0
        val densidade = resources.displayMetrics.density
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * densidade).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val novidades = if (info.notes.isNotBlank()) info.notes
        else "Uma nova versão do ComparaPreço está disponível."
        val txtStatus = TextView(this).apply {
            text = "Versão instalada: ${BuildConfig.VERSION_NAME} → Nova versão: ${info.versionName}\n\n$novidades"
            textSize = 16f
        }
        val progresso = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.topMargin = (16 * densidade).toInt()
            layoutParams = params
        }
        val btnAcao = Button(this).apply {
            text = if (UpdateChecker.apkValido(this@MainActivity, arquivoApk(info), info)) {
                "Instalar agora"
            } else "Baixar e instalar"
        }
        val btnDepois = Button(this).apply {
            text = "Depois"
            visibility = if (info.force) View.GONE else View.VISIBLE
        }
        val btnContinuar = Button(this).apply {
            text = "Continuar sem atualizar"
            visibility = View.GONE
        }
        layout.addView(txtStatus)
        layout.addView(progresso)
        layout.addView(btnAcao)
        layout.addView(btnDepois)
        layout.addView(btnContinuar)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nova versão ${info.versionName} disponível")
            .setView(layout)
            .setCancelable(false)
            .create()
        updateDialog = dialog
        btnAcao.setOnClickListener {
            val arquivo = arquivoApk(info)
            if (UpdateChecker.apkValido(this, arquivo, info)) {
                instalarApk(info, txtStatus, progresso, btnAcao, btnContinuar)
            } else {
                iniciarDownloadAtualizacao(info, txtStatus, progresso, btnAcao, btnContinuar)
            }
        }
        btnDepois.setOnClickListener {
            atualizacaoIgnoradaAte = System.currentTimeMillis() + 4 * 60 * 60 * 1000L
            dialog.dismiss()
        }
        btnContinuar.setOnClickListener {
            atualizacaoIgnoradaAte = System.currentTimeMillis() + 4 * 60 * 60 * 1000L
            dialog.dismiss()
        }
        dialog.show()
    }

    /** Arquivo onde o APK da atualização é baixado. */
    private fun arquivoApk(info: UpdateInfo): File =
        UpdateChecker.arquivoApk(this, info)

    /** Baixa o APK com o OkHttp do próprio app e acompanha o progresso
     *  na tela. Na conclusão, abre o instalador.
     *
     *  ANTES o download usava o DownloadManager do sistema, que falhava
     *  em 0% no Wi-Fi da loja ("falha de download" na barra de
     *  notificação) sem dar motivo — o redirect do GitHub + proxy/VPN
     *  da loja — e o retry dependia de um broadcast que nem sempre
     *  chegava. Baixando dentro do app, o download usa o mesmo caminho
     *  de rede que já funciona para consultar preços, segue redirects,
     *  mostra o erro real (ex.: 404 quando o APK ainda está sendo
     *  enviado) e aborta se ficar 20 s sem receber byte nenhum, caindo
     *  no retry automático (até 8x, a cada 30 s). */
    private fun iniciarDownloadAtualizacao(
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        tentativasDownloadAtualizacao++
        // Apaga resto de download anterior: sem isso, um arquivo parcial
        // faria o botão "Baixar e instalar" tentar instalar um APK quebrado.
        arquivoApk(info).delete()
        txtStatus.text = "Baixando atualização..."
        progresso.visibility = View.VISIBLE
        progresso.progress = 0
        btnAcao.isEnabled = false
        // Nunca prender o usuário na tela de atualização: se o download
        // travar, ele pode continuar usando o app e instalar depois.
        btnContinuar.visibility = View.VISIBLE
        pool.execute {
            val erro = baixarApkOkHttp(info, arquivoApk(info)) { baixado, total ->
                runOnUiThread {
                    if (updateDialog?.isShowing == true && total > 0) {
                        val pct = (baixado * 100 / total).toInt()
                        progresso.progress = pct
                        txtStatus.text = "Baixando atualização... $pct%"
                    }
                }
            }
            runOnUiThread {
                if (updateDialog?.isShowing != true || isFinishing) return@runOnUiThread
                val arquivo = arquivoApk(info)
                if (erro == null && arquivo.exists() && arquivo.length() > 0) {
                    instalarApk(info, txtStatus, progresso, btnAcao, btnContinuar)
                } else {
                    val motivo = erro?.message?.take(80)
                    tentarNovamenteOuFalharDownload(info, txtStatus, progresso, btnAcao, btnContinuar, motivo)
                }
            }
        }
    }

    /** Download do APK com OkHttp. Devolve null quando o arquivo foi
     *  baixado inteiro, ou a causa da falha (ex.: "HTTP 404"). O
     *  readTimeout de 20 s faz o papel do detector de trava de antes:
     *  sem nenhum byte por 20 s, a leitura estoura e cai no retry. */
    private fun baixarApkOkHttp(
        info: UpdateInfo,
        destino: File,
        onProgress: (baixado: Long, total: Long) -> Unit
    ): Throwable? = UpdateChecker.baixarApk(info, destino, onProgress)

    /** Abre o instalador do sistema com o APK baixado. Na primeira vez o
     *  Android pede para permitir "instalar apps desconhecidos" — nesse
     *  caso abre as configurações e o usuário volta para tocar em
     *  "Instalar" de novo. A instalação é por cima da atual, sem apagar
     *  histórico nem listas. */
    private fun instalarApk(
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        val arquivo = arquivoApk(info)
        if (!arquivo.exists() || arquivo.length() == 0L) {
            tentarNovamenteOuFalharDownload(info, txtStatus, progresso, btnAcao, btnContinuar)
            return
        }
        // canRequestPackageInstalls só existe a partir do Android 8 (API 26);
        // antes disso a permissão de fontes desconhecidas é global.
        val podeInstalar = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            packageManager.canRequestPackageInstalls()
        if (!podeInstalar) {
            txtStatus.text = "Para instalar, ative \"Permitir desta fonte\" nas configurações que vão abrir e depois toque em \"Instalar\" novamente."
            btnAcao.text = "Instalar"
            btnAcao.isEnabled = true
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        val uri = FileProvider.getUriForFile(
            this, "${applicationContext.packageName}.fileprovider", arquivo
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        txtStatus.text = "Download concluído. Confirme a instalação na tela do sistema."
        btnAcao.text = "Instalar"
        btnAcao.isEnabled = true
        btnAcao.setOnClickListener { startActivity(intent) }
        startActivity(intent)
    }

    /** Download falhou: tenta de novo sozinho até MAX_TENTATIVAS_DOWNLOAD
     *  vezes (a cada 30 s) antes de mostrar o erro. A corrida clássica é a
     *  release recém-publicada: o version.json já aponta para o APK, mas o
     *  build ainda está enviando o arquivo para o GitHub (1 a 3 min). Com 8
     *  tentativas, a janela coberta é de ~4 min desde a primeira falha. O
     *  botão "Continuar sem atualizar" fica visível durante a espera, para
     *  o usuário nunca ficar preso sem internet ou com link quebrado. Se o
     *  diálogo for fechado, a tentativa agendada é cancelada. */
    private fun tentarNovamenteOuFalharDownload(
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button,
        motivo: String? = null
    ) {
        if (tentativasDownloadAtualizacao < MAX_TENTATIVAS_DOWNLOAD && updateDialog?.isShowing == true) {
            val proxima = tentativasDownloadAtualizacao + 1
            val detalhe = if (!motivo.isNullOrBlank()) " ($motivo)" else ""
            txtStatus.text = "O download falhou$detalhe. Tentando baixar novamente em 30 segundos (tentativa $proxima de $MAX_TENTATIVAS_DOWNLOAD)..."
            progresso.visibility = View.GONE
            btnAcao.text = "Tentando baixar novamente..."
            btnAcao.isEnabled = false
            btnContinuar.visibility = View.VISIBLE
            Handler(Looper.getMainLooper()).postDelayed({
                if (updateDialog?.isShowing == true && !isFinishing) {
                    iniciarDownloadAtualizacao(info, txtStatus, progresso, btnAcao, btnContinuar)
                }
            }, INTERVALO_TENTATIVA_DOWNLOAD_MS)
        } else {
            falhouDownloadAtualizacao(info, txtStatus, progresso, btnAcao, btnContinuar)
        }
    }

    /** Download falhou (após as tentativas automáticas): mostra o erro,
     *  permite tentar de novo manualmente e — para o app nunca ficar
     *  travado por um link quebrado — deixa continuar sem atualizar desta
     *  vez. A tentativa manual recomeça a contagem automática do zero. */
    private fun falhouDownloadAtualizacao(
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        txtStatus.text = "Não consegui baixar a atualização. Verifique a internet e tente de novo."
        progresso.visibility = View.GONE
        btnAcao.text = "Tentar de novo"
        btnAcao.isEnabled = true
        btnAcao.setOnClickListener {
            tentativasDownloadAtualizacao = 0
            iniciarDownloadAtualizacao(info, txtStatus, progresso, btnAcao, btnContinuar)
        }
        btnContinuar.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        verificarAtualizacao()
        if (::listaStore.isInitialized) atualizarBadgeLista()
        // v2.29: a tela de Ajustes pode ter apagado as fotos aprendidas
        // e/ou o histórico — recarrega do disco para a limpeza valer de
        // verdade. Sem isso, a memória desta activity ainda teria os dados
        // antigos e o próximo salvar os devolveria ao disco.
        if (::eanCache.isInitialized) eanCache = carregarEanCache()
        if (::historicoStore.isInitialized) historicoStore.recarregar()
    }

    override fun onDestroy() {
        splashHandler.removeCallbacks(splashTimeout)
        updateDialog?.dismiss()
        updateDialog = null
        cancelarBuscaImagem()
        skeletonAnimations.values.toList().forEach { it.cancel() }
        skeletonAnimations.clear()
        soundPool?.release()
        soundPool = null
        pool.shutdownNow()
        super.onDestroy()
    }

    // v2.40: volta da tela de ofertas dos clubes com um EAN para consultar
    // (a MainActivity já aberta é reaproveitada via CLEAR_TOP|SINGLE_TOP).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_CODIGO_CONSULTA)?.takeIf { it.isNotBlank() }?.let {
            edtCodigo.setText(it)
            consultar(it)
        }
    }

    companion object {
        // v2.40: código de barras vindo da tela de ofertas dos clubes.
        const val EXTRA_CODIGO_CONSULTA = "codigoConsulta"
        private const val REQ_SCAN = 42
        private const val REQ_VOZ = 43
        private const val REQ_AJUSTES = 44
        // Sugestões ao digitar (v2.31): espera após a última tecla,
        // tamanho mínimo do termo, teto de linhas e timeout por mercado
        // (o mesmo da busca extra do Plus: sugestão nunca segura a tela).
        private const val SUGESTOES_DEBOUNCE_MS = 400L
        private const val SUGESTOES_MIN_CHARS = 3
        private const val SUGESTOES_MAX = 12
        private const val SUGESTOES_TIMEOUT_MS = 5_000
        // Download da atualização: tentativas automáticas e intervalo entre elas.
        private const val MAX_TENTATIVAS_DOWNLOAD = 8
        private const val INTERVALO_TENTATIVA_DOWNLOAD_MS = 30_000L
        // Sem nenhum byte novo por 20 s, a leitura do download estoura
        // (readTimeout) e cai no retry automático.
        private const val DOWNLOAD_READ_TIMEOUT_MS = 20_000L
        // Intervalo mínimo entre tentativas de reconectar um mercado cujo
        // login falhou na abertura do app (ver reconectarMercado).
        private const val RECONEXAO_INTERVALO_MS = 60_000L
        // Timeout da busca extra do Plus no Cartaz quando o Gertec
        // acerta (igual ao do fallback por nome): o Plus nunca pode
        // deixar a consulta lenta.
        private const val PLUS_TIMEOUT_MS = 5_000
    }
}
