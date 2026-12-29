package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.data.model.SalahStatus
import com.example.data.model.SunniAzaanList
import com.example.data.repository.AppPreferencesRepository
import com.example.sensor.CompassSensorManager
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
import org.robolectric.annotation.Config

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
    fun `workManager schedules azaan and 30m salah tracker workers and executes cleanly`() = kotlinx.coroutines.test.runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)

        val repo = AppPreferencesRepository(context)
        com.example.worker.SalahWorkScheduler.scheduleAllPrayerWork(
            context = context,
            prayerTimes = repo.settingsFlow.value.prayerTimes
        )
        com.example.worker.SalahWorkScheduler.schedule30MinTrackerWork(
            context = context,
            prayerName = "Asr",
            configuredTime = "15:45"
        )

        val wm = androidx.work.WorkManager.getInstance(context)
        val azaanWorkInfos = wm.getWorkInfosByTag(com.example.worker.SalahWorkScheduler.TAG_AZAAN_WORK).get()
        val trackerDelayInfos = wm.getWorkInfosByTag(com.example.worker.SalahWorkScheduler.TAG_TRACKER_30M_DELAY).get()

        assertEquals(5, azaanWorkInfos.size)
        assertTrue(trackerDelayInfos.isNotEmpty())

        val trackerWorker = androidx.work.testing.TestListenableWorkerBuilder<com.example.worker.SalahTrackerWorker>(context)
            .setInputData(
                androidx.work.Data.Builder()
                    .putString(com.example.worker.SalahTrackerWorker.KEY_PRAYER_NAME, "Asr")
                    .putString(com.example.worker.SalahTrackerWorker.KEY_CONFIGURED_TIME, "15:45")
                    .putBoolean(com.example.worker.SalahTrackerWorker.KEY_FORCE_NOTIFY, true)
                    .build()
            )
            .build()

        val result = trackerWorker.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), result)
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

    @Test
    fun `azaan trigger at 15_45 schedules 30m tracker for 16_15 and posts Have you offered prayer notification`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AppPreferencesRepository(context)

        // 1. User sets Asr manually to 15:45 (3:45 PM)
        repo.updatePrayerTime("Asr", 15, 45)
        assertEquals("15:45", repo.settingsFlow.value.prayerTimes["Asr"])

        // 2. When Asr Azaan time is reached at 3:45 PM, it claims Azaan and records pending 30m tracker
        val firedAzaan = com.example.alarm.AzaanAlarmScheduler.onAzaanTimeReached(context, "Asr", "15:45")
        assertTrue(firedAzaan)

        // Calling a second time for the same minute must be idempotent (returns false)
        val duplicateAzaan = com.example.alarm.AzaanAlarmScheduler.onAzaanTimeReached(context, "Asr", "15:45")
        assertFalse(duplicateAzaan)

        // Verify pending 30-minute tracker is registered ~30 minutes in the future
        val pending = repo.getPendingTrackerTrigger("Asr")
        org.junit.Assert.assertNotNull(pending)
        assertEquals("15:45", pending?.second)
        val deltaMinutes = ((pending?.first ?: 0L) - System.currentTimeMillis()) / (60 * 1000L)
        assertTrue("Pending tracker should be ~29-30 mins from now", deltaMinutes in 29L..30L)

        // 3. When 30 minutes elapse (4:15 PM), onTrackerTimeReached fires the tracker notification
        val firedTracker = com.example.alarm.AzaanAlarmScheduler.onTrackerTimeReached(context, "Asr", "15:45")
        assertTrue(firedTracker)
        assertNull(repo.getPendingTrackerTrigger("Asr"))

        // Verify the posted notification text asks "Have you offered Asr prayer?"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val shadowNm = org.robolectric.Shadows.shadowOf(nm)
        val asrNotif = shadowNm.allNotifications.firstOrNull {
            it.extras.getString(android.app.Notification.EXTRA_TITLE) == "Asr Prayer Tracker"
        }
        org.junit.Assert.assertNotNull(asrNotif)
        assertEquals(
            "Have you offered Asr prayer?",
            asrNotif?.extras?.getString(android.app.Notification.EXTRA_TEXT)
        )

        // 4. Verify Maghrib 30-minute tracker asks "Have you offered Maghrib prayer?"
        val firedMaghribTracker = com.example.alarm.AzaanAlarmScheduler.onTrackerTimeReached(context, "Maghrib", "18:20")
        assertTrue(firedMaghribTracker)
        val maghribNotif = shadowNm.allNotifications.firstOrNull {
            it.extras.getString(android.app.Notification.EXTRA_TITLE) == "Maghrib Prayer Tracker"
        }
        org.junit.Assert.assertNotNull(maghribNotif)
        assertEquals(
            "Have you offered Maghrib prayer?",
            maghribNotif?.extras?.getString(android.app.Notification.EXTRA_TEXT)
        )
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


