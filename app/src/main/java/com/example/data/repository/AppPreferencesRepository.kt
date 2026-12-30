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

    /** Time each azaan / tracker alarm is set for, kept so an alarm the phone missed can still be recognised. */
    fun getArmedMillis(prayerName: String, isTracker: Boolean): Long =
        prefs.getLong(armedKey(prayerName, isTracker), 0L)

    fun setArmedMillis(prayerName: String, isTracker: Boolean, triggerAtMillis: Long) {
        if (getArmedMillis(prayerName, isTracker) == triggerAtMillis) return
        prefs.edit().putLong(armedKey(prayerName, isTracker), triggerAtMillis).commit()
    }

    private fun armedKey(prayerName: String, isTracker: Boolean): String =
        (if (isTracker) KEY_ARMED_TRACKER_PREFIX else KEY_ARMED_AZAAN_PREFIX) + prayerName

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
        // The old time no longer counts as missed. A check-in for an azaan already heard today stays.
        setArmedMillis(prayerName, isTracker = false, 0L)
        val now = Calendar.getInstance()
        if (hour * 60 + minute > now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)) {
            setArmedMillis(prayerName, isTracker = true, 0L)
        }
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
        json.put("selectedAzaan", current.selectedAzaan)
        if (current.userLat != null) json.put("userLat", current.userLat)
        if (current.userLng != null) json.put("userLng", current.userLng)

        json.put("prayerTimes", JSONObject(current.prayerTimes))
        json.put("salahLogs", salahLogsToJson(current.salahLogs))

        return json.toString(2)
    }

    /**
     * Restores a backup and returns the number of logged days in it, or null (and changes nothing) if the text is
     * not one of our backups. Logs are merged, so days recorded after the backup was made are never lost.
     * Exempt Mode is not restored: an old backup must not silence today's alarms.
     */
    fun importBackupJson(jsonString: String): Int? {
        val root = try { JSONObject(jsonString) } catch (_: Exception) { return null }
        val backupLogs = parseSalahLogs(root.optJSONObject("salahLogs") ?: return null)
        val backupTimes = parsePrayerTimes(root.optJSONObject("prayerTimes") ?: return null)

        val current = sharedSettingsFlow.value
        val logs = current.salahLogs.mapValuesTo(mutableMapOf()) { it.value.toMutableMap() }
        for ((dateKey, backupDay) in backupLogs) {
            val day = logs.getOrPut(dateKey) { mutableMapOf() }
            for ((prayer, status) in backupDay) {
                if (status != SalahStatus.EXEMPT.name || prayer !in day) day[prayer] = status
            }
        }

        val editor = prefs.edit()
            .putString(KEY_SALAH_LOGS, salahLogsToJson(logs).toString())
            .putString(KEY_PRAYER_TIMES, JSONObject(current.prayerTimes + backupTimes).toString())
        if (root.has("language")) editor.putString(KEY_LANGUAGE, root.optString("language"))
        if (root.has("themeMode")) editor.putString(KEY_THEME_MODE, root.optString("themeMode"))
        if (root.has("use24HourFormat")) editor.putBoolean(KEY_USE_24_HOUR, root.optBoolean("use24HourFormat"))
        if (root.has("selectedAzaan")) editor.putString(KEY_SELECTED_AZAAN, root.optString("selectedAzaan"))
        val lat = root.optDouble("userLat")
        val lng = root.optDouble("userLng")
        if (!lat.isNaN() && !lng.isNaN()) {
            editor.putFloat(KEY_USER_LAT, lat.toFloat()).putFloat(KEY_USER_LNG, lng.toFloat())
        }
        for (prayer in backupTimes.keys.filter { backupTimes[it] != current.prayerTimes[it] }) {
            editor.remove(armedKey(prayer, isTracker = false)).remove(armedKey(prayer, isTracker = true))
        }
        if (!editor.commit()) return null

        sharedSettingsFlow.value = loadSettingsFromPrefs(prefs)
        com.example.alarm.AzaanAlarmScheduler.scheduleAllPrayerAlarms(appContext)
        return backupLogs.size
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
        private const val KEY_ARMED_AZAAN_PREFIX = "armed_azaan_"
        private const val KEY_ARMED_TRACKER_PREFIX = "armed_tracker_"
        private val DATE_KEY_FORMAT = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val TIME_FORMAT = Regex("([01]\\d|2[0-3]):[0-5]\\d")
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
            prefs.edit().putString(KEY_SALAH_LOGS, salahLogsToJson(logs).toString()).commit()
        }

        private fun salahLogsToJson(logs: Map<String, Map<String, String>>): JSONObject {
            val root = JSONObject()
            for ((dateKey, dayMap) in logs) {
                if (dayMap.isNotEmpty()) root.put(dateKey, JSONObject(dayMap))
            }
            return root
        }

        /** Skips anything that is not "yyyy-MM-dd" -> prayer -> known status, and keeps the rest. */
        private fun parseSalahLogs(root: JSONObject): MutableMap<String, MutableMap<String, String>> {
            val logs = mutableMapOf<String, MutableMap<String, String>>()
            for (dateKey in root.keys()) {
                val dayObj = root.optJSONObject(dateKey) ?: continue
                if (!DATE_KEY_FORMAT.matches(dateKey)) continue
                val dayMap = mutableMapOf<String, String>()
                for (prayer in dayObj.keys()) {
                    val status = SalahStatus.fromValue(dayObj.optString(prayer))
                    if (status != SalahStatus.BLANK) dayMap[prayer] = status.name
                }
                if (dayMap.isNotEmpty()) logs[dateKey] = dayMap
            }
            return logs
        }

        private fun parsePrayerTimes(root: JSONObject): Map<String, String> =
            com.example.data.model.PrayerName.ORDERED.map { it.displayName }
                .associateWith { root.optString(it) }
                .filterValues { TIME_FORMAT.matches(it) }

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

            fun storedJson(key: String): JSONObject? = prefs.getString(key, null)?.let {
                try { JSONObject(it) } catch (_: Exception) { null }
            }
            val prayerTimes = PrayerTimeUtils.defaultPrayerTimes +
                storedJson(KEY_PRAYER_TIMES)?.let(::parsePrayerTimes).orEmpty()

            // Prayers are never pre-filled: only those logged from a notification or by the user are here
            val salahLogs = storedJson(KEY_SALAH_LOGS)?.let(::parseSalahLogs) ?: mutableMapOf()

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
