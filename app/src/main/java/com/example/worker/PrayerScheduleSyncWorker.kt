package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkerParameters
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.repository.AppPreferencesRepository
import com.example.service.PrayerMonitorForegroundService

/**
 * Periodic WorkManager watchdog (runs every 15 minutes) that verifies:
 * 1. Any due Azaan or 30-minute post-Azaan Salah Tracker notification is fired immediately.
 * 2. PrayerMonitorForegroundService is running when tracking is active.
 * 3. All 5 daily prayer AlarmManager alarms and WorkManager jobs remain scheduled.
 */
class PrayerScheduleSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val repo = AppPreferencesRepository(applicationContext)
        val settings = repo.settingsFlow.value

        if (!settings.isExemptMode) {
            AzaanAlarmScheduler.checkAndFireDueEvents(applicationContext)
            AzaanAlarmScheduler.scheduleExactAlarmsOnly(applicationContext, settings.prayerTimes)
            SalahWorkScheduler.scheduleAllPrayerWork(
                context = applicationContext,
                prayerTimes = settings.prayerTimes,
                policy = ExistingWorkPolicy.KEEP
            )
            PrayerMonitorForegroundService.startOrUpdate(applicationContext)
        }

        return Result.success()
    }
}
