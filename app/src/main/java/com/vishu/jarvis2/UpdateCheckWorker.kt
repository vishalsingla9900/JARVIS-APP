package com.vishu.jarvis2

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Checks GitHub Releases in the background and notifies when a newer APK is ready. */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            if (!Updater.check(applicationContext)) return Result.success()
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "jarvis_updates"
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(channelId, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return Result.success()
            }
            val openUpdatePrompt = PendingIntent.getActivity(
                applicationContext, 804,
                Intent(applicationContext, UpdatePromptActivity::class.java)
                    .putExtra(UpdatePromptActivity.EXTRA_VERSION, Updater.newVersion)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(applicationContext, channelId)
            } else {
                @Suppress("DEPRECATION") Notification.Builder(applicationContext)
            }.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("JARVIS update is ready")
                .setContentText("Build ${Updater.newVersion} is available. Tap to update or cancel.")
                .setAutoCancel(true)
                .setContentIntent(openUpdatePrompt)
                .build()
            manager.notify(804, notification)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val work = WorkManager.getInstance(context.applicationContext)
            val immediate = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
                .setConstraints(constraints)
                .build()
            work.enqueueUniqueWork("jarvis_update_check_now", ExistingWorkPolicy.KEEP, immediate)
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            work.enqueueUniquePeriodicWork(
                "jarvis_background_update_check", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
