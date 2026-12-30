package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SunniAzaanList
import com.example.data.repository.AppPreferencesRepository
import com.example.data.repository.UserSettings
import com.example.receiver.AzaanAlarmReceiver
import com.example.ui.i18n.AppLocalization
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.fill
import kotlin.math.abs

class AzaanPlaybackService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    private var focusRequest: AudioFocusRequest? = null
    private val alarmAudio = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_ALARM)
        .build()
    private var serviceWakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentPrayerName: String = "Prayer"
    private var currentIsTest: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_SILENCE) {
            stopAzaan(keepCompletedNotification = false)
            return START_NOT_STICKY
        }

        currentPrayerName = intent.getStringExtra(EXTRA_PRAYER_NAME) ?: "Prayer"
        currentIsTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)

        activeInstance = this

        acquireWakeLock()
        ensureAudibleAlarmStream(this)
        setupMediaSession()

        val notification = buildAzaanNotification(this, currentPrayerName, currentIsTest)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            try {
                startForeground(NOTIFICATION_ID, notification)
            } catch (_: Exception) {}
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, notification)

        startPlayback()

        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        try {
            if (serviceWakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                serviceWakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SalahReminder:AzaanPlaybackWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                    acquire(8 * 60 * 1000L) // the longest bundled Azaan is just under 6 minutes
                }
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (serviceWakeLock?.isHeld == true) {
                serviceWakeLock?.release()
            }
        } catch (_: Exception) {}
        serviceWakeLock = null
    }

    /**
     * The volume keys mute the Azaan. They arrive here as key presses, so headphones (wired or Bluetooth), a
     * headset button, or Android changing a volume on its own cannot stop it.
     */
    private fun setupMediaSession() {
        try {
            mediaSession?.release()
            mediaSession = MediaSession(this, "SalahReminderAzaanPlayback").apply {
                // Android delivers volume keys only to a session that has a callback, even an empty one
                setCallback(object : MediaSession.Callback() {}, mainHandler)
                setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 1, 1) {
                    override fun onAdjustVolume(direction: Int) {
                        // 0 is the key being released
                        if (direction != 0) stopAzaan(keepCompletedNotification = true)
                    }
                })
                setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                        .build()
                )
                isActive = true
            }
        } catch (e: Exception) {
            Log.e("AzaanPlaybackService", "Volume keys cannot mute the Azaan", e)
        }
    }

    /** Pauses music and videos while the Azaan plays. The Azaan plays even if Android refuses. */
    private fun requestAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(alarmAudio)
                .build()
                .also { am.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    /** Ringing or in a call. Some apps leave "communication" mode on, so that one also needs a live microphone. */
    private fun isInCall(): Boolean {
        val am = audioManager ?: return false
        return when (am.mode) {
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL -> true
            AudioManager.MODE_IN_COMMUNICATION -> am.activeRecordingConfigurations.isNotEmpty()
            else -> false
        }
    }

    private val callWatcher = object : Runnable {
        override fun run() {
            if (isInCall() || isPhoneSilenced(this@AzaanPlaybackService)) stopAzaan(keepCompletedNotification = true) else mainHandler.postDelayed(this, 500L)
        }
    }

    private fun startPlayback() {
        mainHandler.removeCallbacks(callWatcher)
        callWatcher.run()
        if (activeInstance !== this) return // in a call or on vibrate/mute: only the notification stays

        requestAudioFocus()
        val selectedAzaan = AppPreferencesRepository(this).settingsFlow.value.selectedAzaan
        playBundledAzaan(SunniAzaanList.findByTitle(selectedAzaan).rawResId, canRetry = true)
    }

    private fun playBundledAzaan(rawResId: Int, canRetry: Boolean) {
        fun onFailure() {
            if (canRetry) {
                playBundledAzaan(R.raw.azaan_fallback, canRetry = false)
            } else {
                stopAzaan(keepCompletedNotification = true)
            }
        }

        releasePlayer()
        val mp = MediaPlayer()
        mediaPlayer = mp
        try {
            mp.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(alarmAudio)
            resources.openRawResourceFd(rawResId).use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { stopAzaan(keepCompletedNotification = true) }
            mp.setOnErrorListener { _, _, _ ->
                onFailure()
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            onFailure()
        }
    }

    private fun releasePlayer() {
        // release() is valid in every player state and also stops the sound
        mediaPlayer?.release()
        mediaPlayer = null
    }

    fun stopAzaan(keepCompletedNotification: Boolean = false) {
        val prayerToNotify = currentPrayerName
        val isTestSnapshot = currentIsTest

        mainHandler.removeCallbacks(callWatcher)
        releasePlayer()
        abandonAudioFocus()
        val phoneSilenced = isPhoneSilenced(this)
        if (!phoneSilenced) cancelDeviceVibration(this) // else the buzz is all the user gets

        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null

        releaseWakeLock()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(NOTIFICATION_ID)

        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}

        // If audio completed naturally (or was muted with volume button) and is not a test notification,
        // leave a normal dismissible Azaan reminder notification in the shade so the user always sees it.
        // A test on a silenced phone needs it too, or it would look broken.
        if (keepCompletedNotification && (!isTestSnapshot || phoneSilenced)) {
            postCompletedAzaanReminderNotification(this, prayerToNotify)
        }

        stopSelf()
        if (activeInstance === this) {
            activeInstance = null
        }
    }

    override fun onDestroy() {
        stopAzaan(keepCompletedNotification = false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "salah_reminder_azaan_channel_v5"
        const val NOTIFICATION_ID = 2001
        const val COMPLETED_NOTIFICATION_BASE_ID = 2100

        const val ACTION_START_AZAAN = "com.example.action.START_AZAAN"
        const val ACTION_SILENCE = "com.example.action.SILENCE_AZAAN"

        const val EXTRA_PRAYER_NAME = "extra_prayer_name"
        const val EXTRA_IS_TEST = "extra_is_test"

        @Volatile
        private var activeInstance: AzaanPlaybackService? = null

        fun isPlayingNow(): Boolean = activeInstance != null

        /**
         * Vibrate or mute, chosen by the user. Do Not Disturb also reports "silent", but must not stop Fajr. The
         * stored mode is the user's own choice, except in "alarms only" and "total silence", which overwrite it.
         */
        private fun isPhoneSilenced(context: Context): Boolean {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            return when (am.ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> false
                AudioManager.RINGER_MODE_VIBRATE -> true
                else -> when (nm?.currentInterruptionFilter) {
                    NotificationManager.INTERRUPTION_FILTER_ALARMS, NotificationManager.INTERRUPTION_FILTER_NONE -> false
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY ->
                        Settings.Global.getInt(context.contentResolver, Settings.Global.MODE_RINGER, -1) ==
                            AudioManager.RINGER_MODE_SILENT
                    else -> true
                }
            }
        }

        fun ensureAudibleAlarmStream(context: Context) {
            try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
                val curAlarm = am.getStreamVolume(AudioManager.STREAM_ALARM)
                if (curAlarm <= 0) {
                    val maxAlarm = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                    val targetVol = (maxAlarm * 0.7f).toInt().coerceAtLeast(1)
                    am.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
                }
            } catch (_: Exception) {}
        }

        /**
         * Starts the Azaan. From the background, Android 12+ allows this only while the app handles its own
         * exact alarm (or a tap); if it is refused, the user still gets the notification.
         */
        fun start(context: Context, prayerName: String, isTest: Boolean = false) {
            val serviceIntent = Intent(context, AzaanPlaybackService::class.java).apply {
                action = ACTION_START_AZAAN
                putExtra(EXTRA_PRAYER_NAME, prayerName)
                putExtra(EXTRA_IS_TEST, isTest)
            }
            try {
                ContextCompat.startForegroundService(context, serviceIntent)
            } catch (e: Exception) {
                Log.e("AzaanPlaybackService", "Android refused to start the Azaan audio", e)
                createNotificationChannel(context)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(NOTIFICATION_ID, buildAzaanNotification(context, prayerName, isTest))
            }
        }

        /**
         * Immediately stops any active Azaan audio, vibration, foreground service, and notification.
         * Invoked when the user taps "Silence", swipes away the notification, or presses a Volume button.
         */
        fun stopPlaybackNow(context: Context) {
            activeInstance?.stopAzaan(keepCompletedNotification = false)
            cancelDeviceVibration(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)
        }

        private fun cancelDeviceVibration(context: Context) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator?.cancel()
                } else {
                    @Suppress("DEPRECATION")
                    val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    v?.cancel()
                }
            } catch (_: Exception) {}
        }

        private fun postCompletedAzaanReminderNotification(context: Context, prayerName: String) {
            createNotificationChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val repo = AppPreferencesRepository(context)
            val settings = repo.settingsFlow.value
            val strings = AppLocalization.forLanguage(settings.language)
            val prayer = strings.prayerDisplayName(prayerName)
            val prayerIdx = PrayerName.fromString(prayerName)?.ordinal ?: abs(prayerName.hashCode() % 50)
            val notifId = COMPLETED_NOTIFICATION_BASE_ID + prayerIdx

            val notification = salahNotification(context, CHANNEL_ID)
                .setContentTitle(azaanTitle(strings, prayerName, settings))
                .setContentText("${strings.azaanNow.fill("prayer" to prayer)} • ${if (isPhoneSilenced(context)) strings.phoneSilent else strings.trackerComing}")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setSilent(true)
                .build()

            nm.notify(notifId, notification)
        }

        private fun azaanTitle(strings: AppStrings, prayerName: String, settings: UserSettings): String {
            val time = PrayerTimeUtils.formatDisplayTime(
                settings.prayerTimes[prayerName] ?: "05:15",
                settings.use24HourFormat
            )
            return "${strings.azaanTitle.fill("prayer" to strings.prayerDisplayName(prayerName))} ($time)"
        }

        fun buildAzaanNotification(
            context: Context,
            prayerName: String,
            isTest: Boolean = false
        ): Notification {
            val repo = AppPreferencesRepository(context)
            val settings = repo.settingsFlow.value
            val strings = AppLocalization.forLanguage(settings.language)
            val prayer = strings.prayerDisplayName(prayerName)

            val silenceBroadcastIntent = Intent(context, AzaanAlarmReceiver::class.java).apply {
                action = AzaanAlarmReceiver.ACTION_SILENCE_AZAAN
            }
            val silencePendingIntent = PendingIntent.getBroadcast(
                context,
                1001,
                silenceBroadcastIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val deleteBroadcastIntent = Intent(context, AzaanAlarmReceiver::class.java).apply {
                action = AzaanAlarmReceiver.ACTION_SILENCE_AZAAN
            }
            val deletePendingIntent = PendingIntent.getBroadcast(
                context,
                1002,
                deleteBroadcastIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = if (isTest) {
                "${strings.azaanTitle.fill("prayer" to prayer)} (${strings.testLabel})"
            } else {
                azaanTitle(strings, prayerName, settings)
            }

            return salahNotification(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText("${strings.azaanNow.fill("prayer" to prayer)} • ${strings.muteHint}")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setDeleteIntent(deletePendingIntent)
                .setVibrate(longArrayOf(0, 500, 200, 500, 200, 600))
                .addAction(
                    android.R.drawable.ic_lock_silent_mode,
                    strings.silenceAzaan,
                    silencePendingIntent
                )
                .build()
        }

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    AppLocalization.forContext(context).tabAzaan,
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 600)
                    setSound(null, null)
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        }
    }
}
