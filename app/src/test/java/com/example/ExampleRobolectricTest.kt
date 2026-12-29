package com.example

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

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

        val importSuccess = repo.importBackupJson(exportedJson)
        assertTrue(importSuccess)
    }

    @Test
    fun `language localization returns translated Arabic strings and RTL layout`() {
        val arabicStrings = AppLocalization.forLanguage("العربية (Arabic)")
        assertTrue(arabicStrings.isRtl)
        assertEquals("الأذان", arabicStrings.tabAzaan)
        assertEquals("الفجر", arabicStrings.prayerDisplayName("Fajr"))
    }

    @Test
    fun `sunni azaan list contains all 17 PrayTimes Sunni reciters with valid bundled MP3s`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(17, SunniAzaanList.azaans.size)
        val makkah = SunniAzaanList.fromTitle("Adhan Makkah")
        assertTrue(makkah.candidateUrls.any { it.contains("praytimes.org/audio/sunni/") })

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
    fun `tracker asks about the prayer and logs a late Isha on the day of its azaan`() {
        val askedAt = millis("2026-03-11 00:15:00") // Isha Azaan was at 23:45 on the 10th
        PrayerTrackingReceiver().onReceive(
            context,
            alarmIntent(PrayerTrackingReceiver::class.java, PrayerTrackingReceiver.ACTION_SHOW_TRACKING, "Isha", askedAt)
        )
        val notification = notifications.single()
        assertEquals("Have you offered Isha prayer?", notification.extras.getString(Notification.EXTRA_TEXT))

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

        val insights = com.example.ui.screens.generateFixedSalahInsights(sampleLogs)
        assertEquals(5, insights.size)
        assertTrue(insights[0].title.contains("Dhuhr"))
        assertTrue(insights[1].title.contains("Fajr"))
        assertTrue(insights[2].title.contains("Friday"))
        assertTrue(insights[3].title.contains("Monday"))
        assertTrue(insights[4].description.contains("3 tracked day(s)"))
    }
}


