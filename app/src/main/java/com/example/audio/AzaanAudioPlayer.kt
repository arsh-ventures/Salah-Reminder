package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.RawRes
import com.example.R
import com.example.data.model.SunniAzaan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AzaanAudioPlayer(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _currentPlayingTitle = MutableStateFlow<String?>(null)
    val currentPlayingTitle: StateFlow<String?> = _currentPlayingTitle.asStateFlow()

    fun playAzaan(azaan: SunniAzaan, onComplete: () -> Unit = {}) {
        stop()
        _isBuffering.value = true
        _currentPlayingTitle.value = azaan.title

        // Play the authentic bundled PrayTimes.org Sunni MP3 resource first for instant, glitch-free playback;
        // fall back to network streaming from praytimes.org/audio/sunni/ only if raw resource open fails.
        if (!playBundledRawAzaan(azaan.title, azaan.rawResId, onComplete)) {
            tryUrlsOrFallback(azaan.title, azaan.allUrls, 0, onComplete)
        }
    }

    private fun playBundledRawAzaan(
        title: String,
        @RawRes rawResId: Int,
        onComplete: () -> Unit
    ): Boolean {
        return try {
            val afd = context.resources.openRawResourceFd(rawResId) ?: return false
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()

            mp.setOnPreparedListener { player ->
                _isBuffering.value = false
                _isPlaying.value = true
                _currentPlayingTitle.value = title
                player.start()
            }
            mp.setOnCompletionListener {
                stop()
                onComplete()
            }
            mp.setOnErrorListener { player, _, _ ->
                try {
                    player.reset()
                    player.release()
                } catch (_: Exception) {}
                stop()
                true
            }
            mp.prepareAsync()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun tryUrlsOrFallback(
        title: String,
        urls: List<String>,
        index: Int,
        onComplete: () -> Unit
    ) {
        if (index >= urls.size) {
            playBundledRawAzaan(title, R.raw.azaan_fallback, onComplete)
            return
        }

        val url = urls[index]
        try {
            val mp = MediaPlayer()
            mediaPlayer = mp
            mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            mp.setDataSource(url)

            val runnable = Runnable {
                if (_isBuffering.value && !_isPlaying.value) {
                    try {
                        mp.reset()
                        mp.release()
                    } catch (_: Exception) {}
                    tryUrlsOrFallback(title, urls, index + 1, onComplete)
                }
            }
            timeoutRunnable = runnable
            mainHandler.postDelayed(runnable, 6000L)

            mp.setOnPreparedListener { player ->
                timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                _isBuffering.value = false
                _isPlaying.value = true
                _currentPlayingTitle.value = title
                player.start()
            }
            mp.setOnCompletionListener {
                stop()
                onComplete()
            }
            mp.setOnErrorListener { player, _, _ ->
                timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                try {
                    player.reset()
                    player.release()
                } catch (_: Exception) {}
                tryUrlsOrFallback(title, urls, index + 1, onComplete)
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            tryUrlsOrFallback(title, urls, index + 1, onComplete)
        }
    }

    fun stop() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        try {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.stop()
                }
                it.reset()
                it.release()
            }
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
            _isBuffering.value = false
            _isPlaying.value = false
            _currentPlayingTitle.value = null
        }
    }

    fun release() {
        stop()
    }
}
