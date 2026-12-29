package com.example.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.ExistingWorkPolicy
import com.example.MainActivity
import com.example.data.model.PrayerName
import com.example.data.repository.AppPreferencesRepository
import com.example.receiver.AzaanAlarmReceiver
import com.example.receiver.PrayerTrackingReceiver
import com.example.service.PrayerMonitorForegroundService
import com.example.worker.SalahWorkScheduler
import java.util.Calendar
import kotlin.math.abs

object AzaanAlarmScheduler {

    private const val AZAAN_BASE_REQUEST_CODE = 100
    private const val TRACKER_BASE_REQUEST_CODE = 200

    data class ScheduledAlarmEntry(
        val triggerAtMillis: Long,
        val pendingIntent: PendingIntent
    )

    /**
     * Schedules the complete 3-layer background notification infrastructure:
     * 1. Exact AlarmManager alarms (setExactAndAllowWhileIdle + single soonest setAlarmClock)
     * 2. Jetpack WorkManager jobs (AzaanTriggerWorker, SalahTrackerWorker, PrayerScheduleSyncWorker)
     * 3. Persistent Foreground Monitor Service (PrayerMonitorForegroundService)
     */
    fun scheduleAllPrayerAlarms(
        context: Context,
        prayerTimes: Map<String, String>,
        replaceWork: Boolean = false
    ) {
        val repo = AppPreferencesRepository(context)
        if (repo.settingsFlow.value.isExemptMode) {
            cancelAllPrayerAlarms(context)
            return
        }

        scheduleExactAlarmsOnly(context, prayerTimes)
        SalahWorkScheduler.scheduleAllPrayerWork(
            context = context,
            prayerTimes = prayerTimes,
            policy = if (replaceWork) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        )
        PrayerMonitorForegroundService.startOrUpdate(context)
    }

    /**
     * Validates whether the current wall-clock time is within the prescribed Azaan trigger window
     * for [timeStr] ("HH:mm") so delayed background jobs (e.g. WorkManager running at midnight)
     * can never misfire out-of-window notifications or pollute today's claim stamps.
     */
    fun isWithinAzaanTimeWindow(
        nowMillis: Long,
        timeStr: String,
        updatedAtMillis: Long = 0L
    ): Boolean {
        val parts = timeStr.split(":")
        if (parts.size != 2) return false
        val hour = parts[0].toIntOrNull() ?: return false
        val minute = parts[1].toIntOrNull() ?: return false
        if (hour !in 0..23 || minute !in 0..59) return false

        val targetToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val endOfPrayerMinuteMillis = targetToday + 59_999L
        return nowMillis >= targetToday - 45_000L &&
            nowMillis <= targetToday + 12 * 60 * 1000L &&
            updatedAtMillis <= endOfPrayerMinuteMillis
    }

    /**
     * Validates whether the current wall-clock time is within the 30-minute post-Azaan Salah Tracker
     * window for [prayerName] configured at [timeStr] ("HH:mm").
     */
    fun isWithinTrackerTimeWindow(
        repo: AppPreferencesRepository,
        prayerName: String,
        nowMillis: Long,
        timeStr: String,
        updatedAtMillis: Long = 0L
    ): Boolean {
        // 1. Check exact 30-minute timer recorded when the prayer's Azaan fired
        val pendingTracker = repo.getPendingTrackerTrigger(prayerName)
        if (pendingTracker != null) {
            val triggerAtMillis = pendingTracker.first
            if (nowMillis >= triggerAtMillis - 45_000L &&
                nowMillis <= triggerAtMillis + 25 * 60 * 1000L
            ) {
                return true
            }
            // If pending tracker is older than 25 minutes past its due time, clear stale entry
            if (nowMillis > triggerAtMillis + 25 * 60 * 1000L) {
                repo.clearPendingTrackerTrigger(prayerName)
            }
        }

        // 2. Check scheduled (configuredTime + 30 minutes) window (including midnight wrap-around for late Isha)
        val parts = timeStr.split(":")
        if (parts.size != 2) return false
        val hour = parts[0].toIntOrNull() ?: return false
        val minute = parts[1].toIntOrNull() ?: return false
        if (hour !in 0..23 || minute !in 0..59) return false

        val trackerTargetToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, 30)
        }.timeInMillis

        val trackerTargetFromYesterday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, 30)
        }.timeInMillis

        val matchesToday = nowMillis >= trackerTargetToday - 45_000L &&
            nowMillis <= trackerTargetToday + 15 * 60 * 1000L &&
            updatedAtMillis <= trackerTargetToday + 59_999L

        val matchesYesterdayWrap = nowMillis >= trackerTargetFromYesterday - 45_000L &&
            nowMillis <= trackerTargetFromYesterday + 15 * 60 * 1000L &&
            updatedAtMillis <= trackerTargetFromYesterday + 59_999L

        return matchesToday || matchesYesterdayWrap
    }

    /**
     * Unified coordinator invoked by MainViewModel (every 1s), PrayerMonitorForegroundService (every 5s),
     * and PrayerScheduleSyncWorker to catch any due Azaan or 30-minute post-Azaan Tracker notification.
     */
    fun checkAndFireDueEvents(context: Context) {
        val repo = AppPreferencesRepository(context)
        val settings = repo.settingsFlow.value
        if (settings.isExemptMode) return

        val now = Calendar.getInstance()
        val nowMillis = now.timeInMillis

        for (prayer in PrayerName.ORDERED) {
            val prayerName = prayer.displayName
            val timeStr = settings.prayerTimes[prayerName] ?: continue
            val updatedAtMillis = repo.getPrayerTimeUpdatedAtMillis(prayerName)

            // 1. Check if Today's Azaan is due right now
            if (isWithinAzaanTimeWindow(nowMillis, timeStr, updatedAtMillis)) {
                val azaanStamp = AppPreferencesRepository.buildAzaanClaimStamp(prayerName, timeStr)
                if (!repo.hasClaimedAlarmTriggerMinute(azaanStamp, prayerName)) {
                    onAzaanTimeReached(
                        context = context,
                        prayerName = prayerName,
                        configuredTimeOverride = timeStr,
                        enforceTimeWindow = true
                    )
                }
            }

            // 2. Check if the 30-Minute Post-Azaan Salah Tracker notification is due right now
            val pendingTracker = repo.getPendingTrackerTrigger(prayerName)
            if (pendingTracker != null) {
                val (triggerAtMillis, pendingConfiguredTime) = pendingTracker
                if (nowMillis >= triggerAtMillis &&
                    nowMillis <= triggerAtMillis + 25 * 60 * 1000L
                ) {
                    onTrackerTimeReached(
                        context = context,
                        prayerName = prayerName,
                        configuredTimeOverride = pendingConfiguredTime,
                        enforceTimeWindow = false
                    )
                    continue
                } else if (nowMillis > triggerAtMillis + 25 * 60 * 1000L) {
                    repo.clearPendingTrackerTrigger(prayerName)
                }
            }

            if (isWithinTrackerTimeWindow(repo, prayerName, nowMillis, timeStr, updatedAtMillis)) {
                val trackerStamp = AppPreferencesRepository.buildTrackerClaimStamp(prayerName, timeStr)
                if (!repo.hasClaimedTrackerTriggerMinute(trackerStamp, prayerName)) {
                    onTrackerTimeReached(
                        context = context,
                        prayerName = prayerName,
                        configuredTimeOverride = timeStr,
                        enforceTimeWindow = true
                    )
                }
            }
        }
    }

    /**
     * Atomically claims and triggers a prayer's Azaan notification + full Sunni Adhan audio,
     * and schedules the 30-minute follow-up Salah Tracker reminder ("Have you offered {Prayer} prayer?").
     */
    fun onAzaanTimeReached(
        context: Context,
        prayerName: String,
        configuredTimeOverride: String? = null,
        enforceTimeWindow: Boolean = false
    ): Boolean {
        val repo = AppPreferencesRepository(context)
        val settings = repo.settingsFlow.value
        if (settings.isExemptMode) return false

        val timeStr = configuredTimeOverride ?: settings.prayerTimes[prayerName] ?: "05:15"

        if (enforceTimeWindow) {
            val nowMillis = System.currentTimeMillis()
            val updatedAtMillis = repo.getPrayerTimeUpdatedAtMillis(prayerName)
            if (!isWithinAzaanTimeWindow(nowMillis, timeStr, updatedAtMillis)) {
                // Reject out-of-window / midnight misfire without claiming today's stamp
                scheduleExactAlarmsOnly(context, settings.prayerTimes)
                return false
            }
        }

        val claimStamp = AppPreferencesRepository.buildAzaanClaimStamp(prayerName, timeStr)
        val claimed = repo.claimAlarmTriggerMinute(claimStamp, prayerName)

        if (claimed) {
            val nowMillis = System.currentTimeMillis()
            val trackerDueAtMillis = nowMillis + 30 * 60 * 1000L
            repo.setPendingTrackerTrigger(prayerName, trackerDueAtMillis, timeStr)

            AzaanAlarmReceiver.triggerAzaanNow(context, prayerName, isTest = false)
            scheduleTrackingNotificationAfter30Min(
                context = context,
                prayerName = prayerName,
                configuredTime = timeStr,
                triggerAtMillis = trackerDueAtMillis
            )
        }

        // Ensure tomorrow's Azaan and the upcoming 30-min tracker are queued in AlarmManager
        scheduleExactAlarmsOnly(context, settings.prayerTimes)
        return claimed
    }

    /**
     * Atomically claims and triggers the 30-minute post-Azaan Salah Tracker notification
     * ("Have you offered {Prayer} prayer? [On Time] | [Late/Qaza]").
     */
    fun onTrackerTimeReached(
        context: Context,
        prayerName: String,
        configuredTimeOverride: String? = null,
        forceNotify: Boolean = false,
        enforceTimeWindow: Boolean = false
    ): Boolean {
        val repo = AppPreferencesRepository(context)
        val settings = repo.settingsFlow.value
        if (settings.isExemptMode) return false

        val timeStr = configuredTimeOverride
            ?: repo.getPendingTrackerTrigger(prayerName)?.second
            ?: settings.prayerTimes[prayerName]
            ?: "15:45"

        if (enforceTimeWindow && !forceNotify) {
            val nowMillis = System.currentTimeMillis()
            val updatedAtMillis = repo.getPrayerTimeUpdatedAtMillis(prayerName)
            if (!isWithinTrackerTimeWindow(repo, prayerName, nowMillis, timeStr, updatedAtMillis)) {
                // Reject out-of-window / midnight misfire without claiming today's stamp
                scheduleExactAlarmsOnly(context, settings.prayerTimes)
                return false
            }
        }

        repo.clearPendingTrackerTrigger(prayerName)

        val trackerStamp = AppPreferencesRepository.buildTrackerClaimStamp(prayerName, timeStr)
        val shouldNotify = if (forceNotify) {
            repo.claimTrackerTriggerMinute(trackerStamp, prayerName)
            true
        } else {
            repo.claimTrackerTriggerMinute(trackerStamp, prayerName)
        }

        if (shouldNotify) {
            PrayerTrackingReceiver.showVibrationOnlyTrackingNotification(
                context = context,
                prayerName = prayerName,
                isTest = false
            )
        }

        scheduleExactAlarmsOnly(context, settings.prayerTimes)
        return shouldNotify
    }

    fun scheduleExactAlarmsOnly(context: Context, prayerTimes: Map<String, String>) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val repo = AppPreferencesRepository(context)
        val entries = mutableListOf<ScheduledAlarmEntry>()

        PrayerName.ORDERED.forEachIndexed { index, prayer ->
            val prayerName = prayer.displayName
            val timeStr = prayerTimes[prayerName] ?: return@forEachIndexed
            val azaanStamp = AppPreferencesRepository.buildAzaanClaimStamp(prayerName, timeStr)
            val alreadyClaimedAzaanToday = repo.hasClaimedAlarmTriggerMinute(azaanStamp, prayerName)

            val azaanEntry = scheduleSinglePrayerAlarm(
                context = context,
                alarmManager = alarmManager,
                prayerName = prayerName,
                timeStr = timeStr,
                requestCode = AZAAN_BASE_REQUEST_CODE + index,
                forceTomorrow = alreadyClaimedAzaanToday
            )
            if (azaanEntry != null) entries.add(azaanEntry)

            val trackerStamp = AppPreferencesRepository.buildTrackerClaimStamp(prayerName, timeStr)
            val alreadyClaimedTrackerToday = repo.hasClaimedTrackerTriggerMinute(trackerStamp, prayerName)
            val pendingTracker = repo.getPendingTrackerTrigger(prayerName)

            val trackerEntry = scheduleSinglePrayerTrackerAlarm(
                context = context,
                alarmManager = alarmManager,
                prayerName = prayerName,
                timeStr = timeStr,
                requestCode = TRACKER_BASE_REQUEST_CODE + index,
                forceTomorrow = alreadyClaimedTrackerToday,
                explicitTriggerAtMillis = pendingTracker?.first?.takeIf { it > System.currentTimeMillis() }
            )
            if (trackerEntry != null) entries.add(trackerEntry)
        }

        // Register ONLY the chronologically SOONEST upcoming alarm with setAlarmClock
        // so the OS never throttles rapid-fire setAlarmClock calls and always wakes up for the next event.
        val soonest = entries.minByOrNull { it.triggerAtMillis }
        if (soonest != null) {
            scheduleGuaranteedWakeupAlarm(context, alarmManager, soonest.triggerAtMillis, soonest.pendingIntent)
        }
    }

    fun scheduleSinglePrayerAlarm(
        context: Context,
        alarmManager: AlarmManager,
        prayerName: String,
        timeStr: String,
        requestCode: Int,
        forceTomorrow: Boolean = false
    ): ScheduledAlarmEntry? {
        val parts = timeStr.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null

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

        val intent = Intent(context, AzaanAlarmReceiver::class.java).apply {
            action = AzaanAlarmReceiver.ACTION_PRAYER_AZAAN
            data = Uri.parse("salahreminder://alarm/azaan/$prayerName")
            putExtra(AzaanAlarmReceiver.EXTRA_PRAYER_NAME, prayerName)
            putExtra(AzaanAlarmReceiver.EXTRA_REQUEST_CODE, requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        scheduleExactDozeAlarm(alarmManager, target.timeInMillis, pendingIntent)
        return ScheduledAlarmEntry(target.timeInMillis, pendingIntent)
    }

    /**
     * Schedules the daily 30-minute post-Azaan tracker check-in for a prayer's configured time + 30 minutes
     * (or an explicit pending 30-minute timestamp if Azaan has already triggered).
     */
    fun scheduleSinglePrayerTrackerAlarm(
        context: Context,
        alarmManager: AlarmManager,
        prayerName: String,
        timeStr: String,
        requestCode: Int,
        forceTomorrow: Boolean = false,
        explicitTriggerAtMillis: Long? = null
    ): ScheduledAlarmEntry? {
        val triggerAtMillis = if (explicitTriggerAtMillis != null && explicitTriggerAtMillis > System.currentTimeMillis()) {
            explicitTriggerAtMillis
        } else {
            val parts = timeStr.split(":")
            if (parts.size != 2) return null
            val hour = parts[0].toIntOrNull() ?: return null
            val minute = parts[1].toIntOrNull() ?: return null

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
            target.timeInMillis
        }

        val trackingIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
            action = PrayerTrackingReceiver.ACTION_SHOW_TRACKING
            data = Uri.parse("salahreminder://alarm/tracker/$prayerName")
            putExtra(PrayerTrackingReceiver.EXTRA_PRAYER_NAME, prayerName)
            putExtra(PrayerTrackingReceiver.EXTRA_REQUEST_CODE, requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            trackingIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        scheduleExactDozeAlarm(alarmManager, triggerAtMillis, pendingIntent)
        return ScheduledAlarmEntry(triggerAtMillis, pendingIntent)
    }

    /**
     * Reinforces the 30-minute tracker notification from the moment an Azaan triggers
     * using both AlarmManager and WorkManager (OneTimeWorkRequest with 30m delay).
     */
    fun scheduleTrackingNotificationAfter30Min(
        context: Context,
        prayerName: String,
        configuredTime: String? = null,
        triggerAtMillis: Long = System.currentTimeMillis() + 30 * 60 * 1000L,
        requestCode: Int = TRACKER_BASE_REQUEST_CODE + (PrayerName.fromString(prayerName)?.ordinal ?: abs(prayerName.hashCode() % 50))
    ) {
        val repo = AppPreferencesRepository(context)
        val resolvedTime = configuredTime ?: repo.settingsFlow.value.prayerTimes[prayerName] ?: "15:45"
        repo.setPendingTrackerTrigger(prayerName, triggerAtMillis, resolvedTime)

        SalahWorkScheduler.schedule30MinTrackerWork(
            context = context,
            prayerName = prayerName,
            configuredTime = resolvedTime
        )

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        val trackingIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
            action = PrayerTrackingReceiver.ACTION_SHOW_TRACKING
            data = Uri.parse("salahreminder://alarm/tracker/$prayerName")
            putExtra(PrayerTrackingReceiver.EXTRA_PRAYER_NAME, prayerName)
            putExtra(PrayerTrackingReceiver.EXTRA_REQUEST_CODE, requestCode)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            trackingIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        scheduleExactDozeAlarm(alarmManager, triggerAtMillis, pendingIntent)
    }

    /**
     * Schedules an exact Doze-bypassing alarm for each prayer event without spamming the system's
     * single AlarmClockInfo slot on every iteration.
     */
    private fun scheduleExactDozeAlarm(
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            try {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } catch (_: Exception) {
                alarmManager.set(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        }
    }

    /**
     * Registers the single chronologically soonest upcoming alarm using AlarmManager.setAlarmClock(...)
     * so Android 8–16 never defers it in Doze mode and grants FGS start exemption.
     */
    private fun scheduleGuaranteedWakeupAlarm(
        context: Context,
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        val showAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val showPendingIntent = PendingIntent.getActivity(
            context,
            0,
            showAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMillis, showPendingIntent)
                    alarmManager.setAlarmClock(clockInfo, pendingIntent)
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
            } else {
                val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMillis, showPendingIntent)
                alarmManager.setAlarmClock(clockInfo, pendingIntent)
            }
        } catch (_: SecurityException) {
            scheduleExactDozeAlarm(alarmManager, triggerAtMillis, pendingIntent)
        }
    }

    fun cancelAllPrayerAlarms(context: Context) {
        SalahWorkScheduler.cancelAllPrayerWork(context)
        PrayerMonitorForegroundService.stop(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        PrayerName.ORDERED.forEachIndexed { index, prayer ->
            val prayerName = prayer.displayName
            val azaanIntent = Intent(context, AzaanAlarmReceiver::class.java).apply {
                action = AzaanAlarmReceiver.ACTION_PRAYER_AZAAN
                data = Uri.parse("salahreminder://alarm/azaan/$prayerName")
            }
            val azaanPi = PendingIntent.getBroadcast(
                context,
                AZAAN_BASE_REQUEST_CODE + index,
                azaanIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (azaanPi != null) {
                alarmManager.cancel(azaanPi)
            }

            val trackerIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
                action = PrayerTrackingReceiver.ACTION_SHOW_TRACKING
                data = Uri.parse("salahreminder://alarm/tracker/$prayerName")
            }
            val trackerPi = PendingIntent.getBroadcast(
                context,
                TRACKER_BASE_REQUEST_CODE + index,
                trackerIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (trackerPi != null) {
                alarmManager.cancel(trackerPi)
            }
        }
    }
}
