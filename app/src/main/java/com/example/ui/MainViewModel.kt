package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.alarm.AzaanAlarmScheduler
import com.example.audio.AzaanAudioPlayer
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SalahStatus
import com.example.data.model.SunniAzaanList
import com.example.data.repository.AppPreferencesRepository
import com.example.data.repository.UserSettings
import com.example.receiver.AzaanAlarmReceiver
import com.example.receiver.PrayerTrackingReceiver
import com.example.sensor.CompassSensorManager
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

data class NextPrayerInfo(
    val prayerName: String = "Fajr",
    val formattedTime: String = "05:15 AM",
    val countdownText: String = "0h 0m left",
    val remainingMinutes: Long = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AppPreferencesRepository(application)
    val compassSensorManager = CompassSensorManager(application)
    val audioPlayer = AzaanAudioPlayer(application)

    val userSettings: StateFlow<UserSettings> = repository.settingsFlow

    private val _currentMinuteTimestamp = MutableStateFlow(System.currentTimeMillis())

    private var clockJob: Job? = null

    val nextPrayerInfo: StateFlow<NextPrayerInfo> = combine(
        userSettings,
        _currentMinuteTimestamp
    ) { settings, _ ->
        calculateNextPrayer(settings)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        calculateNextPrayer(repository.settingsFlow.value)
    )

    init {
        startClockTicker()
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(application)
    }

    private fun startClockTicker() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            var lastDayKey = AppPreferencesRepository.getTodayKey()
            while (isActive) {
                _currentMinuteTimestamp.value = System.currentTimeMillis()

                // A new day needs its own Exempt entries when Exempt Mode is on
                val dayKey = AppPreferencesRepository.getTodayKey()
                if (dayKey != lastDayKey) {
                    lastDayKey = dayKey
                    repository.refreshFromDisk()
                }

                delay(1000L)
            }
        }
    }

    fun testAzaanAlarm(prayerName: String) {
        val context = getApplication<Application>()
        // Trigger test Azaan notification & audio only — does NOT schedule a real 30m tracker job or alter database
        AzaanAlarmReceiver.triggerAzaanNow(context, prayerName, isTest = true)
    }

    fun testTrackerNotification(prayerName: String) {
        val context = getApplication<Application>()
        // Trigger test Tracker notification with isTest = true so tapping On Time / Late/Qaza never modifies real stats
        PrayerTrackingReceiver.showVibrationOnlyTrackingNotification(context, prayerName, isTest = true)
    }

    private fun calculateNextPrayer(settings: UserSettings): NextPrayerInfo {
        val now = Calendar.getInstance()
        val currentMinutesOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

        var selectedPrayer: String? = null
        var selectedMinutesOfDay: Int? = null

        val orderedPrayers = listOf(
            PrayerName.FAJR.displayName,
            PrayerName.DHUHR.displayName,
            PrayerName.ASR.displayName,
            PrayerName.MAGHRIB.displayName,
            PrayerName.ISHA.displayName
        )

        for (prayer in orderedPrayers) {
            val timeStr = settings.prayerTimes[prayer] ?: continue
            val parts = timeStr.split(":")
            if (parts.size == 2) {
                val h = parts[0].toIntOrNull() ?: 0
                val m = parts[1].toIntOrNull() ?: 0
                val prayerMinutesOfDay = h * 60 + m
                if (prayerMinutesOfDay > currentMinutesOfDay) {
                    selectedPrayer = prayer
                    selectedMinutesOfDay = prayerMinutesOfDay
                    break
                }
            }
        }

        // If all prayers today have passed, Fajr tomorrow is next
        val isTomorrow = selectedPrayer == null
        val nextPrayer = selectedPrayer ?: PrayerName.FAJR.displayName
        val fajrTime = settings.prayerTimes[PrayerName.FAJR.displayName] ?: "05:15"
        val fajrParts = fajrTime.split(":")
        val fajrMinutes = (fajrParts.getOrNull(0)?.toIntOrNull() ?: 5) * 60 + (fajrParts.getOrNull(1)?.toIntOrNull() ?: 15)

        val targetMinutesOfDay = selectedMinutesOfDay ?: (fajrMinutes + 24 * 60)
        val diffMinutes = if (isTomorrow) {
            (24 * 60 - currentMinutesOfDay) + fajrMinutes
        } else {
            targetMinutesOfDay - currentMinutesOfDay
        }

        val hours = diffMinutes / 60
        val mins = diffMinutes % 60
        val rawTime = settings.prayerTimes[nextPrayer] ?: "05:15"
        val formattedTime = PrayerTimeUtils.formatDisplayTime(rawTime, settings.use24HourFormat)

        return NextPrayerInfo(
            prayerName = nextPrayer,
            formattedTime = formattedTime,
            countdownText = "${hours}h ${mins}m left",
            remainingMinutes = diffMinutes.toLong()
        )
    }

    // Onboarding & Preferences methods
    fun completeOnboarding() = repository.completeOnboarding()
    fun setLanguage(lang: String) = repository.setLanguage(lang)
    fun setThemeMode(mode: AppThemeMode) = repository.setThemeMode(mode)
    fun setTimeFormat(use24Hour: Boolean) {
        repository.setTimeFormat(use24Hour)
        _currentMinuteTimestamp.value = System.currentTimeMillis()
    }
    fun setLocation(lat: Double, lng: Double) = repository.setLocation(lat, lng)
    fun toggleExemptMode(enabled: Boolean) = repository.toggleExemptMode(enabled)
    fun setSelectedAzaan(title: String) = repository.setSelectedAzaan(title)
    fun updatePrayerTime(prayer: String, hour: Int, minute: Int) {
        repository.updatePrayerTime(prayer, hour, minute)
        _currentMinuteTimestamp.value = System.currentTimeMillis()
    }
    fun setPrayerStatus(dateKey: String, prayer: String, status: SalahStatus) = repository.setPrayerStatus(dateKey, prayer, status)

    // Azaan Audio Preview
    fun toggleAzaanPreview(azaanTitle: String) {
        if ((audioPlayer.isPlaying.value || audioPlayer.isBuffering.value) &&
            audioPlayer.currentPlayingTitle.value == azaanTitle
        ) {
            audioPlayer.stop()
        } else {
            val item = SunniAzaanList.findByTitle(azaanTitle)
            audioPlayer.playAzaan(item)
        }
    }

    // Backup & Restore
    fun exportBackupJson(): String = repository.exportBackupJson()
    fun importBackupJson(jsonString: String): Boolean = repository.importBackupJson(jsonString)

    override fun onCleared() {
        super.onCleared()
        clockJob?.cancel()
        compassSensorManager.stopListening()
        audioPlayer.release()
    }
}
