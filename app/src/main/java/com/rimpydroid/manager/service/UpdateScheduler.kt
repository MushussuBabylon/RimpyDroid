package com.rimpydroid.manager.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.rimpydroid.manager.AppLog
import java.util.concurrent.TimeUnit

/** Starts or stops the daily update check (a periodic job of Android that survives a restart of the phone). */
object UpdateScheduler {

    private const val NAME = "daily-update-check"

    /** The first check comes a few hours after it was turned on, then once a day. */
    private const val FIRST_DELAY_HOURS = 6L

    fun apply(context: Context, enabled: Boolean) {
        try {
            val work = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                work.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(FIRST_DELAY_HOURS, TimeUnit.HOURS)
                .build()
            // KEEP: asking again (at every start of the app) does not push the next check further away
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: Exception) {
            AppLog.w("UpdateCheck", "Could not ${if (enabled) "schedule" else "cancel"} the daily check", e)
        }
    }
}
