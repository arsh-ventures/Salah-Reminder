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
import com.example.data.repository.AppPreferencesRepository
import com.example.service.AzaanPlaybackService

class AzaanAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return

        // Handle instant Silence action from notification button or notification swipe-dismiss (deleteIntent)
        if (intent.action == ACTION_SILENCE_AZAAN) {
            AzaanPlaybackService.stopPlaybackNow(context)
            return
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SalahReminder:AzaanReceiverWakeLock"
        )?.apply {
            setReferenceCounted(false)
            acquire(12_000L) // Automatically releases after 12s after AzaanPlaybackService acquires its own WakeLock
        }

        try {
            val prayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: "Prayer"
            val repo = AppPreferencesRepository(context)
            val settings = repo.settingsFlow.value
            val prayerTimeStr = settings.prayerTimes[prayerName] ?: "05:15"

            // Delegate to the unified coordinator which validates the prayer time window,
            // atomically claims the Azaan, plays audio, records the exact +30m tracker timestamp,
            // and schedules the 30-min tracker + tomorrow's alarms
            AzaanAlarmScheduler.onAzaanTimeReached(
                context = context,
                prayerName = prayerName,
                configuredTimeOverride = prayerTimeStr,
                enforceTimeWindow = true
            )
        } catch (_: Exception) {
            if (wakeLock?.isHeld == true) {
                try {
                    wakeLock.release()
                } catch (_: Exception) {}
            }
        }
    }

    companion object {
        const val ACTION_PRAYER_AZAAN = "com.example.action.PRAYER_AZAAN"
        const val ACTION_SILENCE_AZAAN = "com.example.action.SILENCE_AZAAN"
        const val EXTRA_PRAYER_NAME = "extra_prayer_name"
        const val EXTRA_REQUEST_CODE = "extra_request_code"

        fun triggerAzaanNow(context: Context, prayerName: String, isTest: Boolean = false) {
            buzzAlarmVibration(context)
            AzaanPlaybackService.startServiceOrInProcessPlayback(context, prayerName, isTest)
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
