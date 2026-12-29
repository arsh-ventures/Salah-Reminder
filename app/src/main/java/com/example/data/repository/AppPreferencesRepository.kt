package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SalahStatus
import com.example.data.model.SunniAzaanList
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class UserSettings(
    val isOnboarded: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val language: String = "English",
    val use24HourFormat: Boolean = false,
    val isExemptMode: Boolean = false,
    val selectedAzaan: String = SunniAzaanList.azaans.first().title,
    val userLat: Double? = null,
    val userLng: Double? = null,
    val prayerTimes: Map<String, String> = PrayerTimeUtils.defaultPrayerTimes,
    val salahLogs: Map<String, Map<String, String>> = emptyMap()
)

class AppPreferencesRepository(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        ensureSharedFlowInitialized(prefs)
    }

    val settingsFlow: StateFlow<UserSettings>
        get() = sharedSettingsFlow.asStateFlow()

    fun refreshFromDisk() {
        val loaded = loadSettingsFromPrefs(prefs)
        if (sharedSettingsFlow.value != loaded) {
            sharedSettingsFlow.value = loaded
        }
    }

    /** Trigger time of the last Azaan / tracker alarm that arrived, so the same one is never repeated. */
    fun getLastFiredMillis(prayerName: String, isTracker: Boolean): Long =
        prefs.getLong(lastFiredKey(prayerName, isTracker), 0L)

    fun setLastFiredMillis(prayerName: String, isTracker: Boolean, triggerAtMillis: Long) {
        prefs.edit().putLong(lastFiredKey(prayerName, isTracker), triggerAtMillis).commit()
    }

    private fun lastFiredKey(prayerName: String, isTracker: Boolean): String =
        (if (isTracker) KEY_LAST_FIRED_TRACKER_PREFIX else KEY_LAST_FIRED_AZAAN_PREFIX) + prayerName

    fun completeOnboarding() {
        prefs.edit().putBoolean(KEY_IS_ONBOARDED, true).commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(isOnboarded = true)
        com.example.alarm.AzaanAlarmScheduler.scheduleAllPrayerAlarms(appContext)
    }

    fun setLanguage(lang: String) {
        prefs.edit().putString(KEY_LANGUAGE, lang).commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(language = lang)
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(themeMode = mode)
    }

    fun setTimeFormat(use24Hour: Boolean) {
        prefs.edit().putBoolean(KEY_USE_24_HOUR, use24Hour).commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(use24HourFormat = use24Hour)
    }

    fun setLocation(lat: Double, lng: Double) {
        prefs.edit()
            .putFloat(KEY_USER_LAT, lat.toFloat())
            .putFloat(KEY_USER_LNG, lng.toFloat())
            .commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(userLat = lat, userLng = lng)
    }

    /**
     * When Exempt Mode (Pause Tracking for Sister's Cycle) is toggled:
     * - If enabled (true): marks today's unlogged prayers as EXEMPT, pauses notifications, and marks every
     *   following day EXEMPT until resumed. Prayers already logged today keep their status.
     * - If disabled (false): removes EXEMPT status from Today's prayers so they return to "Choose",
     *   and resumes background Azaan & Salah Tracker scheduling.
     */
    fun toggleExemptMode(enabled: Boolean) {
        // Saves any exempt days that passed while the app was closed, before the mode changes
        refreshFromDisk()

        val editor = prefs.edit().putBoolean(KEY_IS_EXEMPT_MODE, enabled)
        if (enabled) {
            if (!sharedSettingsFlow.value.isExemptMode) editor.putString(KEY_EXEMPT_SINCE, getTodayKey())
        } else {
            editor.remove(KEY_EXEMPT_SINCE)
        }
        editor.commit()

        if (!enabled) {
            val todayKey = getTodayKey()
            val logs = sharedSettingsFlow.value.salahLogs.toMutableMap()
            val today = logs[todayKey].orEmpty().filterValues { it != SalahStatus.EXEMPT.name }
            if (today.isEmpty()) logs.remove(todayKey) else logs[todayKey] = today
            saveSalahLogsInternal(prefs, logs)
        }
        refreshFromDisk()

        if (enabled) {
            com.example.service.AzaanPlaybackService.stopPlaybackNow(appContext)
            com.example.alarm.AzaanAlarmScheduler.cancelAllPrayerAlarms(appContext)
        } else {
            com.example.alarm.AzaanAlarmScheduler.scheduleAllPrayerAlarms(appContext)
        }
    }

    fun setSelectedAzaan(title: String) {
        prefs.edit().putString(KEY_SELECTED_AZAAN, title).commit()
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(selectedAzaan = title)
    }

    fun updatePrayerTime(prayerName: String, hour: Int, minute: Int) {
        val formatted = String.format(Locale.US, "%02d:%02d", hour, minute)
        val newTimes = sharedSettingsFlow.value.prayerTimes.toMutableMap()
        newTimes[prayerName] = formatted
        val json = JSONObject(newTimes as Map<*, *>).toString()

        prefs.edit().putString(KEY_PRAYER_TIMES, json).commit()

        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(prayerTimes = newTimes)
        com.example.alarm.AzaanAlarmScheduler.scheduleAllPrayerAlarms(appContext)
    }

    fun setPrayerStatus(dateKey: String, prayerName: String, status: SalahStatus) {
        val currentLogs = sharedSettingsFlow.value.salahLogs.toMutableMap()
        val dayMap = currentLogs[dateKey]?.toMutableMap() ?: mutableMapOf()

        if (status == SalahStatus.BLANK) {
            dayMap.remove(prayerName)
        } else {
            dayMap[prayerName] = status.name
        }

        if (dayMap.isEmpty()) {
            currentLogs.remove(dateKey)
        } else {
            currentLogs[dateKey] = dayMap
        }

        saveSalahLogsInternal(prefs, currentLogs)
        sharedSettingsFlow.value = sharedSettingsFlow.value.copy(salahLogs = currentLogs)
    }

    fun exportBackupJson(): String {
        val current = sharedSettingsFlow.value
        val json = JSONObject()
        json.put("language", current.language)
        json.put("themeMode", current.themeMode.name)
        json.put("use24HourFormat", current.use24HourFormat)
        json.put("isExemptMode", current.isExemptMode)
        json.put("selectedAzaan", current.selectedAzaan)
        if (current.userLat != null) json.put("userLat", current.userLat)
        if (current.userLng != null) json.put("userLng", current.userLng)

        val pTimesObj = JSONObject()
        for ((k, v) in current.prayerTimes) {
            pTimesObj.put(k, v)
        }
        json.put("prayerTimes", pTimesObj)

        val logsObj = JSONObject()
        for ((dateKey, dayMap) in current.salahLogs) {
            val dayObj = JSONObject()
            for ((p, s) in dayMap) {
                dayObj.put(p, s)
            }
            logsObj.put(dateKey, dayObj)
        }
        json.put("salahLogs", logsObj)

        return json.toString(2)
    }

    fun importBackupJson(jsonString: String): Boolean {
        return try {
            val root = JSONObject(jsonString)
            val editor = prefs.edit()

            if (root.has("language")) {
                val lang = root.getString("language")
                editor.putString(KEY_LANGUAGE, lang)
            }
            if (root.has("themeMode")) {
                val tm = root.getString("themeMode")
                editor.putString(KEY_THEME_MODE, tm)
            }
            if (root.has("use24HourFormat")) {
                editor.putBoolean(KEY_USE_24_HOUR, root.getBoolean("use24HourFormat"))
            }
            if (root.has("isExemptMode")) {
                editor.putBoolean(KEY_IS_EXEMPT_MODE, root.getBoolean("isExemptMode"))
                editor.remove(KEY_EXEMPT_SINCE)
            }
            if (root.has("selectedAzaan")) {
                editor.putString(KEY_SELECTED_AZAAN, root.getString("selectedAzaan"))
            }
            if (root.has("userLat") && root.has("userLng")) {
                editor.putFloat(KEY_USER_LAT, root.getDouble("userLat").toFloat())
                editor.putFloat(KEY_USER_LNG, root.getDouble("userLng").toFloat())
            }
            if (root.has("prayerTimes")) {
                editor.putString(KEY_PRAYER_TIMES, root.getJSONObject("prayerTimes").toString())
            }
            if (root.has("salahLogs")) {
                editor.putString(KEY_SALAH_LOGS, root.getJSONObject("salahLogs").toString())
            }

            editor.commit()
            val reloaded = loadSettingsFromPrefs(prefs)
            sharedSettingsFlow.value = reloaded
            com.example.alarm.AzaanAlarmScheduler.scheduleAllPrayerAlarms(appContext)
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val PREFS_NAME = "simple_azaan_prefs"
        private const val KEY_IS_ONBOARDED = "is_onboarded"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_USE_24_HOUR = "use_24_hour"
        private const val KEY_IS_EXEMPT_MODE = "is_exempt_mode"
        private const val KEY_SELECTED_AZAAN = "selected_azaan"
        private const val KEY_USER_LAT = "user_lat"
        private const val KEY_USER_LNG = "user_lng"
        private const val KEY_PRAYER_TIMES = "prayer_times"
        private const val KEY_SALAH_LOGS = "salah_logs"
        private const val KEY_CHOOSE_DEFAULT_MIGRATED_V4 = "choose_default_migrated_v4"
        private const val KEY_ONBOARDING_4STEP_MIGRATED_V1 = "onboarding_4step_migrated_v1"
        private const val KEY_ONBOARDING_CENTERED_MIGRATED_V2 = "onboarding_centered_migrated_v2"
        private const val KEY_EXEMPT_SINCE = "exempt_since"
        private const val KEY_LAST_FIRED_AZAAN_PREFIX = "last_fired_azaan_"
        private const val KEY_LAST_FIRED_TRACKER_PREFIX = "last_fired_tracker_"
        private val INIT_LOCK = Any()

        private val sharedSettingsFlow = MutableStateFlow(UserSettings())
        private var registeredPrefsInstance: SharedPreferences? = null

        // Strong reference to prevent WeakHashMap garbage collection in SharedPreferences
        private val sharedPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPrefs, key ->
            if (key == KEY_SALAH_LOGS || key == KEY_IS_EXEMPT_MODE || key == KEY_PRAYER_TIMES ||
                key == KEY_USE_24_HOUR || key == KEY_LANGUAGE || key == KEY_THEME_MODE ||
                key == KEY_IS_ONBOARDED || key == KEY_SELECTED_AZAAN
            ) {
                sharedSettingsFlow.value = loadSettingsFromPrefs(sharedPrefs)
            }
        }

        private fun ensureSharedFlowInitialized(prefs: SharedPreferences) {
            synchronized(INIT_LOCK) {
                if (registeredPrefsInstance !== prefs) {
                    registeredPrefsInstance?.unregisterOnSharedPreferenceChangeListener(sharedPrefListener)
                    prefs.registerOnSharedPreferenceChangeListener(sharedPrefListener)
                    registeredPrefsInstance = prefs
                }
                sharedSettingsFlow.value = loadSettingsFromPrefs(prefs)
            }
        }

        private fun saveSalahLogsInternal(prefs: SharedPreferences, logs: Map<String, Map<String, String>>) {
            val root = JSONObject()
            for ((dateKey, dayMap) in logs) {
                if (dayMap.isEmpty()) continue
                val dayObj = JSONObject()
                for ((pKey, status) in dayMap) {
                    dayObj.put(pKey, status)
                }
                root.put(dateKey, dayObj)
            }
            prefs.edit().putString(KEY_SALAH_LOGS, root.toString()).commit()
        }

        private fun loadSettingsFromPrefs(prefs: SharedPreferences): UserSettings {
            // One-time migration on device install/update to wipe any legacy pre-populated "ON_TIME" defaults
            // so that all unlogged prayers start with "Choose" (SalahStatus.BLANK) by default.
            if (!prefs.getBoolean(KEY_CHOOSE_DEFAULT_MIGRATED_V4, false)) {
                prefs.edit()
                    .remove(KEY_SALAH_LOGS)
                    .putBoolean(KEY_CHOOSE_DEFAULT_MIGRATED_V4, true)
                    .commit()
            }

            // One-time migration so users upgrading from an earlier build see the centered 4-step onboarding experience
            if (!prefs.getBoolean(KEY_ONBOARDING_4STEP_MIGRATED_V1, false) ||
                !prefs.getBoolean(KEY_ONBOARDING_CENTERED_MIGRATED_V2, false)
            ) {
                prefs.edit()
                    .putBoolean(KEY_IS_ONBOARDED, false)
                    .putBoolean(KEY_ONBOARDING_4STEP_MIGRATED_V1, true)
                    .putBoolean(KEY_ONBOARDING_CENTERED_MIGRATED_V2, true)
                    .commit()
            }

            val isOnboarded = prefs.getBoolean(KEY_IS_ONBOARDED, false)
            val themeModeStr = prefs.getString(KEY_THEME_MODE, AppThemeMode.LIGHT.name)
            val themeMode = try {
                AppThemeMode.valueOf(themeModeStr ?: AppThemeMode.LIGHT.name)
            } catch (_: Exception) {
                AppThemeMode.LIGHT
            }
            val language = prefs.getString(KEY_LANGUAGE, "English") ?: "English"
            val use24HourFormat = prefs.getBoolean(KEY_USE_24_HOUR, false)
            val isExemptMode = prefs.getBoolean(KEY_IS_EXEMPT_MODE, false)
            val selectedAzaan = prefs.getString(KEY_SELECTED_AZAAN, SunniAzaanList.azaans.first().title)
                ?: SunniAzaanList.azaans.first().title

            val userLat = if (prefs.contains(KEY_USER_LAT)) prefs.getFloat(KEY_USER_LAT, 0f).toDouble() else null
            val userLng = if (prefs.contains(KEY_USER_LNG)) prefs.getFloat(KEY_USER_LNG, 0f).toDouble() else null

            val prayerTimes = mutableMapOf<String, String>()
            prayerTimes.putAll(PrayerTimeUtils.defaultPrayerTimes)
            val prayerTimesJson = prefs.getString(KEY_PRAYER_TIMES, null)
            if (!prayerTimesJson.isNullOrBlank()) {
                try {
                    val json = JSONObject(prayerTimesJson)
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        prayerTimes[k] = json.getString(k)
                    }
                } catch (_: Exception) {}
            }

            // By default, prayers are NOT pre-filled — only prayers logged via notification or user edit exist in salahLogs.
            val salahLogs = mutableMapOf<String, MutableMap<String, String>>()
            val salahLogsJson = prefs.getString(KEY_SALAH_LOGS, null)
            if (!salahLogsJson.isNullOrBlank()) {
                try {
                    val root = JSONObject(salahLogsJson)
                    val dateKeys = root.keys()
                    while (dateKeys.hasNext()) {
                        val dateKey = dateKeys.next()
                        val dayObj = root.getJSONObject(dateKey)
                        val dayMap = mutableMapOf<String, String>()
                        val pKeys = dayObj.keys()
                        while (pKeys.hasNext()) {
                            val pKey = pKeys.next()
                            val rawStatus = dayObj.getString(pKey)
                            val parsed = SalahStatus.fromValue(rawStatus)
                            if (parsed == SalahStatus.ON_TIME ||
                                parsed == SalahStatus.LATE_QAZA ||
                                parsed == SalahStatus.EXEMPT
                            ) {
                                dayMap[pKey] = parsed.name
                            }
                        }
                        if (dayMap.isNotEmpty()) {
                            salahLogs[dateKey] = dayMap
                        }
                    }
                } catch (_: Exception) {}
            }

            if (isExemptMode) {
                val sinceKey = prefs.getString(KEY_EXEMPT_SINCE, null)
                    ?: getTodayKey().also { prefs.edit().putString(KEY_EXEMPT_SINCE, it).commit() }
                if (markExemptDays(salahLogs, sinceKey)) saveSalahLogsInternal(prefs, salahLogs)
            }

            return UserSettings(
                isOnboarded = isOnboarded,
                themeMode = themeMode,
                language = language,
                use24HourFormat = use24HourFormat,
                isExemptMode = isExemptMode,
                selectedAzaan = selectedAzaan,
                userLat = userLat,
                userLng = userLng,
                prayerTimes = prayerTimes,
                salahLogs = salahLogs
            )
        }

        /** Marks every unlogged prayer from [sinceKey] to today as EXEMPT. Returns true if anything changed. */
        private fun markExemptDays(
            logs: MutableMap<String, MutableMap<String, String>>,
            sinceKey: String
        ): Boolean {
            val todayKey = getTodayKey()
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val day = Calendar.getInstance()
            // A clock moved back can leave a start date in the future; today still counts then
            val start = sinceKey.takeIf { it < todayKey }?.let { runCatching { sdf.parse(it) }.getOrNull() }
            if (start != null) day.time = start

            var changed = false
            while (true) {
                val dayKey = sdf.format(day.time)
                val dayMap = logs.getOrPut(dayKey) { mutableMapOf() }
                for (prayer in com.example.data.model.PrayerName.ORDERED) {
                    if (prayer.displayName !in dayMap) {
                        dayMap[prayer.displayName] = SalahStatus.EXEMPT.name
                        changed = true
                    }
                }
                if (dayKey >= todayKey) return changed
                day.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        fun getTodayKey(): String = dateKeyOf(Date())

        fun dateKeyOf(date: Date): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)

        fun formatDateKey(year: Int, month: Int, day: Int): String {
            return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
        }
    }
}
