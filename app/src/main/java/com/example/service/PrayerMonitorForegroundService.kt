package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.repository.AppPreferencesRepository
import com.example.data.repository.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Persistent Foreground Service that monitors configured prayer times and +30-minute Salah Tracker
 * windows in the background so notifications never stop firing when the app is minimized or closed.
 */
class PrayerMonitorForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null
    private var lastNotificationSummary: String = ""
    private lateinit var repository: AppPreferencesRepository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = AppPreferencesRepository(this)
        createMonitorNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_MONITOR) {
            stopMonitorService()
            return START_NOT_STICKY
        }

        repository.refreshFromDisk()
        val settings = repository.settingsFlow.value

        if (settings.isExemptMode) {
            stopMonitorService()
            return START_NOT_STICKY
        }

        val summary = computeNextPrayerSummary(settings)
        lastNotificationSummary = summary
        val notification = buildMonitorNotification(this, summary)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    MONITOR_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(MONITOR_NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            try {
                startForeground(MONITOR_NOTIFICATION_ID, notification)
            } catch (_: Exception) {}
        }

        startBackgroundTicker()

        return START_STICKY
    }

    private fun startBackgroundTicker() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            while (isActive) {
                try {
                    checkAndTriggerPrayerOrTracker()
                } catch (_: Exception) {}
                delay(5_000L) // Check every 5 seconds
            }
        }
    }

    private fun checkAndTriggerPrayerOrTracker() {
        repository.refreshFromDisk()
        val settings = repository.settingsFlow.value
        if (settings.isExemptMode) {
            stopMonitorService()
            return
        }

        AzaanAlarmScheduler.checkAndFireDueEvents(this)

        // Update quiet status notification if next prayer display changed
        val newSummary = computeNextPrayerSummary(settings)
        if (newSummary != lastNotificationSummary) {
            lastNotificationSummary = newSummary
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(MONITOR_NOTIFICATION_ID, buildMonitorNotification(this, newSummary))
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val repo = AppPreferencesRepository(this)
        val settings = repo.settingsFlow.value
        if (!settings.isExemptMode) {
            AzaanAlarmScheduler.scheduleAllPrayerAlarms(this, settings.prayerTimes, replaceWork = false)
        }
    }

    private fun stopMonitorService() {
        monitorJob?.cancel()
        monitorJob = null
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(MONITOR_NOTIFICATION_ID)
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val MONITOR_CHANNEL_ID = "salah_reminder_monitor_service_v1"
        const val MONITOR_NOTIFICATION_ID = 2005

        const val ACTION_START_MONITOR = "com.example.action.START_PRAYER_MONITOR"
        const val ACTION_STOP_MONITOR = "com.example.action.STOP_PRAYER_MONITOR"

        fun startOrUpdate(context: Context) {
            val repo = AppPreferencesRepository(context)
            if (repo.settingsFlow.value.isExemptMode) {
                stop(context)
                return
            }
            val intent = Intent(context, PrayerMonitorForegroundService::class.java).apply {
                action = ACTION_START_MONITOR
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                try {
                    context.startService(intent)
                } catch (_: Exception) {}
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, PrayerMonitorForegroundService::class.java).apply {
                action = ACTION_STOP_MONITOR
            }
            try {
                context.stopService(intent)
            } catch (_: Exception) {}
        }

        private fun computeNextPrayerSummary(settings: UserSettings): String {
            val now = Calendar.getInstance()
            val currentMinutesOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

            var nextPrayer: String? = null
            for (prayer in PrayerName.ORDERED) {
                val timeStr = settings.prayerTimes[prayer.displayName] ?: continue
                val parts = timeStr.split(":")
                if (parts.size == 2) {
                    val h = parts[0].toIntOrNull() ?: 0
                    val m = parts[1].toIntOrNull() ?: 0
                    if (h * 60 + m > currentMinutesOfDay) {
                        nextPrayer = prayer.displayName
                        break
                    }
                }
            }
            val targetPrayer = nextPrayer ?: PrayerName.FAJR.displayName
            val rawTime = settings.prayerTimes[targetPrayer] ?: "05:15"
            val formattedTime = PrayerTimeUtils.formatDisplayTime(rawTime, settings.use24HourFormat)
            return "Next Prayer: $targetPrayer at $formattedTime • Auto Azaan & Tracker Active"
        }

        private fun buildMonitorNotification(context: Context, summaryText: String): Notification {
            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val appPendingIntent = PendingIntent.getActivity(
                context,
                2005,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, MONITOR_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Salah Reminder Active")
                .setContentText(summaryText)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setShowWhen(false)
                .setSilent(true)
                .setContentIntent(appPendingIntent)
                .build()
        }

        private fun createMonitorNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    MONITOR_CHANNEL_ID,
                    "Salah Reminder Background Monitor",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps Azaan and 30-minute Salah Tracker reminders active in the background"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        }
    }
}
