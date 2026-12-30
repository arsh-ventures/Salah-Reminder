package com.example.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.MainActivity
import com.example.data.model.PrayerName
import com.example.data.repository.AppPreferencesRepository
import com.example.receiver.AzaanAlarmReceiver
import com.example.receiver.PrayerTrackingReceiver
import java.util.Calendar

/**
 * The only place that decides when an Azaan or a Salah Tracker check-in fires.
 *
 * Every event is one AlarmManager.setAlarmClock() alarm. Do not add a second trigger (polling service,
 * WorkManager, UI ticker): Android 12+ lets only the alarm's own broadcast start the Azaan audio service
 * from the background, so any other trigger that wins the race makes the Azaan silent.
 */
object AzaanAlarmScheduler {

    const val TRACKER_DELAY_MINUTES = 30
    const val EXTRA_PRAYER_NAME = "extra_prayer_name"
    const val EXTRA_TRIGGER_AT = "extra_trigger_at"

    private const val AZAAN_BASE_REQUEST_CODE = 100
    private const val TRACKER_BASE_REQUEST_CODE = 200

    // An alarm that became due this recently is re-armed for "now", not pushed to tomorrow.
    private const val JUST_DUE_MILLIS = 60_000L

    // How late an alarm may still arrive, e.g. because the phone was off. Later than this it is skipped.
    const val AZAAN_MAX_LATE_MILLIS = 15 * 60_000L
    private const val TRACKER_MAX_LATE_MILLIS = 12 * 60 * 60_000L

    fun scheduleAllPrayerAlarms(context: Context) {
        val repo = AppPreferencesRepository(context)
        val settings = repo.settingsFlow.value
        if (settings.isExemptMode) {
            cancelAllPrayerAlarms(context)
            return
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val now = System.currentTimeMillis()
        for (prayer in PrayerName.ORDERED) {
            val time = settings.prayerTimes[prayer.displayName] ?: continue
            for (isTracker in listOf(false, true)) {
                val delayMinutes = if (isTracker) TRACKER_DELAY_MINUTES else 0
                val lastFired = repo.getLastFiredMillis(prayer.displayName, isTracker)
                val armed = repo.getArmedMillis(prayer.displayName, isTracker)
                val triggerAt = armed.takeIf { isStillWaiting(now, it, isTracker, lastFired) }
                    ?: nextTriggerMillis(now, time, delayMinutes, lastFired)
                    ?: continue
                repo.setArmedMillis(prayer.displayName, isTracker, triggerAt)
                setAlarm(context, alarmManager, triggerAt, alarmPendingIntent(context, prayer, isTracker, triggerAt))
            }
        }
    }

    /** True for an alarm whose azaan time has come but that has not arrived yet; it must not move to tomorrow. */
    private fun isStillWaiting(nowMillis: Long, armedMillis: Long, isTracker: Boolean, lastFiredMillis: Long): Boolean {
        val azaanAt = if (isTracker) armedMillis - TRACKER_DELAY_MINUTES * 60_000L else armedMillis
        val maxLate = if (isTracker) TRACKER_MAX_LATE_MILLIS else AZAAN_MAX_LATE_MILLIS
        return armedMillis != lastFiredMillis && azaanAt <= nowMillis && armedMillis > nowMillis - maxLate
    }

    /**
     * Next moment that is [delayMinutes] after [time] ("HH:mm") and has not fired yet. Starts from yesterday
     * because the check-in for a late Isha (e.g. 23:45) falls after midnight.
     */
    fun nextTriggerMillis(nowMillis: Long, time: String, delayMinutes: Int, lastFiredMillis: Long): Long? {
        val parts = time.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..59 } ?: return null

        for (dayOffset in -1..2) {
            val triggerAt = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MINUTE, delayMinutes)
            }.timeInMillis
            if (triggerAt > nowMillis - JUST_DUE_MILLIS && triggerAt != lastFiredMillis) return triggerAt
        }
        return null
    }

    /**
     * Called by the receivers when an alarm arrives. Records it, arms the next day's alarm, and returns
     * whether the caller should notify the user (false for duplicates and in Exempt Mode).
     */
    fun onAlarmFired(context: Context, prayerName: String, isTracker: Boolean, triggerAtMillis: Long): Boolean {
        val repo = AppPreferencesRepository(context)
        val shouldNotify = !repo.settingsFlow.value.isExemptMode &&
            triggerAtMillis > 0L &&
            triggerAtMillis != repo.getLastFiredMillis(prayerName, isTracker)
        if (shouldNotify) repo.setLastFiredMillis(prayerName, isTracker, triggerAtMillis)
        scheduleAllPrayerAlarms(context)
        return shouldNotify
    }

    fun cancelAllPrayerAlarms(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val repo = AppPreferencesRepository(context)
        for (prayer in PrayerName.ORDERED) {
            repo.setArmedMillis(prayer.displayName, isTracker = false, 0L)
            repo.setArmedMillis(prayer.displayName, isTracker = true, 0L)
            alarmManager?.cancel(alarmPendingIntent(context, prayer, isTracker = false))
            alarmManager?.cancel(alarmPendingIntent(context, prayer, isTracker = true))
            // Its buttons do nothing in Exempt Mode, so do not leave a check-in on screen.
            notificationManager?.cancel(PrayerTrackingReceiver.NOTIFICATION_BASE_ID + prayer.ordinal)
        }
    }

    private fun alarmPendingIntent(
        context: Context,
        prayer: PrayerName,
        isTracker: Boolean,
        triggerAtMillis: Long = 0L
    ): PendingIntent {
        // Component, action, data and request code match earlier app versions so an update replaces old alarms.
        val intent = if (isTracker) {
            Intent(context, PrayerTrackingReceiver::class.java)
                .setAction(PrayerTrackingReceiver.ACTION_SHOW_TRACKING)
                .setData(Uri.parse("salahreminder://alarm/tracker/${prayer.displayName}"))
        } else {
            Intent(context, AzaanAlarmReceiver::class.java)
                .setAction(AzaanAlarmReceiver.ACTION_PRAYER_AZAAN)
                .setData(Uri.parse("salahreminder://alarm/azaan/${prayer.displayName}"))
        }
        intent.putExtra(EXTRA_PRAYER_NAME, prayer.displayName)
        intent.putExtra(EXTRA_TRIGGER_AT, triggerAtMillis)
        val baseCode = if (isTracker) TRACKER_BASE_REQUEST_CODE else AZAAN_BASE_REQUEST_CODE
        return PendingIntent.getBroadcast(
            context,
            baseCode + prayer.ordinal,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun setAlarm(
        context: Context,
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            // Only possible on Android 12/12L after the user revokes the permission; the Azaan tab asks for it back.
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            return
        }
        val showApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, showApp), pendingIntent)
    }
}
