package com.example.atomicclockapp

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Checks GitHub for a new release twice a day in the background and posts a
 * notification when there is one, so updates are noticed even when the app
 * isn't opened. Tapping it opens the app, which offers to install the update.
 */
object UpdateCheck {
    private const val WORK_NAME = "update_check"
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 2
    private const val KEY_NOTIFIED = "update_notified_version"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<Worker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    @SuppressLint("MissingPermission") // Checked by areNotificationsEnabled()
    private fun notifyUpdate(context: Context, version: String) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (prefs.getString(KEY_NOTIFIED, null) == version) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Atomic Clock $version is available")
            .setContentText("Tap to open Atomic Clock and install it.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            manager.notify(NOTIFICATION_ID, notification)
            prefs.edit().putString(KEY_NOTIFIED, version).apply()
        }
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val release = AppUpdater(applicationContext).checkForUpdate()
            if (release != null) notifyUpdate(applicationContext, release.versionName)
            return Result.success()
        }
    }
}
