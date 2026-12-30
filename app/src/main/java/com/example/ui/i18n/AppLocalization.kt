package com.example.ui.i18n

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.model.PrayerName
import com.example.data.model.SalahStatus
import com.example.data.repository.AppPreferencesRepository
import java.util.Locale

/** No default values on purpose: a language with a missing text does not compile. */
data class AppStrings(
    val localeTag: String,
    val tabAzaan: String,
    val tabTracker: String,
    val tabQibla: String,
    val tabMasjids: String,
    val tabSettings: String,
    val fajr: String,
    val dhuhr: String,
    val asr: String,
    val maghrib: String,
    val isha: String,
    val nextPrayerLabel: String,
    val timeLeft: String,
    val dailyPrayersHeader: String,
    val activeNext: String,
    val exampleTimesHint: String,
    val editTimePrefix: String,
    val cancel: String,
    val save: String,
    val allow: String,
    val notificationsOffWarning: String,
    val exactAlarmWarning: String,
    val backgroundRestrictedWarning: String,
    val donateTitle: String,
    val donateSubtitle: String,
    val silenceAzaan: String,
    val azaanTitle: String,
    val azaanNow: String,
    val muteHint: String,
    val trackerComing: String,
    val trackerTitle: String,
    val trackerQuestion: String,
    val testLabel: String,
    val testOnlyNote: String,
    val periodDaily: String,
    val periodWeekly: String,
    val periodMonthly: String,
    val periodYearly: String,
    val exemptBannerText: String,
    val onTimeRateLabel: String,
    val paused: String,
    val statusOnTime: String,
    val statusLateQaza: String,
    val statusExempt: String,
    val statusChoose: String,
    val reset: String,
    val todaysPrayersHeader: String,
    val prayersOnDatePrefix: String,
    val calendar: String,
    val previousMonth: String,
    val nextMonth: String,
    val close: String,
    val insightsTitle: String,
    val insightsSubtitle: String,
    val bestPrayerTitle: String,
    val worstPrayerTitle: String,
    val bestDayTitle: String,
    val worstDayTitle: String,
    val overallTitle: String,
    val onTimeStat: String,
    val lateStat: String,
    val allOnTime: String,
    val overallStat: String,
    val noDataYet: String,
    val qiblaDirectionTitle: String,
    val kaabaBearingPrefix: String,
    val phoneHeadingPrefix: String,
    val kaaba: String,
    val facingKaaba: String,
    val turnRight: String,
    val turnLeft: String,
    val holdFlatHint: String,
    val calibrateHint: String,
    val noCompass: String,
    val qiblaNeedsLocation: String,
    val gpsOff: String,
    val turnOn: String,
    val updateGpsButton: String,
    val loading: String,
    val masjidFinderTitle: String,
    val masjidFinderBody: String,
    val masjidSearchHint: String,
    val masjidOpenMaps: String,
    val themeAppearance: String,
    val themeSystem: String,
    val themeLight: String,
    val themeDark: String,
    val languageLabel: String,
    val selectLanguageTitle: String,
    val searchLanguagesHint: String,
    val timeFormat24h: String,
    val exemptModeTitle: String,
    val exemptModeSubtitle: String,
    val chooseSunniAzaan: String,
    val reciterCount: String,
    val previewFullAzaan: String,
    val stopPreview: String,
    val testTitle: String,
    val testBody: String,
    val testAzaan: String,
    val testTracker: String,
    val reliabilityTitle: String,
    val reliabilityBody: String,
    val disableBattery: String,
    val alarmSettings: String,
    val backupRestoreTitle: String,
    val backupRestoreSubtitle: String,
    val localBackup: String,
    val googleDriveBackup: String,
    val importBackup: String,
    val backupSaved: String,
    val backupRestored: String,
    val backupInvalid: String,
    val backupFailed: String,
    val continueButton: String,
    val tagline: String,
    val welcomeTitle: String,
    val welcomeBody: String,
    val featureTimerTitle: String,
    val featureTimerBody: String,
    val featureTrackerTitle: String,
    val featureTrackerBody: String,
    val featureReminderTitle: String,
    val featureReminderBody: String,
    val featureAzaanTitle: String,
    val featureAzaanBody: String,
    val featureQiblaTitle: String,
    val featureQiblaBody: String,
    val challengeTitle: String,
    val challengeHint: String,
    val noneOfThem: String,
    val permissionsTitle: String,
    val permissionsBody: String,
    val notifications: String,
    val notificationsBody: String,
    val location: String,
    val locationBody: String,
    val enabled: String,
    val actionNeeded: String,
    val allowAndContinue: String,
    val skipForNow: String,
    val batteryBody: String,
    val batterySteps: String,
    val getStarted: String,
    val sleepWarning: String,
    val autostart: String,
    val phoneSilent: String,
) {
    val locale: Locale get() = Locale.forLanguageTag(localeTag)

    val layoutDirection: LayoutDirection
        get() = if (localeTag in setOf("ar", "ur", "fa", "ps", "ckb")) LayoutDirection.Rtl else LayoutDirection.Ltr

    fun prayerDisplayName(rawName: String): String {
        return when (PrayerName.fromString(rawName)) {
            PrayerName.FAJR -> fajr
            PrayerName.DHUHR -> dhuhr
            PrayerName.ASR -> asr
            PrayerName.MAGHRIB -> maghrib
            PrayerName.ISHA -> isha
            null -> rawName
        }
    }

    fun statusDisplayName(status: SalahStatus): String {
        return when (status) {
            SalahStatus.ON_TIME -> statusOnTime
            SalahStatus.LATE_QAZA -> statusLateQaza
            SalahStatus.EXEMPT -> statusExempt
            SalahStatus.BLANK -> statusChoose
        }
    }

    fun periodDisplayName(periodKey: String): String {
        return when (periodKey) {
            "Daily" -> periodDaily
            "Weekly" -> periodWeekly
            "Monthly" -> periodMonthly
            "Yearly" -> periodYearly
            else -> periodKey
        }
    }
}

/** Fills placeholders: "{h} h" with "h" to 3 gives "3 h". */
fun String.fill(vararg values: Pair<String, Any>): String =
    values.fold(this) { text, (name, value) -> text.replace("{$name}", value.toString()) }

val LocalAppStrings = staticCompositionLocalOf { English }

object AppLocalization {
    /** The name each language has in the pickers and in the saved settings. */
    private val languages = linkedMapOf(
        "English" to English,
        "العربية (Arabic)" to Arabic,
        "اردو (Urdu)" to Urdu,
        "Bahasa Indonesia" to Indonesian,
        "Türkçe (Turkish)" to Turkish,
        "বাংলা (Bengali)" to Bengali,
        "Français (French)" to French,
        "Español (Spanish)" to Spanish,
        "Русский (Russian)" to Russian,
        "فارسی (Persian)" to Persian,
        "Bahasa Melayu (Malay)" to Malay,
        "Deutsch (German)" to German,
        "हिन्दी (Hindi)" to Hindi,
        "Hausa" to Hausa,
        "Swahili" to Swahili,
        "پښتو (Pashto)" to Pashto,
        "كوردی (Kurdish)" to Kurdish,
        "Soomaali (Somali)" to Somali,
        "Oʻzbekcha (Uzbek)" to Uzbek,
        "Azərbaycan (Azerbaijani)" to Azerbaijani,
        "Bosanski (Bosnian)" to Bosnian,
        "Shqip (Albanian)" to Albanian,
        "中文 (Chinese)" to Chinese,
        "日本語 (Japanese)" to Japanese,
        "한국어 (Korean)" to Korean,
        "தமிழ் (Tamil)" to Tamil,
        "മലയാളം (Malayalam)" to Malayalam,
    )

    val languageNames: List<String> = languages.keys.toList()

    fun forLanguage(language: String): AppStrings = languages[language] ?: English

    fun forContext(context: Context): AppStrings =
        forLanguage(AppPreferencesRepository(context).settingsFlow.value.language)
}
