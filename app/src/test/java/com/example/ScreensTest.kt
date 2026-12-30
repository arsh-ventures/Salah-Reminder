package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.app.ActivityOptionsCompat
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.SalahStatus
import com.example.data.repository.AppPreferencesRepository
import com.example.ui.MainViewModel
import com.example.ui.screens.QiblaScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.SimpleAzaanTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h3000dp") // tall enough to show every setting
class ScreensTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `backup button writes a file that the import button restores on an empty app`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val file = File(context.cacheDir, "backup.json").apply { writeText("x".repeat(50_000)) } // an older, longer file
        // Stands in for the system file picker
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    if (contract is ActivityResultContracts.CreateDocument || contract is ActivityResultContracts.OpenDocument) {
                        dispatchResult(requestCode, Uri.fromFile(file))
                    }
                }
            }
        }
        val viewModel = MainViewModel(context)
        val repo = AppPreferencesRepository(context)
        repo.updatePrayerTime("Dhuhr", 13, 10)
        repo.setPrayerStatus("2026-01-02", "Fajr", SalahStatus.ON_TIME)
        repo.setPrayerStatus("2026-01-03", "Isha", SalahStatus.LATE_QAZA)
        val before = repo.settingsFlow.value

        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                SettingsScreen(
                    currentTheme = AppThemeMode.LIGHT, currentLanguage = "English", use24HourFormat = false,
                    isExemptMode = false, selectedAzaan = before.selectedAzaan, isPlayingPreview = false,
                    isBufferingPreview = false, onSetTheme = {}, onSetLanguage = {}, onSetTimeFormat = {},
                    onToggleExemptMode = {}, onSelectAzaan = {}, onToggleAzaanPreview = {},
                    onExportBackupJson = viewModel::exportBackupJson, onImportBackupJson = viewModel::importBackupJson
                )
            }
        }

        compose.onNodeWithTag("local_backup_button").performClick()
        compose.waitForIdle()
        assertEquals("Backup saved: prayer times and 2 days of Salah logs", ShadowToast.getTextOfLatestToast())

        context.getSharedPreferences("simple_azaan_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        AppPreferencesRepository(context)
        compose.onNodeWithTag("import_backup_button").performClick()
        compose.waitForIdle()
        val after = AppPreferencesRepository(context).settingsFlow.value
        assertEquals(before.salahLogs, after.salahLogs)
        assertEquals(before.prayerTimes, after.prayerTimes)
    }

    @Test
    fun `compass keeps East on the right in Arabic`() {
        val viewModel = MainViewModel(ApplicationProvider.getApplicationContext())
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                QiblaScreen(viewModel.compassSensorManager, userLat = 51.5, userLng = -0.12, onLocationUpdated = viewModel::setLocation)
            }
        }
        fun x(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(x("E") > x("W"))
    }

    @Test
    fun `clock and battery icons are readable in the theme of the app`() {
        val theme = mutableStateOf(AppThemeMode.DARK) // the phone itself is in light mode
        var activity: Activity? = null
        compose.setContent { SimpleAzaanTheme(theme.value) { activity = LocalActivity.current } }
        fun hasDarkIcons(): Boolean {
            compose.waitForIdle()
            val window = activity!!.window
            return WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars
        }

        assertEquals(false, hasDarkIcons())
        theme.value = AppThemeMode.LIGHT
        assertEquals(true, hasDarkIcons())
    }
}
