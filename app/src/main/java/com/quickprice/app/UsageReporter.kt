package com.quickprice.app

import android.content.Context
import android.os.Build
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Registro anônimo de uso para o painel do ComparaPreco.
 *
 * Na abertura do MainActivity (que só acontece depois do desbloqueio),
 * grava/atualiza o documento `installs/{installId}` no Firestore com:
 * firstSeen, lastSeen, version, versionCode e model. Nada de nome,
 * e-mail, telefone, localização ou qualquer dado pessoal.
 *
 * Limite de escrita: só envia se a última escrita foi há mais de 6 horas
 * ou se a versão do app mudou. Sem internet, o SDK enfileira a escrita
 * e sincroniza sozinho quando voltar. Nunca pode travar ou quebrar o
 * app: tudo dentro de runCatching e fora da thread principal.
 */
object UsageReporter {

    private const val PREFS = "usage"
    private const val KEY_INSTALL_ID = "install_id"
    private const val KEY_FIRST_SEEN_MS = "first_seen_ms"
    private const val KEY_LAST_UPLOAD_MS = "last_upload_ms"
    private const val KEY_LAST_VERSION = "last_version"

    private const val UPLOAD_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 horas

    private val executor = Executors.newSingleThreadExecutor()

    fun report(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            runCatching { reportInternal(appContext) }
        }
    }

    private fun reportInternal(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()

        var installId = prefs.getString(KEY_INSTALL_ID, null)
        var firstSeenMs = prefs.getLong(KEY_FIRST_SEEN_MS, 0L)
        if (installId.isNullOrEmpty() || firstSeenMs == 0L) {
            installId = UUID.randomUUID().toString()
            firstSeenMs = now
            prefs.edit()
                .putString(KEY_INSTALL_ID, installId)
                .putLong(KEY_FIRST_SEEN_MS, firstSeenMs)
                .apply()
        }

        val lastUploadMs = prefs.getLong(KEY_LAST_UPLOAD_MS, 0L)
        val lastVersion = prefs.getString(KEY_LAST_VERSION, null)
        val version = BuildConfig.VERSION_NAME
        if (now - lastUploadMs < UPLOAD_INTERVAL_MS && lastVersion == version) {
            return // Já enviou há pouco e a versão não mudou.
        }

        val data = hashMapOf<String, Any>(
            "firstSeen" to Timestamp(firstSeenMs / 1000, ((firstSeenMs % 1000) * 1_000_000).toInt()),
            "lastSeen" to FieldValue.serverTimestamp(),
            "version" to version,
            "versionCode" to BuildConfig.VERSION_CODE,
            "model" to (Build.MODEL ?: "desconhecido")
        )
        FirebaseFirestore.getInstance()
            .collection("installs")
            .document(installId!!)
            .set(data, SetOptions.merge())
            .addOnSuccessListener {
                runCatching {
                    prefs.edit()
                        .putLong(KEY_LAST_UPLOAD_MS, System.currentTimeMillis())
                        .putString(KEY_LAST_VERSION, version)
                        .apply()
                }
            }
            // Falha (ex.: sem rede no momento): não marca como enviado,
            // então tenta de novo na próxima abertura do app.
            .addOnFailureListener { /* ignora: tenta na próxima abertura */ }
    }
}
