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
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SunniAzaanList
import com.example.data.repository.AppPreferencesRepository
import com.example.receiver.AzaanAlarmReceiver
import kotlin.math.abs

class AzaanPlaybackService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private var audioManager: AudioManager? = null
    private var serviceWakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var volumePollRunnable: Runnable? = null

    private var initialAlarmVolume: Int = -1
    private var initialRingVolume: Int = -1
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

        watchVolumeButtons()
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

    private fun setupMediaSession() {
        try {
            mediaSession?.release()
            mediaSession = MediaSession(this, "SalahReminderAzaanPlayback").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onStop() {
                        stopAzaan(keepCompletedNotification = false)
                    }

                    override fun onPause() {
                        stopAzaan(keepCompletedNotification = false)
                    }

                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                        }
                        if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN) {
                            stopAzaan(keepCompletedNotification = true)
                            return true
                        }
                        stopAzaan(keepCompletedNotification = true)
                        return true
                    }
                })

                setPlaybackToLocal(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build()
                )

                val state = PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_STOP or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE
                    )
                    .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                    .build()
                setPlaybackState(state)
                isActive = true
            }
        } catch (_: Exception) {}
    }

    /**
     * A volume button press mutes the Azaan. The starting volume is read after a short delay: when alarm audio
     * starts, Android can switch the output device (e.g. to speaker + Bluetooth) and report another volume,
     * which used to look like a button press and cut the Azaan off.
     */
    private fun watchVolumeButtons() {
        stopWatchingVolume()
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        initialAlarmVolume = -1
        initialRingVolume = -1
        val poll = object : Runnable {
            override fun run() {
                if (initialAlarmVolume == -1) {
                    initialAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                    initialRingVolume = am.getStreamVolume(AudioManager.STREAM_RING)
                } else if (hasAlarmOrRingVolumeChanged()) {
                    stopAzaan(keepCompletedNotification = true)
                    // The press only means "mute"; keeping the lower volume would make every next Azaan quieter
                    try {
                        am.setStreamVolume(AudioManager.STREAM_ALARM, initialAlarmVolume, 0)
                    } catch (_: Exception) {}
                    return
                }
                mainHandler.postDelayed(this, 250L)
            }
        }
        volumePollRunnable = poll
        mainHandler.postDelayed(poll, 1500L)
    }

    private fun hasAlarmOrRingVolumeChanged(): Boolean {
        val am = audioManager ?: return false
        val curAlarm = am.getStreamVolume(AudioManager.STREAM_ALARM)
        val curRing = am.getStreamVolume(AudioManager.STREAM_RING)

        return (initialAlarmVolume != -1 && curAlarm != initialAlarmVolume) ||
            (initialRingVolume != -1 && curRing != initialRingVolume)
    }

    private fun stopWatchingVolume() {
        volumePollRunnable?.let { mainHandler.removeCallbacks(it) }
        volumePollRunnable = null
    }

    private fun startPlayback() {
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
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
            )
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

        stopWatchingVolume()
        releasePlayer()
        cancelDeviceVibration(this)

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
        // leave a normal dismissible Azaan reminder notification in the shade so the user always sees it
        if (keepCompletedNotification && !isTestSnapshot) {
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
            val rawTime = settings.prayerTimes[prayerName] ?: "05:15"
            val formattedTime = PrayerTimeUtils.formatDisplayTime(rawTime, settings.use24HourFormat)
            val prayerIdx = PrayerName.fromString(prayerName)?.ordinal ?: abs(prayerName.hashCode() % 50)
            val notifId = COMPLETED_NOTIFICATION_BASE_ID + prayerIdx

            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val appPendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("$prayerName Azaan ($formattedTime)")
                .setContentText("It's time for $prayerName prayer • Tracker reminder will arrive 30m after Azaan")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(false)
                .setAutoCancel(true)
                .setSilent(true)
                .setContentIntent(appPendingIntent)
                .build()

            nm.notify(notifId, notification)
        }

        fun buildAzaanNotification(
            context: Context,
            prayerName: String,
            isTest: Boolean = false
        ): Notification {
            val repo = AppPreferencesRepository(context)
            val settings = repo.settingsFlow.value
            val rawTime = settings.prayerTimes[prayerName] ?: "05:15"
            val formattedTime = PrayerTimeUtils.formatDisplayTime(rawTime, settings.use24HourFormat)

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

            val appIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val appPendingIntent = PendingIntent.getActivity(
                context,
                0,
                appIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val title = if (isTest) "$prayerName Azaan (Test)" else "$prayerName Azaan ($formattedTime)"
            val subtitle = if (isTest) {
                "Test Azaan playing • Tap Silence, swipe away, or press Volume button"
            } else {
                "It's time for $prayerName prayer • Tap Silence or press Volume to mute"
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(false)
                .setAutoCancel(false)
                .setDeleteIntent(deletePendingIntent)
                .setVibrate(longArrayOf(0, 500, 200, 500, 200, 600))
                .setContentIntent(appPendingIntent)
                .addAction(
                    android.R.drawable.ic_lock_silent_mode,
                    "Silence",
                    silencePendingIntent
                )
                .build()
        }

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Salah Reminder Azaan Alarm",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "High priority heads-up notification and audio playback for daily manual Azan times"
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
