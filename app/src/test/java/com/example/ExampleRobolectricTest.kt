package com.example

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SalahStatus
import com.example.data.model.SunniAzaanList
import com.example.data.repository.AppPreferencesRepository
import com.example.receiver.AzaanAlarmReceiver
import com.example.receiver.PrayerTrackingReceiver
import com.example.sensor.CompassSensorManager
import com.example.service.AzaanPlaybackService
import com.example.ui.i18n.AppLocalization
import com.example.ui.screens.calculateSalahCounts
import com.example.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun `read string from context matches Salah Reminder`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Salah Reminder", appName)
    }

    @Test
    fun `default settings are English 12h format and Light theme`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AppPreferencesRepository(context)
        val defaults = repo.settingsFlow.value
        assertEquals("English", defaults.language)
        assertFalse(defaults.use24HourFormat)
        assertEquals(AppThemeMode.LIGHT, defaults.themeMode)
    }

    @Test
    fun `qibla bearing and shortestAngleDelta work accurately across 360 degree boundary`() {
        val bearing = CompassSensorManager.calculateQiblaBearing(24.5247, 39.5692)
        assertTrue("Bearing should point south towards Makkah", bearing in 170.0f..180.0f)

        // Turning from 358° to 2° should be +4° (not -356°)
        val delta = CompassSensorManager.shortestAngleDelta(358f, 2f)
        assertEquals(4.0f, delta, 0.01f)

        // Turning from 2° to 358° should be -4° (not +356°)
        val reverseDelta = CompassSensorManager.shortestAngleDelta(2f, 358f)
        assertEquals(-4.0f, reverseDelta, 0.01f)
    }

    @Test
    fun `formatDisplayTime works accurately for 12h and 24h`() {
        val time12 = PrayerTimeUtils.formatDisplayTime("18:20", is24Hour = false)
        assertEquals("06:20 PM", time12)

        val time24 = PrayerTimeUtils.formatDisplayTime("18:20", is24Hour = true)
        assertEquals("18:20", time24)

        val morning12 = PrayerTimeUtils.formatDisplayTime("05:15", is24Hour = false)
        assertEquals("05:15 AM", morning12)
    }

    @Test
    fun `salah counts ignores blank and exempt and records only on time and late qaza`() {
        val mockLogs = mapOf(
            AppPreferencesRepository.getTodayKey() to mapOf(
                "Fajr" to SalahStatus.ON_TIME.name,
                "Dhuhr" to SalahStatus.ON_TIME.name,
                "Asr" to SalahStatus.LATE_QAZA.name,
                "Maghrib" to SalahStatus.BLANK.name,
                "Isha" to ""
            )
        )

        val counts = calculateSalahCounts(mockLogs, "Daily")
        assertEquals(2, counts.onTime)
        assertEquals(1, counts.lateQaza)
    }

    @Test
    fun `prayers are Choose by default and turn Exempt when paused for sister cycle`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AppPreferencesRepository(context)

        val todayKey = AppPreferencesRepository.getTodayKey()
        // By default, today's prayers are unlogged and display "Choose"
        assertNull(repo.settingsFlow.value.salahLogs[todayKey]?.get(PrayerName.FAJR.displayName))
        val defaultStatus = SalahStatus.fromValue(repo.settingsFlow.value.salahLogs[todayKey]?.get(PrayerName.FAJR.displayName))
        assertEquals(SalahStatus.BLANK, defaultStatus)
        assertEquals("Choose", defaultStatus.label)
        assertEquals("Choose", AppLocalization.forLanguage("English").statusDisplayName(defaultStatus))

        // Turn on exempt mode (paused for sister cycle) -> Today's prayers become EXEMPT ("Exempt")
        repo.toggleExemptMode(true)
        val pausedStatusStr = repo.settingsFlow.value.salahLogs[todayKey]?.get(PrayerName.FAJR.displayName)
        assertEquals(SalahStatus.EXEMPT.name, pausedStatusStr)
        val pausedStatus = SalahStatus.fromValue(pausedStatusStr)
        assertEquals(SalahStatus.EXEMPT, pausedStatus)
        assertEquals("Exempt", pausedStatus.label)
        assertEquals("Exempt", AppLocalization.forLanguage("English").statusDisplayName(pausedStatus))

        // Turn off exempt mode (resume tracking) -> EXEMPT prayers revert back to BLANK ("Choose")
        repo.toggleExemptMode(false)
        assertNull(repo.settingsFlow.value.salahLogs[todayKey]?.get(PrayerName.FAJR.displayName))
        assertEquals(SalahStatus.BLANK, SalahStatus.fromValue(repo.settingsFlow.value.salahLogs[todayKey]?.get(PrayerName.FAJR.displayName)))
    }

    @Test
    fun `backup JSON exports and imports correctly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AppPreferencesRepository(context)

        repo.setLanguage("العربية (Arabic)")
        repo.setTimeFormat(true)
        repo.updatePrayerTime("Fajr", 5, 30)

        val exportedJson = repo.exportBackupJson()
        assertTrue(exportedJson.contains("العربية (Arabic)"))
        assertTrue(exportedJson.contains("05:30"))

        assertEquals(0, repo.importBackupJson(exportedJson))
    }

    @Test
    fun `a full year of logs and all prayer times survive a new phone`() {
        val repo = AppPreferencesRepository(context)
        val times = mapOf("Fajr" to "04:55", "Dhuhr" to "13:10", "Asr" to "16:40", "Maghrib" to "19:05", "Isha" to "00:15")
        times.forEach { (prayer, time) -> repo.updatePrayerTime(prayer, time.take(2).toInt(), time.takeLast(2).toInt()) }
        val statuses = listOf(SalahStatus.ON_TIME, SalahStatus.LATE_QAZA, SalahStatus.EXEMPT)
        val year = (1..365).associate { day ->
            dayKey(-day) to PrayerName.ORDERED.associate { it.displayName to statuses[(day + it.ordinal) % 3].name }
        }
        val prefs = context.getSharedPreferences("simple_azaan_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("salah_logs", org.json.JSONObject(year).toString()).commit()
        repo.refreshFromDisk()
        val backup = repo.exportBackupJson()

        // New phone: empty app, one prayer already logged there
        prefs.edit().clear().commit()
        val newPhone = AppPreferencesRepository(context)
        newPhone.setPrayerStatus(dayKey(0), "Fajr", SalahStatus.ON_TIME)

        // Files that are not our backup change nothing
        for (bad in listOf("", "hello", "[]", "{}", """{"salahLogs":{}}""", backup.dropLast(200))) {
            assertNull(newPhone.importBackupJson(bad))
        }
        assertEquals(PrayerTimeUtils.defaultPrayerTimes, newPhone.settingsFlow.value.prayerTimes)

        assertEquals(365, newPhone.importBackupJson(backup))
        val restored = AppPreferencesRepository(context).settingsFlow.value // read again from disk
        assertEquals(times, restored.prayerTimes)
        assertEquals(year + (dayKey(0) to mapOf("Fajr" to SalahStatus.ON_TIME.name)), restored.salahLogs)
        val armedMinutes = alarms.map { shadowOf(it.operation).savedIntent to it.triggerAtMs }
            .filter { it.first.dataString!!.contains("/azaan/") }
            .associate { it.first.getStringExtra(AzaanAlarmScheduler.EXTRA_PRAYER_NAME) to
                SimpleDateFormat("HH:mm", Locale.US).format(it.second) }
        assertEquals(times, armedMinutes)
    }

    @Test
    fun `a backup from the first app version restores but does not switch on Exempt Mode`() {
        val repo = AppPreferencesRepository(context)
        val old = """{"language":"English","themeMode":"DARK","use24HourFormat":true,"isExemptMode":true,
            "selectedAzaan":"Adhan Makkah","prayerTimes":{"Fajr":"05:00","Dhuhr":"nonsense"},
            "salahLogs":{"2026-01-02":{"Fajr":"ON_TIME","Asr":"Late/Qaza"},"bad key":{"Fajr":"ON_TIME"}}}"""
        assertEquals(1, repo.importBackupJson(old))
        val settings = repo.settingsFlow.value
        assertFalse(settings.isExemptMode)
        assertEquals("05:00", settings.prayerTimes["Fajr"])
        assertEquals("12:30", settings.prayerTimes["Dhuhr"])
        assertEquals(mapOf("2026-01-02" to mapOf("Fajr" to "ON_TIME", "Asr" to "LATE_QAZA")), settings.salahLogs)
        assertEquals(10, alarms.size)
    }

    @Test
    fun `importing never replaces a real entry with Exempt`() {
        val repo = AppPreferencesRepository(context)
        repo.setPrayerStatus("2026-01-02", "Fajr", SalahStatus.LATE_QAZA)
        repo.importBackupJson("""{"prayerTimes":{},"salahLogs":{"2026-01-02":{"Fajr":"EXEMPT","Asr":"EXEMPT"}}}""")
        assertEquals(mapOf("Fajr" to "LATE_QAZA", "Asr" to "EXEMPT"), repo.settingsFlow.value.salahLogs["2026-01-02"])
    }

    @Test
    fun `language localization returns translated Arabic strings and RTL layout`() {
        val arabicStrings = AppLocalization.forLanguage("العربية (Arabic)")
        assertEquals(LayoutDirection.Rtl, arabicStrings.layoutDirection)
        assertEquals("الأذان", arabicStrings.tabAzaan)
        assertEquals("الفجر", arabicStrings.prayerDisplayName("Fajr"))
    }

    @Test
    fun `every language in the list has its own texts`() {
        val english = AppLocalization.forLanguage("English")
        assertEquals(27, AppLocalization.languageNames.size)
        val all = AppLocalization.languageNames.associateWith { AppLocalization.forLanguage(it) }
        assertEquals(27, all.values.map { it.localeTag }.toSet().size)
        for ((name, strings) in all - "English") {
            assertFalse(name, strings.trackerQuestion == english.trackerQuestion)
            assertFalse(name, strings.welcomeBody == english.welcomeBody)
            assertFalse(name, strings.backupRestored == english.backupRestored)
            assertTrue(name, strings.trackerQuestion.contains("{prayer}"))
        }
        val rtl = all.filterValues { it.layoutDirection == LayoutDirection.Rtl }.values.map { it.localeTag }
        assertEquals(5, rtl.size) // Arabic, Urdu, Persian, Pashto, Kurdish
    }

    @Test
    fun `sunni azaan list contains all 17 PrayTimes Sunni reciters with valid bundled MP3s`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(17, SunniAzaanList.azaans.size)
        assertEquals(R.raw.adhan_makkah, SunniAzaanList.findByTitle("Adhan Makkah").rawResId)
        assertEquals(SunniAzaanList.azaans.first(), SunniAzaanList.findByTitle("unknown"))

        // Verify every single one of the 17 Sunni Adhan MP3s is bundled in res/raw and opens with non-zero length
        for (azaan in SunniAzaanList.azaans) {
            val afd = context.resources.openRawResourceFd(azaan.rawResId)
            assertTrue("Bundled MP3 for ${azaan.title} must be > 50KB", afd.length > 50_000L)
            afd.close()
        }
    }

    @Test
    fun `test tracker notification actions do not modify real database whereas real tracker actions do`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AppPreferencesRepository(context)
        val todayKey = AppPreferencesRepository.getTodayKey()

        // Ensure Dhuhr starts unlogged ("Choose")
        assertNull(repo.settingsFlow.value.salahLogs[todayKey]?.get("Dhuhr"))

        val receiver = com.example.receiver.PrayerTrackingReceiver()

        // 1. Trigger a TEST notification action (isTest = true) -> should NOT write to database
        val testIntent = android.content.Intent(context, com.example.receiver.PrayerTrackingReceiver::class.java).apply {
            action = com.example.receiver.PrayerTrackingReceiver.ACTION_RECORD_STATUS
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_PRAYER_NAME, "Dhuhr")
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_STATUS, SalahStatus.ON_TIME.name)
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_NOTIFICATION_ID, 2999)
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_IS_TEST, true)
        }
        receiver.onReceive(context, testIntent)

        // Verify database is untouched
        val repoAfterTest = AppPreferencesRepository(context)
        assertNull(repoAfterTest.settingsFlow.value.salahLogs[todayKey]?.get("Dhuhr"))

        // 2. Trigger a REAL notification action (isTest = false) -> SHOULD write to database
        val realIntent = android.content.Intent(context, com.example.receiver.PrayerTrackingReceiver::class.java).apply {
            action = com.example.receiver.PrayerTrackingReceiver.ACTION_RECORD_STATUS
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_PRAYER_NAME, "Dhuhr")
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_STATUS, SalahStatus.ON_TIME.name)
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_NOTIFICATION_ID, 2002)
            putExtra(com.example.receiver.PrayerTrackingReceiver.EXTRA_IS_TEST, false)
        }
        receiver.onReceive(context, realIntent)

        val repoAfterReal = AppPreferencesRepository(context)
        assertEquals(SalahStatus.ON_TIME.name, repoAfterReal.settingsFlow.value.salahLogs[todayKey]?.get("Dhuhr"))
    }

    @Test
    fun `exempt days are completely excluded from Daily Weekly Monthly and Yearly calculations`() {
        val todayCal = java.util.Calendar.getInstance()
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val todayKey = sdf.format(todayCal.time)

        val yesterdayCal = (todayCal.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayKey = sdf.format(yesterdayCal.time)

        val mockLogs = mapOf(
            todayKey to mapOf(
                "Fajr" to SalahStatus.EXEMPT.name,
                "Dhuhr" to SalahStatus.EXEMPT.name,
                "Asr" to SalahStatus.EXEMPT.name,
                "Maghrib" to SalahStatus.EXEMPT.name,
                "Isha" to SalahStatus.EXEMPT.name
            ),
            yesterdayKey to mapOf(
                "Fajr" to SalahStatus.ON_TIME.name,
                "Dhuhr" to SalahStatus.ON_TIME.name,
                "Asr" to SalahStatus.ON_TIME.name,
                "Maghrib" to SalahStatus.LATE_QAZA.name,
                "Isha" to SalahStatus.BLANK.name
            )
        )

        // Daily on an Exempt day should have 0 counted prayers (not lowering rate)
        val dailyCounts = calculateSalahCounts(mockLogs, "Daily")
        assertEquals(0, dailyCounts.onTime)
        assertEquals(0, dailyCounts.lateQaza)

        // Weekly should include yesterday's 3 On Time and 1 Late/Qaza, and completely ignore today's 5 Exempt prayers
        val weeklyCounts = calculateSalahCounts(mockLogs, "Weekly")
        assertEquals(3, weeklyCounts.onTime)
        assertEquals(1, weeklyCounts.lateQaza)

        // Yearly should also include yesterday's 3 On Time and 1 Late/Qaza and ignore Exempt
        val yearlyCounts = calculateSalahCounts(mockLogs, "Yearly")
        assertEquals(3, yearlyCounts.onTime)
        assertEquals(1, yearlyCounts.lateQaza)
    }

    @Test
    fun `silence broadcast action cleanly stops active AzaanPlaybackService`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = com.example.receiver.AzaanAlarmReceiver()
        val silenceIntent = android.content.Intent(context, com.example.receiver.AzaanAlarmReceiver::class.java).apply {
            action = com.example.receiver.AzaanAlarmReceiver.ACTION_SILENCE_AZAAN
        }
        receiver.onReceive(context, silenceIntent)
        assertFalse(com.example.service.AzaanPlaybackService.isPlayingNow())
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val alarms
        get() = shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).scheduledAlarms
    private val notifications
        get() = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications

    private fun millis(date: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(date)!!.time

    private fun dayKey(daysFromToday: Int): String = AppPreferencesRepository.dateKeyOf(
        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, daysFromToday) }.time
    )

    private fun alarmIntent(receiver: Class<*>, action: String, prayer: String, triggerAt: Long) =
        Intent(context, receiver).setAction(action)
            .putExtra(AzaanAlarmScheduler.EXTRA_PRAYER_NAME, prayer)
            .putExtra(AzaanAlarmScheduler.EXTRA_TRIGGER_AT, triggerAt)

    @Test
    fun `every prayer gets one azaan alarm clock and one tracker alarm clock 30 minutes later`() {
        // Exact alarms denied (possible on Android 12 only): alarms are still set, just inexact
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)
        assertEquals(10, alarms.size)
        assertTrue(alarms.all { it.alarmClockInfo == null })

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(context) // replaces the alarms, does not add more

        val byUri = alarms.associate { shadowOf(it.operation).savedIntent.dataString to it }
        assertEquals(10, alarms.size)
        assertTrue(alarms.all { it.alarmClockInfo != null })
        for (prayer in PrayerName.ORDERED) {
            val azaanAt = byUri.getValue("salahreminder://alarm/azaan/${prayer.displayName}").triggerAtMs
            val trackerAt = byUri.getValue("salahreminder://alarm/tracker/${prayer.displayName}").triggerAtMs
            // Between Azaan and check-in the next Azaan is already tomorrow's, so compare time of day only
            assertEquals(30 * 60_000L, Math.floorMod(trackerAt - azaanAt, 24 * 60 * 60_000L))
        }
    }

    @Test
    fun `next trigger never skips a due alarm and never repeats a fired one`() {
        fun next(now: String, time: String, delay: Int = 0, lastFired: String? = null) =
            AzaanAlarmScheduler.nextTriggerMillis(millis(now), time, delay, lastFired?.let(::millis) ?: 0L)

        // Later today, and tomorrow once the time has passed
        assertEquals(millis("2026-03-10 15:45:00"), next("2026-03-10 12:00:00", "15:45"))
        assertEquals(millis("2026-03-11 15:45:00"), next("2026-03-10 16:00:00", "15:45"))
        // Re-scheduling in the same minute, before the alarm was delivered, keeps today's alarm
        assertEquals(millis("2026-03-10 15:45:00"), next("2026-03-10 15:45:20", "15:45"))
        // ...but not after it fired, even if the phone clock is then corrected backwards
        assertEquals(millis("2026-03-11 15:45:00"), next("2026-03-10 15:45:20", "15:45", 0, "2026-03-10 15:45:00"))
        assertEquals(millis("2026-03-11 15:45:00"), next("2026-03-10 15:44:58", "15:45", 0, "2026-03-10 15:45:00"))
        // The check-in for a late Isha falls after midnight
        assertEquals(millis("2026-03-11 00:15:00"), next("2026-03-10 23:50:00", "23:45", 30))
        assertEquals(millis("2026-03-11 00:15:00"), next("2026-03-11 00:05:00", "23:45", 30))
        assertNull(next("2026-03-10 12:00:00", "bad"))
        assertNull(next("2026-03-10 12:00:00", "25:00"))
    }

    @Test
    fun `next prayer finds an Isha set after midnight`() {
        val times = PrayerTimeUtils.defaultPrayerTimes + ("Isha" to "00:15")
        assertEquals(PrayerName.ISHA to 75, PrayerTimeUtils.nextPrayer(times, 23 * 60))
        assertEquals(PrayerName.ISHA to 5, PrayerTimeUtils.nextPrayer(times, 10))
        assertEquals(PrayerName.FAJR to 300, PrayerTimeUtils.nextPrayer(times, 15))
        assertTrue(PrayerTimeUtils.isIshaAfterMidnight("Isha", times))
        assertFalse(PrayerTimeUtils.isIshaAfterMidnight("Isha", PrayerTimeUtils.defaultPrayerTimes))
        assertFalse(PrayerTimeUtils.isIshaAfterMidnight("Fajr", times))
    }

    @Test
    fun `an Isha azaan after midnight is logged on the day before`() {
        AppPreferencesRepository(context).updatePrayerTime("Isha", 0, 15)
        PrayerTrackingReceiver().onReceive(
            context,
            alarmIntent(
                PrayerTrackingReceiver::class.java, PrayerTrackingReceiver.ACTION_SHOW_TRACKING, "Isha",
                millis("2026-03-11 00:45:00")
            )
        )
        PrayerTrackingReceiver().onReceive(context, shadowOf(notifications.single().actions[0].actionIntent).savedIntent)
        assertEquals(setOf("2026-03-10"), AppPreferencesRepository(context).settingsFlow.value.salahLogs.keys)
    }

    @Test
    fun `without any change by the user all alarms are set at the example times`() {
        AppPreferencesRepository(context)
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)
        val times = alarms.associate {
            shadowOf(it.operation).savedIntent.dataString!!.removePrefix("salahreminder://alarm/") to
                SimpleDateFormat("HH:mm", Locale.US).format(it.triggerAtMs)
        }
        assertEquals("12:30", times["azaan/Dhuhr"])
        assertEquals("13:00", times["tracker/Dhuhr"])
        assertEquals(PrayerTimeUtils.defaultPrayerTimes, PrayerName.ORDERED.associate { it.displayName to times["azaan/${it.displayName}"] })
    }

    /** Delivers the alarm that is due first, as Android would, and returns "tracker/Asr" and its time. */
    private fun fireNextAlarm(): Pair<String, Long> {
        val alarm = alarms.minBy { it.triggerAtMs }
        val intent = shadowOf(alarm.operation).savedIntent
        android.os.SystemClock.setCurrentTimeMillis(alarm.triggerAtMs)
        val isTracker = intent.dataString!!.contains("/tracker/")
        (if (isTracker) PrayerTrackingReceiver() else AzaanAlarmReceiver()).onReceive(context, intent)
        return intent.dataString!!.removePrefix("salahreminder://alarm/") to alarm.triggerAtMs
    }

    @Test
    @Config(instrumentedPackages = ["com.example.alarm", "com.example.receiver"]) // they see the test clock
    fun `alarms continue for a month without opening the app`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        android.os.SystemClock.setCurrentTimeMillis(millis("2027-01-01 00:00:00"))
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)
        val fired = List(30 * 10) { fireNextAlarm() }

        val perDay = fired.groupBy { AppPreferencesRepository.dateKeyOf(java.util.Date(it.second)) }
        assertEquals(30, perDay.size)
        for ((day, events) in perDay) {
            assertEquals(day, 10, events.map { it.first }.toSet().size)
        }
        assertEquals(10, alarms.size)
    }

    @Test
    @Config(instrumentedPackages = ["com.example.alarm", "com.example.receiver"]) // they see the test clock
    fun `a check-in missed while the phone was off comes when it is on again`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        android.os.SystemClock.setCurrentTimeMillis(millis("2027-01-01 12:00:00"))
        AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)

        // Off from 12:45 to 14:00: a restart deletes all alarms, then BootReceiver sets them again
        fun restartAt(time: String) {
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarms.toList().forEach { manager.cancel(it.operation!!) }
            android.os.SystemClock.setCurrentTimeMillis(millis(time))
            com.example.receiver.BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        }
        assertEquals("azaan/Dhuhr" to millis("2027-01-01 12:30:00"), fireNextAlarm())
        restartAt("2027-01-01 14:00:00")
        assertEquals("tracker/Dhuhr" to millis("2027-01-01 13:00:00"), fireNextAlarm())
        assertEquals(1, notifications.size)
        assertEquals("azaan/Asr" to millis("2027-01-01 15:45:00"), fireNextAlarm())

        // Off for two days: no old check-ins, only the next prayers
        restartAt("2027-01-03 16:30:00")
        assertTrue(alarms.all { it.triggerAtMs > millis("2027-01-03 16:30:00") })
        assertEquals(10, alarms.size)
    }

    @Test
    fun `azaan alarm starts the audio service once`() {
        val app = shadowOf(context as android.app.Application)
        val now = System.currentTimeMillis()
        val alarm = alarmIntent(AzaanAlarmReceiver::class.java, AzaanAlarmReceiver.ACTION_PRAYER_AZAAN, "Asr", now)

        AzaanAlarmReceiver().onReceive(context, alarm)
        val started = app.nextStartedService
        assertEquals(AzaanPlaybackService::class.java.name, started.component?.className)
        assertEquals("Asr", started.getStringExtra(AzaanPlaybackService.EXTRA_PRAYER_NAME))

        AzaanAlarmReceiver().onReceive(context, alarm)
        assertNull(app.nextStartedService)

        // An alarm the phone held back for an hour stays silent
        val late = alarmIntent(AzaanAlarmReceiver::class.java, AzaanAlarmReceiver.ACTION_PRAYER_AZAAN, "Isha", now - 3_600_000L)
        AzaanAlarmReceiver().onReceive(context, late)
        assertNull(app.nextStartedService)
    }

    @Test
    fun `azaan stops when a call comes and does not start during one`() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(60_000, 0) }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun startAzaan() {
            val intent = Intent(context, AzaanPlaybackService::class.java).putExtra(AzaanPlaybackService.EXTRA_PRAYER_NAME, "Asr")
            Robolectric.buildService(AzaanPlaybackService::class.java, intent).create().startCommand(0, 1)
        }

        startAzaan()
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS)
        assertTrue(AzaanPlaybackService.isPlayingNow())
        // A video app's leftover "communication" mode is not a call
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS)
        assertTrue(AzaanPlaybackService.isPlayingNow())

        audio.mode = AudioManager.MODE_RINGTONE
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertFalse(AzaanPlaybackService.isPlayingNow())
        assertEquals(1, notifications.size) // the user still sees that it was Asr

        audio.mode = AudioManager.MODE_IN_CALL
        startAzaan()
        assertFalse(AzaanPlaybackService.isPlayingNow())

        audio.mode = AudioManager.MODE_NORMAL
        startAzaan()
        ShadowLooper.idleMainLooper(5, TimeUnit.SECONDS)
        assertTrue(AzaanPlaybackService.isPlayingNow())
        AzaanPlaybackService.stopPlaybackNow(context)
        assertFalse(AzaanPlaybackService.isPlayingNow())
    }

    @Test
    fun `azaan is silent only when the user set the phone to vibrate or mute`() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(60_000, 0) }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        fun plays(ringer: Int, filter: Int = NotificationManager.INTERRUPTION_FILTER_ALL, isTest: Boolean = false): Boolean {
            manager.cancelAll()
            audio.ringerMode = ringer
            manager.setInterruptionFilter(filter)
            val intent = Intent(context, AzaanPlaybackService::class.java)
                .putExtra(AzaanPlaybackService.EXTRA_PRAYER_NAME, "Fajr").putExtra(AzaanPlaybackService.EXTRA_IS_TEST, isTest)
            Robolectric.buildService(AzaanPlaybackService::class.java, intent).create().startCommand(0, 1)
            ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
            return AzaanPlaybackService.isPlayingNow()
        }

        for (isTest in listOf(false, true)) {
            for (mode in listOf(AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)) {
                assertFalse(plays(mode, isTest = isTest))
                val text = notifications.single().extras.getString(Notification.EXTRA_TEXT)!!
                assertTrue(text, text.contains("silent or vibrate"))
            }
        }
        // Do Not Disturb at night reports "silent" too; the stored mode tells what the user chose
        fun userChose(mode: Int) = Settings.Global.putInt(context.contentResolver, Settings.Global.MODE_RINGER, mode)
        userChose(AudioManager.RINGER_MODE_NORMAL)
        assertTrue(plays(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        AzaanPlaybackService.stopPlaybackNow(context)
        assertTrue(plays(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_ALARMS))
        AzaanPlaybackService.stopPlaybackNow(context)
        userChose(AudioManager.RINGER_MODE_SILENT)
        assertFalse(plays(AudioManager.RINGER_MODE_SILENT, NotificationManager.INTERRUPTION_FILTER_PRIORITY))

        assertTrue(plays(AudioManager.RINGER_MODE_NORMAL))
        // Bluetooth headphones connect: Android announces it and changes volumes, the azaan goes on
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 3, 0)
        ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
        assertTrue(AzaanPlaybackService.isPlayingNow())
        // The user switches to vibrate in the middle
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertFalse(AzaanPlaybackService.isPlayingNow())
    }

    @Test
    fun `tracker asks about the prayer and logs a late Isha on the day of its azaan`() {
        val askedAt = millis("2026-03-11 00:15:00") // Isha Azaan was at 23:45 on the 10th
        PrayerTrackingReceiver().onReceive(
            context,
            alarmIntent(PrayerTrackingReceiver::class.java, PrayerTrackingReceiver.ACTION_SHOW_TRACKING, "Isha", askedAt)
        )
        val notification = notifications.single()
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)!!.contains("Isha"))

        PrayerTrackingReceiver().onReceive(context, shadowOf(notification.actions[0].actionIntent).savedIntent)
        assertEquals(
            mapOf("2026-03-10" to mapOf("Isha" to SalahStatus.ON_TIME.name)),
            AppPreferencesRepository(context).settingsFlow.value.salahLogs
        )
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun `exempt mode keeps logged prayers, covers days the app was closed, and silences everything`() {
        val repo = AppPreferencesRepository(context)
        val today = dayKey(0)
        repo.setPrayerStatus(today, "Fajr", SalahStatus.ON_TIME)
        PrayerTrackingReceiver.showVibrationOnlyTrackingNotification(context, "Dhuhr")

        repo.toggleExemptMode(true)
        val exemptToday = repo.settingsFlow.value.salahLogs.getValue(today)
        assertEquals(SalahStatus.ON_TIME.name, exemptToday["Fajr"])
        assertEquals(4, exemptToday.values.count { it == SalahStatus.EXEMPT.name })
        assertTrue(alarms.isEmpty())
        assertTrue(notifications.isEmpty())

        // An alarm already on its way must stay silent too
        PrayerTrackingReceiver().onReceive(
            context,
            alarmIntent(PrayerTrackingReceiver::class.java, PrayerTrackingReceiver.ACTION_SHOW_TRACKING, "Asr", 1L)
        )
        assertTrue(notifications.isEmpty())

        // Exempt since 3 days ago, app never opened in between
        context.getSharedPreferences("simple_azaan_prefs", Context.MODE_PRIVATE)
            .edit().putString("exempt_since", dayKey(-3)).commit()
        repo.toggleExemptMode(false)

        val logs = repo.settingsFlow.value.salahLogs
        for (day in -3..-1) assertEquals(List(5) { SalahStatus.EXEMPT.name }, logs.getValue(dayKey(day)).values.toList())
        assertNull(logs[dayKey(-4)])
        assertEquals(mapOf("Fajr" to SalahStatus.ON_TIME.name), logs[today])
        assertEquals(10, alarms.size)
    }

    @Test
    fun `generateFixedSalahInsights produces 5 deterministic insights from local database without AI`() {
        val sampleLogs = mapOf(
            "2026-11-13" to mapOf( // Friday
                "Fajr" to SalahStatus.ON_TIME.name,
                "Dhuhr" to SalahStatus.ON_TIME.name,
                "Asr" to SalahStatus.ON_TIME.name,
                "Maghrib" to SalahStatus.ON_TIME.name,
                "Isha" to SalahStatus.ON_TIME.name
            ),
            "2026-11-16" to mapOf( // Monday
                "Fajr" to SalahStatus.LATE_QAZA.name,
                "Dhuhr" to SalahStatus.ON_TIME.name,
                "Asr" to SalahStatus.LATE_QAZA.name,
                "Maghrib" to SalahStatus.ON_TIME.name,
                "Isha" to SalahStatus.ON_TIME.name
            ),
            "2026-11-17" to mapOf( // Tuesday
                "Fajr" to SalahStatus.LATE_QAZA.name,
                "Dhuhr" to SalahStatus.ON_TIME.name
            )
        )

        val insights = com.example.ui.screens.generateFixedSalahInsights(
            sampleLogs, AppLocalization.forLanguage("English")
        )
        assertEquals(5, insights.size)
        assertTrue(insights[0].title.contains("Dhuhr"))
        assertTrue(insights[1].title.contains("Fajr"))
        assertTrue(insights[2].title.contains("Friday"))
        assertTrue(insights[3].title.contains("Monday"))
        assertTrue(insights[4].description, insights[4].description.contains("3"))
    }
}


