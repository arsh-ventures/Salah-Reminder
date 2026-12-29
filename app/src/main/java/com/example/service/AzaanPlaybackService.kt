package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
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
    private var volumeObserver: ContentObserver? = null
    private var volumeBroadcastReceiver: BroadcastReceiver? = null
    private var serviceWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null
    private var volumePollRunnable: Runnable? = null
    private var playbackStartElapsedMs: Long = 0L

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
        playbackStartElapsedMs = android.os.SystemClock.elapsedRealtime()

        acquireWakeAndWifiLocks()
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
        setupVolumeAndButtonListeners()

        return START_NOT_STICKY
    }

    private fun acquireWakeAndWifiLocks() {
        try {
            if (serviceWakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                serviceWakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "SalahReminder:AzaanPlaybackWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 1000L)
                }
            }
        } catch (_: Exception) {}

        try {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(lockMode, "SalahReminder:AzaanWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeAndWifiLocks() {
        try {
            if (serviceWakeLock?.isHeld == true) {
                serviceWakeLock?.release()
            }
        } catch (_: Exception) {}
        serviceWakeLock = null

        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {}
        wifiLock = null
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

    private fun isPastInitialGraceWindow(): Boolean {
        return android.os.SystemClock.elapsedRealtime() - playbackStartElapsedMs > 1500L
    }

    private fun setupVolumeAndButtonListeners() {
        cleanupVolumeListeners()

        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        initialAlarmVolume = audioManager?.getStreamVolume(AudioManager.STREAM_ALARM) ?: -1
        initialRingVolume = audioManager?.getStreamVolume(AudioManager.STREAM_RING) ?: -1

        // 1. BroadcastReceiver for hardware volume button presses (VOLUME_CHANGED_ACTION)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val act = intent?.action ?: return
                if (!isPastInitialGraceWindow()) return
                if ((act == "android.media.VOLUME_CHANGED_ACTION" ||
                        act == "android.media.MASTER_VOLUME_CHANGED_ACTION" ||
                        act == "android.media.MASTER_MUTE_CHANGED_ACTION") &&
                    hasAlarmOrRingVolumeChanged()
                ) {
                    stopAzaan(keepCompletedNotification = true)
                }
            }
        }
        volumeBroadcastReceiver = receiver
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction("android.media.MASTER_VOLUME_CHANGED_ACTION")
            addAction("android.media.MASTER_MUTE_CHANGED_ACTION")
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
        } catch (_: Exception) {}

        // 2. ContentObserver on Settings.System
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                if (isPastInitialGraceWindow() && hasAlarmOrRingVolumeChanged()) {
                    stopAzaan(keepCompletedNotification = true)
                }
            }
        }
        volumeObserver = observer
        try {
            contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                observer
            )
        } catch (_: Exception) {}

        // 3. Hardware stream volume poller (catches hardware volume button presses on all Android OEMs)
        val pollRunnable = object : Runnable {
            override fun run() {
                if (!isPlayingActive) return
                if (isPastInitialGraceWindow() && hasAlarmOrRingVolumeChanged()) {
                    stopAzaan(keepCompletedNotification = true)
                    return
                }
                mainHandler.postDelayed(this, 250L)
            }
        }
        volumePollRunnable = pollRunnable
        mainHandler.postDelayed(pollRunnable, 1600L)
    }

    private fun hasAlarmOrRingVolumeChanged(): Boolean {
        val am = audioManager ?: return false
        val curAlarm = am.getStreamVolume(AudioManager.STREAM_ALARM)
        val curRing = am.getStreamVolume(AudioManager.STREAM_RING)

        return (initialAlarmVolume != -1 && curAlarm != initialAlarmVolume) ||
            (initialRingVolume != -1 && curRing != initialRingVolume)
    }

    private fun cleanupVolumeListeners() {
        volumePollRunnable?.let { mainHandler.removeCallbacks(it) }
        volumePollRunnable = null

        try {
            volumeBroadcastReceiver?.let { unregisterReceiver(it) }
        } catch (_: Exception) {}
        volumeBroadcastReceiver = null

        try {
            volumeObserver?.let { contentResolver.unregisterContentObserver(it) }
        } catch (_: Exception) {}
        volumeObserver = null
    }

    private fun startPlayback() {
        val repo = AppPreferencesRepository(this)
        val selectedAzaanTitle = repo.settingsFlow.value.selectedAzaan
        val azaanItem = SunniAzaanList.findByTitle(selectedAzaanTitle)
        if (!playBundledRawResource(azaanItem.rawResId)) {
            tryUrlsOrFallback(azaanItem.allUrls, 0)
        }
    }

    private fun playBundledRawResource(rawResId: Int): Boolean {
        return try {
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            val afd = resources.openRawResourceFd(rawResId) ?: return false
            releaseActivePlayerOnly()
            val mp = MediaPlayer()
            mediaPlayer = mp
            activeMediaPlayer = mp
            isPlayingActive = true
            mp.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(resolveAudibleAudioAttributes(this))
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setOnPreparedListener {
                isPlayingActive = true
                it.start()
            }
            mp.setOnCompletionListener {
                stopAzaan(keepCompletedNotification = true)
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAzaan(keepCompletedNotification = true)
                true
            }
            mp.prepareAsync()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun tryUrlsOrFallback(urls: List<String>, index: Int) {
        if (index >= urls.size) {
            if (!playBundledRawResource(R.raw.azaan_fallback)) {
                stopAzaan(keepCompletedNotification = true)
            }
            return
        }

        val url = urls[index]
        try {
            releaseActivePlayerOnly()
            val mp = MediaPlayer()
            mediaPlayer = mp
            activeMediaPlayer = mp
            isPlayingActive = true
            mp.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(resolveAudibleAudioAttributes(this))
            mp.setDataSource(url)

            val runnable = Runnable {
                try {
                    if (mediaPlayer == mp && !mp.isPlaying) {
                        mp.reset()
                        mp.release()
                        tryUrlsOrFallback(urls, index + 1)
                    }
                } catch (_: Exception) {
                    tryUrlsOrFallback(urls, index + 1)
                }
            }
            timeoutRunnable = runnable
            mainHandler.postDelayed(runnable, 6000L)

            mp.setOnPreparedListener { player ->
                timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                isPlayingActive = true
                player.start()
            }
            mp.setOnCompletionListener {
                stopAzaan(keepCompletedNotification = true)
            }
            mp.setOnErrorListener { player, _, _ ->
                timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                try {
                    player.reset()
                    player.release()
                } catch (_: Exception) {}
                tryUrlsOrFallback(urls, index + 1)
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            tryUrlsOrFallback(urls, index + 1)
        }
    }

    private fun releaseActivePlayerOnly() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.reset()
                it.release()
            }
        } catch (_: Exception) {}
        mediaPlayer = null
        try {
            activeMediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.reset()
                it.release()
            }
        } catch (_: Exception) {}
        activeMediaPlayer = null
    }

    fun stopAzaan(keepCompletedNotification: Boolean = false) {
        val prayerToNotify = currentPrayerName
        val isTestSnapshot = currentIsTest

        isPlayingActive = false
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null

        cleanupVolumeListeners()
        releaseActivePlayerOnly()
        cancelDeviceVibration(this)

        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null

        releaseWakeAndWifiLocks()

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

        @Volatile
        private var activeMediaPlayer: MediaPlayer? = null

        @Volatile
        private var isPlayingActive: Boolean = false

        fun isPlayingNow(): Boolean = isPlayingActive || activeInstance != null || activeMediaPlayer != null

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

        fun resolveAudibleAudioAttributes(context: Context): AudioAttributes {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val alarmVol = am?.getStreamVolume(AudioManager.STREAM_ALARM) ?: 1
            val musicVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1
            val usage = if (alarmVol > 0 || musicVol <= 0) {
                AudioAttributes.USAGE_ALARM
            } else {
                AudioAttributes.USAGE_MEDIA
            }
            return AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setUsage(usage)
                .build()
        }

        /**
         * Starts the Foreground AzaanPlaybackService, and if background service launch is restricted
         * by the device OEM, seamlessly plays the bundled Sunni Adhan MP3 in-process with a WakeLock.
         */
        fun startServiceOrInProcessPlayback(context: Context, prayerName: String, isTest: Boolean = false) {
            postImmediateAzaanNotification(context, prayerName, isTest)
            val serviceIntent = Intent(context, AzaanPlaybackService::class.java).apply {
                action = ACTION_START_AZAAN
                putExtra(EXTRA_PRAYER_NAME, prayerName)
                putExtra(EXTRA_IS_TEST, isTest)
            }
            var serviceStarted = false
            try {
                ContextCompat.startForegroundService(context, serviceIntent)
                serviceStarted = true
            } catch (_: Exception) {
                try {
                    context.startService(serviceIntent)
                    serviceStarted = true
                } catch (_: Exception) {
                    serviceStarted = false
                }
            }

            if (!serviceStarted) {
                startInProcessFallbackPlayer(context.applicationContext ?: context, prayerName, isTest)
            }
        }

        private fun startInProcessFallbackPlayer(context: Context, prayerName: String, isTest: Boolean) {
            try {
                ensureAudibleAlarmStream(context)
                val repo = AppPreferencesRepository(context)
                val azaanItem = SunniAzaanList.findByTitle(repo.settingsFlow.value.selectedAzaan)
                val afd = context.resources.openRawResourceFd(azaanItem.rawResId) ?: return
                try {
                    activeMediaPlayer?.let {
                        if (it.isPlaying) it.stop()
                        it.reset()
                        it.release()
                    }
                } catch (_: Exception) {}
                val mp = MediaPlayer()
                activeMediaPlayer = mp
                isPlayingActive = true
                mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
                mp.setAudioAttributes(resolveAudibleAudioAttributes(context))
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                mp.setOnPreparedListener {
                    isPlayingActive = true
                    it.start()
                }
                mp.setOnCompletionListener {
                    stopPlaybackNow(context)
                    if (!isTest) {
                        postCompletedAzaanReminderNotification(context, prayerName)
                    }
                }
                mp.setOnErrorListener { _, _, _ ->
                    stopPlaybackNow(context)
                    if (!isTest) {
                        postCompletedAzaanReminderNotification(context, prayerName)
                    }
                    true
                }
                mp.prepareAsync()
            } catch (_: Exception) {}
        }

        /**
         * Immediately stops any active Azaan audio, vibration, foreground service, and notification.
         * Invoked when the user taps "Silence", swipes away the notification, or presses a Volume button.
         */
        fun stopPlaybackNow(context: Context) {
            isPlayingActive = false
            try {
                activeMediaPlayer?.let {
                    if (it.isPlaying) {
                        it.stop()
                    }
                    it.reset()
                    it.release()
                }
            } catch (_: Exception) {}
            activeMediaPlayer = null

            try {
                activeInstance?.stopAzaan(keepCompletedNotification = false)
            } catch (_: Exception) {}
            activeInstance = null

            cancelDeviceVibration(context)

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIFICATION_ID)

            try {
                context.stopService(Intent(context, AzaanPlaybackService::class.java))
            } catch (_: Exception) {}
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

        fun postImmediateAzaanNotification(context: Context, prayerName: String, isTest: Boolean = false) {
            createNotificationChannel(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildAzaanNotification(context, prayerName, isTest))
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
