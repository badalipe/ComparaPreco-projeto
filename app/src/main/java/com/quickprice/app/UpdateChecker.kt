package com.quickprice.app

import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Versão mais recente publicada no GitHub (arquivo version.json na main).
 *  O app compara versionCode com o instalado e, se houver versão maior,
 *  oferece ou força a atualização. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val force: Boolean,
    val notes: String,
    val avisoTitulo: String = "",
    val avisoTexto: String = ""
)

object UpdateChecker {
    private const val VERSION_URL =
        "https://raw.githubusercontent.com/badalipe/ComparaPreco-projeto/main/version.json"

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    /** Devolve a atualização disponível, ou null se já está na última versão,
     *  se o arquivo não foi encontrado ou se não há rede. Nunca joga exceção:
     *  sem resposta, o app segue normal. */
    fun check(): UpdateInfo? {
        return try {
            val req = Request.Builder().url(VERSION_URL)
                .header("User-Agent", "ComparaPreco/2.0 (verificacao de versao)").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                UpdateInfo(
                    versionCode = json.optInt("versionCode", 0),
                    versionName = json.optString("versionName", ""),
                    apkUrl = json.optString("apkUrl", ""),
                    force = json.optBoolean("force", false),
                    notes = json.optString("notes", ""),
                    avisoTitulo = json.optString("avisoTitulo", ""),
                    avisoTexto = json.optString("avisoTexto", "")
                ).takeIf { it.versionCode > 0 && it.apkUrl.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Arquivo onde o APK da atualização é baixado (mesmo lugar para a
     *  tela de atualização e para o download em segundo plano). */
    fun arquivoApk(context: Context, info: UpdateInfo): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.cacheDir
        return File(dir, "ComparaPreco-${info.versionName}.apk")
    }

    /** APK baixado é mesmo a versão anunciada? Confere o versionCode
     *  dentro do arquivo — download parcial/corrompido ou APK de outra
     *  versão não pode ir para o instalador (v2.65). */
    fun apkValido(context: Context, arquivo: File, info: UpdateInfo): Boolean {
        if (!arquivo.isFile || arquivo.length() == 0L) return false
        val pkg = context.packageManager.getPackageArchiveInfo(arquivo.absolutePath, 0)
            ?: return false
        val codigo = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            pkg.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION") pkg.versionCode
        }
        return codigo == info.versionCode
    }

    /** Intent que abre o instalador do sistema com o APK baixado. */
    fun intentInstalar(context: Context, arquivo: File): Intent {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", arquivo
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Baixa o APK com OkHttp. Devolve null quando baixou inteiro, ou a
     *  causa da falha (ex.: "HTTP 404" enquanto o APK ainda sobe para o
     *  GitHub). O readTimeout de 20 s detecta trava: sem byte por 20 s,
     *  a leitura estoura e quem chamou decide o retry. */
    fun baixarApk(
        info: UpdateInfo,
        destino: File,
        onProgress: (baixado: Long, total: Long) -> Unit
    ): Throwable? {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        return try {
            val req = Request.Builder().url(info.apkUrl)
                .header("User-Agent", "ComparaPreco/${BuildConfig.VERSION_NAME} (atualizacao)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return IOException("HTTP ${resp.code}")
                val body = resp.body ?: return IOException("Resposta vazia")
                val total = body.contentLength()
                var baixado = 0L
                body.byteStream().use { input ->
                    FileOutputStream(destino).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val lidos = input.read(buf)
                            if (lidos < 0) break
                            output.write(buf, 0, lidos)
                            baixado += lidos
                            onProgress(baixado, total)
                        }
                        output.flush()
                    }
                }
                if (total > 0 && baixado != total) {
                    return IOException("Download incompleto ($baixado de $total bytes)")
                }
                null
            }
        } catch (e: Exception) {
            runCatching { destino.delete() }
            e
        }
    }
}
