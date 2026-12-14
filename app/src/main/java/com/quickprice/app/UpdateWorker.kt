package com.quickprice.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * v2.34: verificação de atualização em segundo plano. A cada ~6 h (com
 * rede), confere o version.json; se houver versão nova, BAIXA o APK
 * sozinho e avisa por notificação — tocar na notificação abre o
 * instalador do sistema (o Android exige esse toque de confirmação,
 * não dá para instalar 100% sozinho fora da Play Store).
 * A tela de atualização ao abrir o app continua existindo como reserva.
 */
class UpdateWorker(context: Context, params: WorkerParameters) :
    Worker(context, params) {

    override fun doWork(): Result {
        val info = UpdateChecker.check() ?: return Result.success()
        if (info.versionCode <= BuildConfig.VERSION_CODE) return Result.success()

        val arquivo = UpdateChecker.arquivoApk(applicationContext, info)
        val jaBaixado = arquivo.exists() && arquivo.length() > 0 &&
            versaoDoApk(arquivo.absolutePath) == info.versionCode
        if (!jaBaixado) {
            val erro = UpdateChecker.baixarApk(info, arquivo) { _, _ -> }
            if (erro != null || versaoDoApk(arquivo.absolutePath) != info.versionCode) {
                // APK ainda subindo para o GitHub ou rede ruim: tenta na
                // próxima janela, sem incomodar com notificação.
                return Result.retry()
            }
        }
        notificar(info, arquivo)
        return Result.success()
    }

    /** versionCode dentro do APK baixado, ou -1 se o arquivo não é um
     *  APK válido (download parcial/corrompido). */
    private fun versaoDoApk(caminho: String): Int {
        val pkg = applicationContext.packageManager
            .getPackageArchiveInfo(caminho, 0) ?: return -1
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkg.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION") pkg.versionCode
        }
    }

    private fun notificar(info: UpdateInfo, arquivo: java.io.File) {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(
                CANAL, "Atualizações do app", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Avisa quando uma versão nova já foi baixada" }
            ctx.getSystemService(NotificationManager::class.java)
                ?.createNotificationChannel(canal)
        }
        // Se a permissão de instalar desta fonte estiver desligada, tocar
        // abre o app (a tela de atualização guia o usuário); senão, abre
        // direto o instalador com o APK já baixado.
        val podeInstalar = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            ctx.packageManager.canRequestPackageInstalls()
        val intent = if (podeInstalar) {
            UpdateChecker.intentInstalar(ctx, arquivo)
        } else {
            ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                ?: Intent(ctx, MainActivity::class.java)
        }
        val pendente = PendingIntent.getActivity(
            ctx, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val texto = if (info.notes.isNotBlank()) info.notes
        else "Toque para instalar a nova versão."
        val notificacao = NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ComparaPreço ${info.versionName} baixado")
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setContentIntent(pendente)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICACAO_ID, notificacao)
        } catch (_: SecurityException) {
            // Sem permissão de notificação (Android 13+): a tela ao abrir
            // o app continua avisando.
        }
    }

    companion object {
        private const val CANAL = "atualizacoes"
        private const val NOTIFICACAO_ID = 2001
        private const val TRABALHO = "verificar-atualizacao"

        /** Agenda a verificação periódica (uma só, mesmo abrindo o app
         *  várias vezes). Roda com rede, a cada ~6 h. */
        fun agendar(context: Context) {
            val pedido = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                TRABALHO, ExistingPeriodicWorkPolicy.KEEP, pedido
            )
        }
    }
}
