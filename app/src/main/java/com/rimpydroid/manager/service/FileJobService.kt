package com.rimpydroid.manager.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.MainActivity
import com.rimpydroid.manager.R
import com.rimpydroid.manager.RimpyDroidApp
import com.rimpydroid.manager.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps the process alive and shows the progress while [FileJobs] copies mods, makes a ZIP or brings mods back, also
 * with the screen off or the app in the background. The work itself is done by the queue.
 */
@OptIn(FlowPreview::class)
class FileJobService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wakeLock: PowerManager.WakeLock? = null
    private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RimpyDroidApp.createChannels(this)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(FileJobs.jobs.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (e: Exception) {
            AppLog.w("Service", "Could not go to the foreground (file jobs)", e)
            // the queue runs by itself, so the service just stops
            stopped = true
            stopSelf()
            return
        }
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RimpyDroid:files")?.apply {
            setReferenceCounted(false)
            acquire(3 * 60 * 60 * 1000L)
        }

        scope.launch {
            FileJobs.jobs.sample(500).collect { jobs ->
                if (stopped) return@collect
                if (jobs.isEmpty()) finish() else notify(buildNotification(jobs))
            }
        }
        scope.launch {
            FileJobs.results.collect { r ->
                // a ZIP takes minutes: the person may have left the app, so it says when it is done
                if (r.kind == JobKind.EXPORT) {
                    val text = r.message() ?: return@collect
                    val n = NotificationCompat.Builder(this@FileJobService, RimpyDroidApp.CHANNEL_FILES)
                        .setSmallIcon(R.drawable.ic_stat_download)
                        .setContentTitle(if (r.error == null && !r.cancelled) tr("ZIP file ready") else tr("ZIP file"))
                        .setContentText(text)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                        .setContentIntent(openAppIntent())
                        .setAutoCancel(true)
                        .build()
                    notify(n, SUMMARY_ID)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) FileJobs.cancelAll()
        return START_NOT_STICKY
    }

    /** Android 15 limits "data sync" services to about six hours. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w("Service", "Android stopped the file service (time limit)")
        FileJobs.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        stopped = true
        scope.cancel()
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
            // already released
        }
        super.onDestroy()
    }

    private fun notify(n: Notification, id: Int = NOTIFICATION_ID) {
        val nm = NotificationManagerCompat.from(this)
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            // notification permission revoked meanwhile
        }
    }

    private fun finish() {
        stopped = true
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun openAppIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun buildNotification(jobs: List<FileJobInfo>): Notification {
        val first = jobs.firstOrNull()
        val title = when (first?.kind) {
            JobKind.EXPORT -> tr("Making a ZIP")
            JobKind.RESTORE -> tr("Bringing mods back")
            JobKind.INSTALL -> tr("Installing mods from a ZIP")
            else -> tr("Copying mods")
        }
        val progress = first?.progress
        val text = when {
            first == null -> tr("Waiting…")
            !progress?.label.isNullOrBlank() -> tr("{0}: {1}", first.title, progress?.label ?: "")
            else -> first.title
        }
        val percent = ((progress?.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
        val more = jobs.size - 1

        val cancel = PendingIntent.getService(
            this, 2,
            Intent(this, FileJobService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, RimpyDroidApp.CHANNEL_FILES)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, progress == null || progress.total <= 0)
            .setContentIntent(openAppIntent())
            .addAction(0, tr("Cancel"), cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        builder.setSubText(if (more > 0) tr("{0}% · {1} more waiting", percent, more) else "$percent%")
        return builder.build()
    }

    companion object {
        private const val NOTIFICATION_ID = 43
        private const val SUMMARY_ID = 44
        const val ACTION_CANCEL_ALL = "com.rimpydroid.manager.CANCEL_FILE_JOBS"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, FileJobService::class.java))
            } catch (e: Exception) {
                // e.g. started from the background on Android 12+: the queue still runs, just without the notification
                AppLog.w("Service", "Could not start the file service", e)
            }
        }
    }
}
