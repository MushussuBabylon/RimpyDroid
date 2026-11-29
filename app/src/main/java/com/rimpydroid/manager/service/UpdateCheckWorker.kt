package com.rimpydroid.manager.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.MainActivity
import com.rimpydroid.manager.R
import com.rimpydroid.manager.RimpyDroidApp
import com.rimpydroid.manager.Settings
import com.rimpydroid.manager.core.HeldStore
import com.rimpydroid.manager.core.ModScanner
import com.rimpydroid.manager.core.UpdateChecker
import com.rimpydroid.manager.core.UpdateNotice
import com.rimpydroid.manager.ui.Lang
import com.rimpydroid.manager.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The daily look for mod updates (only when the person turned it on, see [UpdateScheduler]). It asks Steam about the
 * Workshop mods in the Mods folder and, if there are updates it has not mentioned yet, shows one notification.
 * It never downloads anything. When anything is wrong (no network, no folder, notifications off) it stays quiet and
 * tries again tomorrow.
 */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("UpdateCheck", "The daily check did not work", e)
        }
        Result.success()
    }

    private fun run() {
        val ctx = applicationContext
        val cfg = Settings(ctx).load()
        if (!cfg.dailyUpdateCheck) return
        val modsDir = cfg.modsDirFile ?: return
        if (!modsDir.isDirectory) return
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return

        val mods = ModScanner.scan(null, modsDir, null).mods.filter { !it.isOfficial && it.workshopId != null }
        if (mods.isEmpty()) return
        val result = UpdateChecker.check(mods)
        // mods whose updates the person holds back are not announced
        val held = try {
            HeldStore(File(ctx.filesDir, "held-updates.json")).load().keys
        } catch (e: Exception) {
            emptySet<Long>()
        }
        val pending = UpdateNotice.pending(mods, result, held)

        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getString(KEY_LAST, null)
        if (pending.isEmpty()) {
            // everything is up to date again: the next update is news
            if (last != null) prefs.edit().remove(KEY_LAST).apply()
            return
        }
        if (!UpdateNotice.shouldNotify(pending, last)) return

        Lang.code = Lang.resolve(cfg.language)
        val (names, more) = UpdateNotice.headline(pending)
        val title = if (pending.size == 1) tr("1 mod has an update") else tr("{0} mods have updates", pending.size)
        val text = names.joinToString(", ") + if (more > 0) " " + tr("and {0} more", more) else ""
        val open = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // "Update all" opens the app, which checks again and starts the downloads (a service cannot be started from here on newer Androids)
        val updateAll = PendingIntent.getActivity(
            ctx,
            1,
            Intent(ctx, MainActivity::class.java)
                .setAction(MainActivity.ACTION_UPDATE_ALL)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        RimpyDroidApp.createChannels(ctx)
        val n = NotificationCompat.Builder(ctx, RimpyDroidApp.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, tr("Update all"), updateAll)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, n)
            prefs.edit().putString(KEY_LAST, UpdateNotice.signature(pending)).apply()
        } catch (e: SecurityException) {
            // the permission was taken back meanwhile
        }
    }

    private companion object {
        const val PREFS = "update_check"
        const val KEY_LAST = "last_signature"
        const val NOTIFICATION_ID = 45
    }
}
