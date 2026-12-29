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
 * WorkManager CoroutineWorker that fires 30 minutes after a prayer's Azaan time
 * to display the vibration-only "Have you offered {Prayer} prayer? [On Time] | [Late/Qaza]" tracking notification.
 */
class SalahTrackerWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prayerName = inputData.getString(KEY_PRAYER_NAME) ?: "Asr"
        val forceNotify = inputData.getBoolean(KEY_FORCE_NOTIFY, false)

        val repo = AppPreferencesRepository(applicationContext)
        val settings = repo.settingsFlow.value
        val configuredTime = inputData.getString(KEY_CONFIGURED_TIME)
            ?: settings.prayerTimes[prayerName]
            ?: "15:45"

        // 1. Trigger 30-min tracker notification FIRST with time-window enforcement (when !forceNotify)
        // so deferred midnight WorkManager jobs never misfire or cancel this worker mid-execution
        AzaanAlarmScheduler.onTrackerTimeReached(
            context = applicationContext,
            prayerName = prayerName,
            configuredTimeOverride = configuredTime,
            forceNotify = forceNotify,
            enforceTimeWindow = !forceNotify
        )

        // 2. Reschedule tomorrow's daily (prayerTime + 30 min) WorkManager tracker job at the end of doWork()
        val currentPrayerTime = settings.prayerTimes[prayerName] ?: configuredTime
        SalahWorkScheduler.scheduleSingleTrackerWorkAtPrayerPlus30(
            context = applicationContext,
            prayerName = prayerName,
            timeStr = currentPrayerTime,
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
                AzaanTriggerWorker.WORKER_CHANNEL_ID,
                "Salah Reminder Background Scheduler",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background WorkManager execution for Azaan and Salah Tracker"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, AzaanTriggerWorker.WORKER_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Salah Reminder")
            .setContentText("Checking $prayerName prayer status...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(
                TRACKER_WORKER_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            ForegroundInfo(TRACKER_WORKER_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_PRAYER_NAME = "key_prayer_name"
        const val KEY_CONFIGURED_TIME = "key_configured_time"
        const val KEY_FORCE_NOTIFY = "key_force_notify"
        const val TRACKER_WORKER_NOTIFICATION_ID = 4102
    }
}
