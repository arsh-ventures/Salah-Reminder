package com.example.worker

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.model.PrayerName
import com.example.data.repository.AppPreferencesRepository
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Coordinates WorkManager background jobs for:
 * 1. Daily Azaan triggers at each prayer's configured time (AzaanTriggerWorker)
 * 2. 30-minute delayed Salah Tracker vibration notifications after each prayer (SalahTrackerWorker)
 * 3. 15-minute periodic schedule watchdog (PrayerScheduleSyncWorker)
 */
object SalahWorkScheduler {

    private const val UNIQUE_AZAAN_WORK_PREFIX = "salah_azaan_work_"
    private const val UNIQUE_TRACKER_DAILY_WORK_PREFIX = "salah_tracker_daily_work_"
    private const val UNIQUE_TRACKER_30M_WORK_PREFIX = "salah_tracker_30m_delay_"
    private const val UNIQUE_PERIODIC_SYNC_WORK = "salah_periodic_schedule_sync"

    const val TAG_AZAAN_WORK = "tag_salah_azaan_work"
    const val TAG_TRACKER_WORK = "tag_salah_tracker_work"
    const val TAG_TRACKER_30M_DELAY = "tag_salah_tracker_30m_delay"

    fun scheduleAllPrayerWork(
        context: Context,
        prayerTimes: Map<String, String>,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP
    ) {
        try {
            val repo = AppPreferencesRepository(context)
            PrayerName.ORDERED.forEach { prayer ->
                val prayerName = prayer.displayName
                val timeStr = prayerTimes[prayerName] ?: return@forEach
                val azaanStamp = AppPreferencesRepository.buildAzaanClaimStamp(prayerName, timeStr)
                val alreadyClaimedAzaan = repo.hasClaimedAlarmTriggerMinute(azaanStamp, prayerName)

                scheduleSingleAzaanWork(
                    context = context,
                    prayerName = prayerName,
                    timeStr = timeStr,
                    forceTomorrow = alreadyClaimedAzaan,
                    policy = policy
                )

                val trackerStamp = AppPreferencesRepository.buildTrackerClaimStamp(prayerName, timeStr)
                val alreadyClaimedTracker = repo.hasClaimedTrackerTriggerMinute(trackerStamp, prayerName)
                scheduleSingleTrackerWorkAtPrayerPlus30(
                    context = context,
                    prayerName = prayerName,
                    timeStr = timeStr,
                    forceTomorrow = alreadyClaimedTracker,
                    policy = policy
                )
            }
            schedulePeriodicSyncWork(context)
        } catch (_: Exception) {
            // Safeguard against uninitialized WorkManager in isolated unit test environments
        }
    }

    fun scheduleSingleAzaanWork(
        context: Context,
        prayerName: String,
        timeStr: String,
        forceTomorrow: Boolean = false,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE
    ) {
        val parts = timeStr.split(":")
        if (parts.size != 2) return
        val hour = parts[0].toIntOrNull() ?: return
        val minute = parts[1].toIntOrNull() ?: return

        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (forceTomorrow || target.timeInMillis <= now.timeInMillis) {
            target.add(Calendar.DAY_OF_YEAR, 1)
        }

        val delayMillis = (target.timeInMillis - now.timeInMillis).coerceAtLeast(1000L)

        val inputData = Data.Builder()
            .putString(AzaanTriggerWorker.KEY_PRAYER_NAME, prayerName)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<AzaanTriggerWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(inputData)
            .addTag(TAG_AZAAN_WORK)
            .addTag("${TAG_AZAAN_WORK}_$prayerName")
            .build()

        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$UNIQUE_AZAAN_WORK_PREFIX$prayerName",
                policy,
                workRequest
            )
        } catch (_: Exception) {}
    }

    /**
     * Pre-schedules a daily WorkManager job for (configured prayer time + 30 minutes).
     */
    fun scheduleSingleTrackerWorkAtPrayerPlus30(
        context: Context,
        prayerName: String,
        timeStr: String,
        forceTomorrow: Boolean = false,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE
    ) {
        val parts = timeStr.split(":")
        if (parts.size != 2) return
        val hour = parts[0].toIntOrNull() ?: return
        val minute = parts[1].toIntOrNull() ?: return

        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, 30) // Strictly 30 minutes after Azaan time
        }

        if (forceTomorrow || target.timeInMillis <= now.timeInMillis) {
            target.add(Calendar.DAY_OF_YEAR, 1)
        }

        val delayMillis = (target.timeInMillis - now.timeInMillis).coerceAtLeast(1000L)

        val inputData = Data.Builder()
            .putString(SalahTrackerWorker.KEY_PRAYER_NAME, prayerName)
            .putString(SalahTrackerWorker.KEY_CONFIGURED_TIME, timeStr)
            .putBoolean(SalahTrackerWorker.KEY_FORCE_NOTIFY, false)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<SalahTrackerWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setInputData(inputData)
            .addTag(TAG_TRACKER_WORK)
            .addTag("${TAG_TRACKER_WORK}_$prayerName")
            .build()

        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$UNIQUE_TRACKER_DAILY_WORK_PREFIX$prayerName",
                policy,
                workRequest
            )
        } catch (_: Exception) {}
    }

    /**
     * Enqueues a dedicated 30-minute delayed WorkManager job immediately when an Azaan triggers,
     * ensuring the Salah Tracker reminder fires 30 minutes later in the background.
     */
    fun schedule30MinTrackerWork(
        context: Context,
        prayerName: String,
        configuredTime: String? = null,
        forceNotify: Boolean = false
    ) {
        val inputBuilder = Data.Builder()
            .putString(SalahTrackerWorker.KEY_PRAYER_NAME, prayerName)
            .putBoolean(SalahTrackerWorker.KEY_FORCE_NOTIFY, forceNotify)

        if (configuredTime != null) {
            inputBuilder.putString(SalahTrackerWorker.KEY_CONFIGURED_TIME, configuredTime)
        }

        val workRequest = OneTimeWorkRequestBuilder<SalahTrackerWorker>()
            .setInitialDelay(30, TimeUnit.MINUTES)
            .setInputData(inputBuilder.build())
            .addTag(TAG_TRACKER_30M_DELAY)
            .addTag("${TAG_TRACKER_30M_DELAY}_$prayerName")
            .build()

        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$UNIQUE_TRACKER_30M_WORK_PREFIX$prayerName",
                ExistingWorkPolicy.REPLACE,
                workRequest
            )
        } catch (_: Exception) {}
    }

    fun schedulePeriodicSyncWork(context: Context) {
        val periodicRequest = PeriodicWorkRequestBuilder<PrayerScheduleSyncWorker>(
            15, TimeUnit.MINUTES
        ).build()

        try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_SYNC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
            )
        } catch (_: Exception) {}
    }

    fun cancelAllPrayerWork(context: Context) {
        try {
            val wm = WorkManager.getInstance(context)
            wm.cancelAllWorkByTag(TAG_AZAAN_WORK)
            wm.cancelAllWorkByTag(TAG_TRACKER_WORK)
            wm.cancelAllWorkByTag(TAG_TRACKER_30M_DELAY)
        } catch (_: Exception) {}
    }
}
