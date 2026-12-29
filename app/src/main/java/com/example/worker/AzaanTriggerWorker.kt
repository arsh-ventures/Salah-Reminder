package com.example.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.R
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.repository.AppPreferencesRepository

/**
 * WorkManager CoroutineWorker that triggers the Azaan notification and full MP3 Foreground Service
 * at the user's configured prayer time, and schedules the 30-minute delayed SalahTrackerWorker.
 */
class AzaanTriggerWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prayerName = inputData.getString(KEY_PRAYER_NAME) ?: "Fajr"
        val repo = AppPreferencesRepository(applicationContext)
        val settings = repo.settingsFlow.value
        val configuredTime = settings.prayerTimes[prayerName] ?: "05:15"

        // 1. Trigger Azaan FIRST with strict time-window enforcement so deferred midnight jobs
        // never fire out-of-window notifications or cancel this worker mid-execution
        AzaanAlarmScheduler.onAzaanTimeReached(
            context = applicationContext,
            prayerName = prayerName,
            configuredTimeOverride = configuredTime,
            enforceTimeWindow = true
        )

        // 2. Schedule tomorrow's WorkManager job at the very end of doWork()
        SalahWorkScheduler.scheduleSingleAzaanWork(
            context = applicationContext,
            prayerName = prayerName,
            timeStr = configuredTime,
            forceTomorrow = true,
            policy = ExistingWorkPolicy.REPLACE
        )

        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val prayerName = inputData.getString(KEY_PRAYER_NAME) ?: "Prayer"
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            val channel = NotificationChannel(
                WORKER_CHANNEL_ID,
                "Salah Reminder Background Scheduler",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background WorkManager execution for Azaan and Salah Tracker"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, WORKER_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Salah Reminder")
            .setContentText("Starting $prayerName Azaan...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                WORKER_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            ForegroundInfo(WORKER_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_PRAYER_NAME = "key_prayer_name"
        const val WORKER_CHANNEL_ID = "salah_worker_bg_channel"
        const val WORKER_NOTIFICATION_ID = 4101
    }
}
