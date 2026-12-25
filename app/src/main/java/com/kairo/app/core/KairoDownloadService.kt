package com.kairo.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kairo.app.KairoApplication
import com.kairo.app.MainActivity
import com.kairo.app.R

/**
 * Pure JVM helper formatting foreground download notification title, body, and overall progress.
 */
object DownloadNotificationFormatter {
    data class Summary(
        val title: String,
        val text: String,
        val progressPercent: Int?,
    )

    fun format(items: List<ActiveDownloadItem>): Summary {
        if (items.isEmpty()) {
            return Summary("Downloads concluídos", "Armazenamento offline atualizado", 100)
        }
        val primary = items.first()
        val title = if (items.size == 1) {
            "Baixando · ${primary.title}"
        } else {
            "Baixando ${items.size} itens em segundo plano"
        }
        val pctValues = items.mapNotNull { it.progressPercent }
        val avgPct = if (pctValues.isNotEmpty()) (pctValues.sum() / pctValues.size).coerceIn(0, 100) else null
        val pctLabel = primary.progressPercent?.let { " ($it%)" } ?: ""
        val text = if (items.size == 1) {
            "${primary.kind} · ${primary.subtitle}$pctLabel"
        } else {
            "${primary.kind}: ${primary.title}$pctLabel (+${items.size - 1})"
        }
        return Summary(title = title, text = text, progressPercent = avgPct)
    }
}

/**
 * Foreground service keeping KAIRO downloads alive when the app is minimized or the screen is off.
 */
class KairoDownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "kairo_downloads"
        private const val NOTIFICATION_ID = 4091
        private const val ACTION_STOP = "com.kairo.app.action.STOP_DOWNLOADS"
        private const val ACTION_CANCEL_ALL = "com.kairo.app.action.CANCEL_ALL_DOWNLOADS"

        @Volatile
        private var currentItems: List<ActiveDownloadItem> = emptyList()

        @Volatile
        private var isRunning: Boolean = false

        /** Verdadeiro só depois de `startForeground`: parar o serviço antes disso derruba o app. */
        @Volatile
        private var inForeground: Boolean = false

        fun sync(context: Context, items: List<ActiveDownloadItem>) {
            currentItems = items
            if (items.isEmpty()) {
                // Ainda subindo: o onStartCommand vê a lista vazia e se encerra sozinho.
                if (!isRunning || !inForeground) return
                runCatching {
                    context.stopService(Intent(context, KairoDownloadService::class.java))
                }
                // O onDestroy é assíncrono; não deixar um segundo pedido de parada pegar o serviço novo.
                inForeground = false
            } else {
                isRunning = true
                runCatching {
                    val intent = Intent(context, KairoDownloadService::class.java)
                    ContextCompat.startForegroundService(context, intent)
                }
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kairo:download_wakelock")?.apply {
                setReferenceCounted(false)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val snapshot = currentItems
        val notification = buildNotification(snapshot)
        // Always enter foreground first to satisfy startForegroundService() contract on API 26+,
        // even if the download finished before onStartCommand ran.
        // No Android 15 isto lança se a cota diária de "dataSync" acabou.
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { t -> KairoDiagnosticLog.record("DOWNLOAD", "Serviço em primeiro plano recusado", t) }
        if (started.isFailure) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        inForeground = true
        // Renova o limite a cada atualização: downloads longos passavam de 1 h e a CPU dormia.
        runCatching { wakeLock?.acquire(60 * 60_000L) }
        if (intent?.action == ACTION_CANCEL_ALL) {
            isRunning = false
            runCatching { (application as? KairoApplication)?.offlineManager?.cancelAllDownloads() }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP || snapshot.isEmpty()) {
            isRunning = false
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        return START_NOT_STICKY
    }

    /** Android 15: serviço "dataSync" que não se encerra no fim da cota faz o sistema derrubar o app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        isRunning = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isRunning = false
        inForeground = false
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads em Segundo Plano",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Progresso dos downloads offline de filmes, séries, animes, mangás e músicas."
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(items: List<ActiveDownloadItem>): Notification {
        val summary = DownloadNotificationFormatter.format(items)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val cancelIntent = Intent(this, KairoDownloadService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPending = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pct = summary.progressPercent
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(summary.title)
            .setContentText(summary.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, pct ?: 0, pct == null)
            .setContentIntent(pending)
            .addAction(0, "Cancelar", cancelPending)
            .build()
    }
}
