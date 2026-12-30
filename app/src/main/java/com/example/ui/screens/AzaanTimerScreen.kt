package com.example.ui.screens

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.alarm.AzaanAlarmScheduler
import com.example.data.model.PrayerName
import com.example.data.model.PrayerTimeUtils
import com.example.service.areNotificationsBlocked
import com.example.ui.NextPrayerInfo
import com.example.ui.components.EditPrayerTimeDialog
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.fill

private fun appDetailsIntent(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

private fun Context.openSettings(intent: Intent) {
    for (page in listOf(intent, Intent(Settings.ACTION_SETTINGS))) {
        try {
            return startActivity(page)
        } catch (_: ActivityNotFoundException) {}
    }
}

private fun isBackgroundRestricted(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
        context.getSystemService(ActivityManager::class.java).isBackgroundRestricted

/** After some months without being opened, Android 11+ force-stops an app and takes back its permissions. */
private fun mayBePutToSleep(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !context.packageManager.isAutoRevokeWhitelisted

/** A problem that can stop the azaan or the tracker, with the button that fixes it. */
@Composable
private fun WarningBanner(text: String, buttonLabel: String, onFix: () -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.AlarmOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(onClick = onFix, shape = RoundedCornerShape(10.dp)) {
                Text(buttonLabel, fontSize = 12.sp)
            }
        }
    }
}

private fun canScheduleExactAlarmsCompat(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return true
        return am.canScheduleExactAlarms()
    }
    return true
}

@Composable
fun AzaanTimerScreen(
    nextPrayerInfo: NextPrayerInfo,
    prayerTimes: Map<String, String>,
    use24HourFormat: Boolean,
    onToggleTimeFormat: (Boolean) -> Unit,
    onUpdatePrayerTime: (prayer: String, hour: Int, minute: Int) -> Unit
) {
    var editingPrayer by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasExactAlarmPerm by remember { mutableStateOf(canScheduleExactAlarmsCompat(context)) }
    var notificationsBlocked by remember { mutableStateOf(areNotificationsBlocked(context)) }
    var backgroundRestricted by remember { mutableStateOf(isBackgroundRestricted(context)) }
    var mayBePutToSleep by remember { mutableStateOf(mayBePutToSleep(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasExactAlarmPerm = canScheduleExactAlarmsCompat(context)
                notificationsBlocked = areNotificationsBlocked(context)
                backgroundRestricted = isBackgroundRestricted(context)
                mayBePutToSleep = mayBePutToSleep(context)
                AzaanAlarmScheduler.scheduleAllPrayerAlarms(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val orderedPrayers = listOf(
        PrayerName.FAJR.displayName,
        PrayerName.DHUHR.displayName,
        PrayerName.ASR.displayName,
        PrayerName.MAGHRIB.displayName,
        PrayerName.ISHA.displayName
    )

    // Determine if current theme surface is light or dark so the Donation card has a soft light tint (not pure white)
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val donationCardBg = if (isDarkSurface) Color(0xFF212932) else Color(0xFFEBE4D5)
    val donationCardBorder = if (isDarkSurface) Color(0xFF333F4D) else Color(0xFFD6CCB8)
    val donationIconBg = if (isDarkSurface) Color(0xFF2C3744) else Color(0xFFDFD5C0)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("azaan_timer_tab")
    ) {
        item {
            if (notificationsBlocked) {
                WarningBanner(strings.notificationsOffWarning, strings.allow) {
                    context.openSettings(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        } else {
                            appDetailsIntent(context)
                        }
                    )
                }
            }
            if (!hasExactAlarmPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                WarningBanner(strings.exactAlarmWarning, strings.allow) {
                    context.openSettings(
                        Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                }
            }
            if (backgroundRestricted) {
                WarningBanner(strings.backgroundRestrictedWarning, strings.allow) {
                    context.openSettings(appDetailsIntent(context))
                }
            }
            if (mayBePutToSleep) {
                WarningBanner(strings.sleepWarning, strings.tabSettings) {
                    context.openSettings(appDetailsIntent(context))
                }
            }

            // Hero Card: Next Upcoming Prayer
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primary,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("next_prayer_hero_card")
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 28.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${strings.nextPrayerLabel} • ${strings.prayerDisplayName(nextPrayerInfo.prayerName).uppercase()}",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp
                            ),
                            color = Color.White.copy(alpha = 0.9f)
                        )

                        // Quick 12H / 24H toggle chip directly on the Hero card
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.White.copy(alpha = 0.18f),
                            modifier = Modifier
                                .clickable { onToggleTimeFormat(!use24HourFormat) }
                                .testTag("hero_time_format_toggle")
                        ) {
                            Text(
                                text = if (use24HourFormat) "24H" else "12H",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = PrayerTimeUtils.formatDisplayTime(
                            prayerTimes[nextPrayerInfo.prayerName] ?: "05:15",
                            use24HourFormat
                        ),
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp
                        ),
                        color = Color.White
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f))
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = strings.timeLeft.fill(
                                "h" to nextPrayerInfo.hoursLeft,
                                "m" to nextPrayerInfo.minutesLeft
                            ),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = Color.White
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Warm soft-tinted light background card (not pure white, not high-contrast green):
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = donationCardBg
                ),
                border = BorderStroke(1.dp, donationCardBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            val uri = Uri.parse("https://almy.notion.site/Salah-Reminder-41c7c183ac448081a809fcde833ce424")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (_: Exception) {}
                    }
                    .testTag("make_donation_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(donationIconBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.VolunteerActivism,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column {
                            Text(
                                text = strings.donateTitle,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = strings.donateSubtitle,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    lineHeight = 16.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = strings.dailyPrayersHeader,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground
            )
            if (prayerTimes == PrayerTimeUtils.defaultPrayerTimes) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = strings.exampleTimesHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        items(orderedPrayers) { prayer ->
            val isNext = prayer == nextPrayerInfo.prayerName
            val rawTime = prayerTimes[prayer] ?: "05:15"
            val displayTime = PrayerTimeUtils.formatDisplayTime(rawTime, use24HourFormat)

            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isNext) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                border = if (isNext) {
                    BorderStroke(1.8.dp, MaterialTheme.colorScheme.secondary)
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp)
                    .clickable { editingPrayer = prayer }
                    .testTag("prayer_card_$prayer")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isNext) MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                                    else MaterialTheme.colorScheme.surfaceVariant
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccessTime,
                                contentDescription = null,
                                tint = if (isNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column {
                            Text(
                                text = strings.prayerDisplayName(prayer),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = if (isNext) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (isNext) {
                                Text(
                                    text = strings.activeNext,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = displayTime,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (isNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = strings.editTimePrefix,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    // Dialog for editing prayer time
    editingPrayer?.let { prayer ->
        val rawTime = prayerTimes[prayer] ?: "05:15"
        val parts = rawTime.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 5
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 15

        EditPrayerTimeDialog(
            prayerName = prayer,
            initialHour = h,
            initialMinute = m,
            is24Hour = use24HourFormat,
            onDismiss = { editingPrayer = null },
            onConfirm = { newH, newM ->
                onUpdatePrayerTime(prayer, newH, newM)
                editingPrayer = null
            }
        )
    }
}
