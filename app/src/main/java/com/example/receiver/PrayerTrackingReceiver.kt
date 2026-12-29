package com.example.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.model.PrayerName
import com.example.data.model.SalahStatus
import com.example.data.repository.AppPreferencesRepository
import kotlin.math.abs

class PrayerTrackingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SalahReminder:TrackerReceiverWakeLock"
        )?.apply {
            setReferenceCounted(false)
            acquire(10_000L)
        }

        try {
            val repo = AppPreferencesRepository(context)
            val settings = repo.settingsFlow.value

            when (intent.action) {
                ACTION_SHOW_TRACKING -> {
                    val prayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: "Asr"
                    val prayerTimeStr = settings.prayerTimes[prayerName] ?: "15:45"
                    AzaanAlarmScheduler.onTrackerTimeReached(
                        context = context,
                        prayerName = prayerName,
                        configuredTimeOverride = prayerTimeStr,
                        enforceTimeWindow = true
                    )
                }

                ACTION_DISMISS_TEST_TRACKING -> {
                    // Strictly for Settings "Test Salah Tracker" buttons:
                    // Dismisses the test notification ONLY and NEVER touches the real database
                    val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    if (notifId != 0) {
                        notificationManager?.cancel(notifId)
                    }
                }

                ACTION_RECORD_STATUS -> {
                    val prayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: return
                    val statusStr = intent.getStringExtra(EXTRA_STATUS) ?: return
                    val notifId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
                    val isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)

                    // Only record in the real database if this is NOT a Settings test notification
                    // and the user has not paused tracking in Exempt Mode
                    if (!isTest && !settings.isExemptMode) {
                        val status = SalahStatus.fromValue(statusStr)
                        val todayKey = AppPreferencesRepository.getTodayKey()
                        repo.setPrayerStatus(todayKey, prayerName, status)
                    }

                    // Dismiss notification
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    if (notifId != 0) {
                        notificationManager?.cancel(notifId)
                    }
                }
            }
        } finally {
            if (wakeLock?.isHeld == true) {
                try {
                    wakeLock.release()
                } catch (_: Exception) {}
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "salah_reminder_tracking_vibrate_v4"
        const val NOTIFICATION_BASE_ID = 3000

        const val ACTION_SHOW_TRACKING = "com.example.action.SHOW_PRAYER_TRACKING"
        const val ACTION_RECORD_STATUS = "com.example.action.RECORD_PRAYER_STATUS"
        const val ACTION_DISMISS_TEST_TRACKING = "com.example.action.DISMISS_TEST_TRACKING"

        const val EXTRA_PRAYER_NAME = "extra_prayer_name"
        const val EXTRA_REQUEST_CODE = "extra_request_code"
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_IS_TEST = "extra_is_test"

        fun showVibrationOnlyTrackingNotification(
            context: Context,
            prayerName: String,
            isTest: Boolean = false
        ) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val prayerIdx = PrayerName.fromString(prayerName)?.ordinal ?: abs(prayerName.hashCode() % 50)
            val notifId = if (isTest) {
                NOTIFICATION_BASE_ID + 900 + prayerIdx
            } else {
                NOTIFICATION_BASE_ID + prayerIdx
            }

            createVibrationOnlyChannel(notificationManager)
            vibrateDevice(context)

            val buttonAction = if (isTest) ACTION_DISMISS_TEST_TRACKING else ACTION_RECORD_STATUS

            // On Time action intent
            val onTimeIntent = Intent(context, PrayerTrackingReceiver::class.java).apply {
                action = buttonAction
                putExtra(EXTRA_PRAYER_NAME, prayerName)
                putExtra(EXTRA_STATUS, SalahStatus.ON_TIME.name)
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
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
                putExtra(EXTRA_IS_TEST, isTest)
            }
            val lateQazaPendingIntent = PendingIntent.getBroadcast(
                context,
                notifId * 10 + 2,
                lateQazaIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Tap content intent -> opens app
            val contentIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = if (isTest) "$prayerName Prayer Tracker (Test)" else "$prayerName Prayer Tracker"
            val body = if (isTest) {
                "Have you offered $prayerName prayer? (Test only — does not affect real tracker)"
            } else {
                "Have you offered $prayerName prayer?"
            }

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setVibrate(longArrayOf(0, 400, 180, 400, 180, 400))
                .setSound(null) // Strictly vibration only (no sound)
                .setAutoCancel(true)
                .setContentIntent(contentPendingIntent)
                .addAction(0, "On Time", onTimePendingIntent)
                .addAction(0, "Late/Qaza", lateQazaPendingIntent)
                .build()

            notificationManager.notify(notifId, notification)
        }

        private fun createVibrationOnlyChannel(manager: NotificationManager) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Prayer Tracking Check-In (Vibrate Only)",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Silent vibration notification asking if prayer was offered 30 minutes after Azaan"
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
