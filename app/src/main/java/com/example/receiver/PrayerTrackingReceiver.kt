package com.example.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SalahStatus
import com.example.data.repository.AppPreferencesRepository
import com.example.service.salahNotification
import com.example.ui.i18n.AppLocalization
import com.example.ui.i18n.fill
import java.util.Calendar
import kotlin.math.abs

class PrayerTrackingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return

        when (intent.action) {
            ACTION_SHOW_TRACKING -> {
                val prayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: return
                val triggerAt = intent.getLongExtra(AzaanAlarmScheduler.EXTRA_TRIGGER_AT, 0L)
                if (AzaanAlarmScheduler.onAlarmFired(context, prayerName, isTracker = true, triggerAt)) {
                    // The day the prayer belongs to, which is yesterday when a late Isha is asked about after midnight
                    val azaanAt = Calendar.getInstance().apply {
                        timeInMillis = triggerAt - AzaanAlarmScheduler.TRACKER_DELAY_MINUTES * 60_000L
                        val times = AppPreferencesRepository(context).settingsFlow.value.prayerTimes
                        if (PrayerTimeUtils.isIshaAfterMidnight(prayerName, times)) add(Calendar.DAY_OF_YEAR, -1)
                    }.time
                    showVibrationOnlyTrackingNotification(
                        context,
                        prayerName,
                        dateKey = AppPreferencesRepository.dateKeyOf(azaanAt)
                    )
                }
            }

            // Settings "Test Salah Tracker" buttons: dismiss only, never touch the real database
            ACTION_DISMISS_TEST_TRACKING -> dismissNotification(context, intent)

            ACTION_RECORD_STATUS -> {
                val prayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: return
                val statusStr = intent.getStringExtra(EXTRA_STATUS) ?: return
                val isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)
                val repo = AppPreferencesRepository(context)
                if (!isTest && !repo.settingsFlow.value.isExemptMode) {
                    val dateKey = intent.getStringExtra(EXTRA_DATE_KEY) ?: AppPreferencesRepository.getTodayKey()
                    repo.setPrayerStatus(dateKey, prayerName, SalahStatus.fromValue(statusStr))
                }
                dismissNotification(context, intent)
            }
        }
    }

    private fun dismissNotification(context: Context, intent: Intent) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        notificationManager?.cancel(intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0))
    }

    companion object {
        const val CHANNEL_ID = "salah_reminder_tracking_vibrate_v4"
        const val NOTIFICATION_BASE_ID = 3000

        const val ACTION_SHOW_TRACKING = "com.example.action.SHOW_PRAYER_TRACKING"
        const val ACTION_RECORD_STATUS = "com.example.action.RECORD_PRAYER_STATUS"
        const val ACTION_DISMISS_TEST_TRACKING = "com.example.action.DISMISS_TEST_TRACKING"

        const val EXTRA_PRAYER_NAME = AzaanAlarmScheduler.EXTRA_PRAYER_NAME
        const val EXTRA_DATE_KEY = "extra_date_key"
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_IS_TEST = "extra_is_test"

        fun showVibrationOnlyTrackingNotification(
            context: Context,
            prayerName: String,
            isTest: Boolean = false,
            dateKey: String = AppPreferencesRepository.getTodayKey()
        ) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val prayerIdx = PrayerName.fromString(prayerName)?.ordinal ?: abs(prayerName.hashCode() % 50)
            val notifId = if (isTest) {
                NOTIFICATION_BASE_ID + 900 + prayerIdx
            } else {
                NOTIFICATION_BASE_ID + prayerIdx
            }

            val strings = AppLocalization.forContext(context)
            createVibrationOnlyChannel(notificationManager, strings.tabTracker)
            vibrateDevice(context)

            val buttonAction = if (isTest) ACTION_DISMISS_TEST_TRACKING else ACTION_RECORD_STATUS

            // On Time action intent
            val onTimeIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
                action = buttonAction
                putExtra(EXTRA_PRAYER_NAME, prayerName)
                putExtra(EXTRA_STATUS, SalahStatus.ON_TIME.name)
                putExtra(EXTRA_DATE_KEY, dateKey)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
                putExtra(EXTRA_IS_TEST, isTest)
            }
            val onTimePendingIntent = PendingIntent.getBroadcast(
                context,
                notifId * 10 + 1,
                onTimeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Late/Qaza action intent
            val lateQazaIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
                action = buttonAction
                putExtra(EXTRA_PRAYER_NAME, prayerName)
                putExtra(EXTRA_STATUS, SalahStatus.LATE_QAZA.name)
                putExtra(EXTRA_DATE_KEY, dateKey)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
                putExtra(EXTRA_IS_TEST, isTest)
            }
            val lateQazaPendingIntent = PendingIntent.getBroadcast(
                context,
                notifId * 10 + 2,
                lateQazaIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val prayer = strings.prayerDisplayName(prayerName)
            val title = strings.trackerTitle.fill("prayer" to prayer)
            val body = strings.trackerQuestion.fill("prayer" to prayer)

            val notification = salahNotification(context, CHANNEL_ID)
                .setContentTitle(if (isTest) "$title (${strings.testLabel})" else title)
                .setContentText(if (isTest) "$body ${strings.testOnlyNote}" else body)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVibrate(longArrayOf(0, 400, 180, 400, 180, 400))
                .setSound(null) // Strictly vibration only (no sound)
                .setAutoCancel(true)
                .addAction(0, strings.statusOnTime, onTimePendingIntent)
                .addAction(0, strings.statusLateQaza, lateQazaPendingIntent)
                .build()

            notificationManager.notify(notifId, notification)
        }

        private fun createVibrationOnlyChannel(manager: NotificationManager, name: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    name,
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 180, 400, 180, 400)
                    setSound(null, null)
                }
                manager.createNotificationChannel(channel)
            }
        }

        private fun vibrateDevice(context: Context) {
            try {
                val pattern = longArrayOf(0, 400, 180, 400, 180, 400)
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    @Suppress("DEPRECATION")
                    vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1), audioAttrs)
                } else {
                    @Suppress("DEPRECATION")
                    val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        @Suppress("DEPRECATION")
                        v?.vibrate(VibrationEffect.createWaveform(pattern, -1), audioAttrs)
                    } else {
                        @Suppress("DEPRECATION")
                        v?.vibrate(pattern, -1)
                    }
                }
            } catch (_: Exception) {}
        }
    }
}
