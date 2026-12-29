package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.alarm.AzaanAlarmScheduler
import com.example.service.AzaanPlaybackService

class AzaanAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return

        // Handle instant Silence action from notification button or notification swipe-dismiss (deleteIntent)
        if (intent.action == ACTION_SILENCE_AZAAN) {
            AzaanPlaybackService.stopPlaybackNow(context)
            return
        }

        val prayerName = intent.getStringExtra(AzaanAlarmScheduler.EXTRA_PRAYER_NAME) ?: return
        val triggerAt = intent.getLongExtra(AzaanAlarmScheduler.EXTRA_TRIGGER_AT, 0L)
        val shouldPlay = AzaanAlarmScheduler.onAlarmFired(context, prayerName, isTracker = false, triggerAt)
        if (shouldPlay && System.currentTimeMillis() - triggerAt <= MAX_LATE_MILLIS) {
            // Keeps the CPU awake until AzaanPlaybackService takes its own wake lock
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SalahReminder:AzaanReceiverWakeLock")
                ?.acquire(12_000L)
            triggerAzaanNow(context, prayerName)
        }
    }

    companion object {
        const val ACTION_PRAYER_AZAAN = "com.example.action.PRAYER_AZAAN"
        const val ACTION_SILENCE_AZAAN = "com.example.action.SILENCE_AZAAN"

        // A phone that delays the alarm more than this should not play a stale Azaan.
        private const val MAX_LATE_MILLIS = 15 * 60_000L

        fun triggerAzaanNow(context: Context, prayerName: String, isTest: Boolean = false) {
            buzzAlarmVibration(context)
            AzaanPlaybackService.start(context, prayerName, isTest)
        }

        private fun buzzAlarmVibration(context: Context) {
            try {
                val pattern = longArrayOf(0, 500, 200, 500, 200, 600)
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
