package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.alarm.AzaanAlarmScheduler
import com.example.audio.AzaanAudioPlayer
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
    val hoursLeft: Int = 0,
    val minutesLeft: Int = 0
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
        val (prayer, minutesLeft) = PrayerTimeUtils.nextPrayer(
            settings.prayerTimes,
            nowMinutesOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        )
        return NextPrayerInfo(
            prayerName = prayer.displayName,
            hoursLeft = minutesLeft / 60,
            minutesLeft = minutesLeft % 60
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
    fun importBackupJson(jsonString: String): Int? = repository.importBackupJson(jsonString)

    override fun onCleared() {
        super.onCleared()
        clockJob?.cancel()
        compassSensorManager.stopListening()
        audioPlayer.release()
    }
}
