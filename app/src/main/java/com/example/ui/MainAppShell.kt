package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Mosque
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.i18n.AppLocalization
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.screens.AzaanTimerScreen
import com.example.ui.screens.MasjidLocatorScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.QiblaScreen
import com.example.ui.screens.SalahTrackerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen

enum class AppNavTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    AZAAN("Azaan", Icons.Filled.AccessTime, Icons.Outlined.AccessTime),
    TRACKER("Tracker", Icons.Filled.CheckCircle, Icons.Outlined.CheckCircle),
    QIBLA("Qibla", Icons.Filled.Explore, Icons.Outlined.Explore),
    MASJIDS("Masjids", Icons.Filled.Mosque, Icons.Outlined.Mosque),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

@Composable
fun MainAppShell(
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val settings by viewModel.userSettings.collectAsState()
    val nextPrayerInfo by viewModel.nextPrayerInfo.collectAsState()
    val isPlayingPreview by viewModel.audioPlayer.isPlaying.collectAsState()
    val isBufferingPreview by viewModel.audioPlayer.isBuffering.collectAsState()

    val appStrings = remember(settings.language) {
        AppLocalization.forLanguage(settings.language)
    }

    var showSplash by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableStateOf(AppNavTab.AZAAN) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    CompositionLocalProvider(
        LocalAppStrings provides appStrings,
        LocalLayoutDirection provides appStrings.layoutDirection
    ) {
        if (showSplash) {
            SplashScreen(
                onSplashFinished = { showSplash = false }
            )
        } else if (!settings.isOnboarded) {
            OnboardingScreen(
                currentLanguage = settings.language,
                onLanguageSelected = { viewModel.setLanguage(it) },
                onLocationGranted = { lat, lng -> viewModel.setLocation(lat, lng) },
                onComplete = { viewModel.completeOnboarding() }
            )
        } else {
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val hasPerm = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasPerm) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            // Back press handling: if not on Azaan tab, go back to Azaan tab
            if (selectedTab != AppNavTab.AZAAN) {
                BackHandler {
                    selectedTab = AppNavTab.AZAAN
                }
            }

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    NavigationBar(modifier = Modifier.testTag("bottom_nav_bar")) {
                        AppNavTab.entries.forEach { tab ->
                            val isSelected = selectedTab == tab
                            val tabLabel = when (tab) {
                                AppNavTab.AZAAN -> appStrings.tabAzaan
                                AppNavTab.TRACKER -> appStrings.tabTracker
                                AppNavTab.QIBLA -> appStrings.tabQibla
                                AppNavTab.MASJIDS -> appStrings.tabMasjids
                                AppNavTab.SETTINGS -> appStrings.tabSettings
                            }
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tabLabel
                                    )
                                },
                                label = { Text(tabLabel) },
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    Crossfade(targetState = selectedTab, label = "tab_crossfade") { tab ->
                        when (tab) {
                            AppNavTab.AZAAN -> AzaanTimerScreen(
                                nextPrayerInfo = nextPrayerInfo,
                                prayerTimes = settings.prayerTimes,
                                use24HourFormat = settings.use24HourFormat,
                                onUpdatePrayerTime = { prayer, h, m ->
                                    viewModel.updatePrayerTime(prayer, h, m)
                                },
                                onToggleTimeFormat = { use24 ->
                                    viewModel.setTimeFormat(use24)
                                }
                            )

                            AppNavTab.TRACKER -> SalahTrackerScreen(
                                salahLogs = settings.salahLogs,
                                isExemptMode = settings.isExemptMode,
                                onToggleExemptMode = { viewModel.toggleExemptMode(it) },
                                onSetPrayerStatus = { dateKey, prayer, status ->
                                    viewModel.setPrayerStatus(dateKey, prayer, status)
                                }
                            )

                            AppNavTab.QIBLA -> QiblaScreen(
                                compassSensorManager = viewModel.compassSensorManager,
                                userLat = settings.userLat,
                                userLng = settings.userLng,
                                onLocationUpdated = { lat, lng ->
                                    viewModel.setLocation(lat, lng)
                                }
                            )

                            AppNavTab.MASJIDS -> MasjidLocatorScreen(
                                userLat = settings.userLat,
                                userLng = settings.userLng,
                                onLocationUpdated = { lat, lng ->
                                    viewModel.setLocation(lat, lng)
                                }
                            )

                            AppNavTab.SETTINGS -> SettingsScreen(
                                currentTheme = settings.themeMode,
                                currentLanguage = settings.language,
                                use24HourFormat = settings.use24HourFormat,
                                isExemptMode = settings.isExemptMode,
                                selectedAzaan = settings.selectedAzaan,
                                isPlayingPreview = isPlayingPreview,
                                isBufferingPreview = isBufferingPreview,
                                nextPrayerName = nextPrayerInfo.prayerName,
                                onSetTheme = { viewModel.setThemeMode(it) },
                                onSetLanguage = { viewModel.setLanguage(it) },
                                onSetTimeFormat = { viewModel.setTimeFormat(it) },
                                onToggleExemptMode = { viewModel.toggleExemptMode(it) },
                                onSelectAzaan = { viewModel.setSelectedAzaan(it) },
                                onToggleAzaanPreview = { viewModel.toggleAzaanPreview(it) },
                                onTestAzaanNotification = { prayer ->
                                    viewModel.testAzaanAlarm(prayer)
                                },
                                onTestSalahTracker = { prayer ->
                                    viewModel.testTrackerNotification(prayer)
                                },
                                onExportBackupJson = { viewModel.exportBackupJson() },
                                onImportBackupJson = { viewModel.importBackupJson(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}
