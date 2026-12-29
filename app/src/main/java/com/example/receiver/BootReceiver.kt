package com.example.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.alarm.AzaanAlarmScheduler

/**
 * Re-arms every alarm after events that clear or shift them.
 * shortcut: no Azaan between a reboot and the first unlock, because settings are encrypted until then;
 * move the prayer times to device-protected storage if that matters.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)
        }
    }
}
