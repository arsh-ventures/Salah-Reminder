package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.ShieldMoon
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.PrayerName
import com.example.data.model.SalahStatus
import com.example.data.repository.AppPreferencesRepository
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.fill
import com.example.ui.theme.StatusExempt
import com.example.ui.theme.StatusLate
import com.example.ui.theme.StatusOnTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

data class FixedSalahInsight(
    val title: String,
    val description: String,
    val accentColor: Color
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SalahTrackerScreen(
    salahLogs: Map<String, Map<String, String>>,
    isExemptMode: Boolean,
    onToggleExemptMode: (Boolean) -> Unit,
    onSetPrayerStatus: (dateKey: String, prayer: String, status: SalahStatus) -> Unit
) {
    val strings = LocalAppStrings.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Normal default period is Daily; user can opt for Weekly, Monthly, or Yearly
    var period by remember { mutableStateOf("Daily") }
    var periodDropdownExpanded by remember { mutableStateOf(false) }
    var showInsightsModal by remember { mutableStateOf(false) }
    var showCalendarModal by remember { mutableStateOf(false) }

    // Keep todayKey synced with the real system calendar continuously
    var todayKey by remember { mutableStateOf(AppPreferencesRepository.getTodayKey()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                todayKey = AppPreferencesRepository.getTodayKey()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            todayKey = AppPreferencesRepository.getTodayKey()
            delay(30_000L)
        }
    }

    val todayMap = salahLogs[todayKey] ?: emptyMap()

    // Filter and compute statistics based on period.
    // Only ON_TIME and LATE_QAZA are counted; EXEMPT and BLANK ("Choose") prayers are excluded.
    val stats = remember(salahLogs, period, todayKey, isExemptMode) {
        calculateSalahCounts(salahLogs, period)
    }

    // If Exempt Mode is active and the current period (e.g. Daily) has 0 non-exempt prayers because today is paused,
    // preserve the user's non-exempt historical On-Time % so pausing never drops their rate to 0%.
    val preservedYearlyStats = remember(salahLogs, todayKey, isExemptMode) {
        calculateSalahCounts(salahLogs, "Yearly")
    }

    val displayStats = if (isExemptMode && (stats.onTime + stats.lateQaza) == 0 &&
        (preservedYearlyStats.onTime + preservedYearlyStats.lateQaza) > 0
    ) {
        preservedYearlyStats
    } else {
        stats
    }

    val totalTracked = displayStats.onTime + displayStats.lateQaza
    val onTimePercentage = if (totalTracked == 0) 0 else kotlin.math.round((displayStats.onTime.toDouble() / totalTracked) * 100).toInt()

    // 5 Fixed Rule-Based Database Insights (No AI)
    val fixedInsights = remember(salahLogs, strings) {
        generateFixedSalahInsights(salahLogs, strings)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val insightsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("salah_tracker_tab")
    ) {
        item {
            // Top Bar: [ Daily ▾ ] on left, [ 📊 Insights ] button + Calendar/Exempt controls on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .clickable { periodDropdownExpanded = true }
                            .testTag("period_dropdown_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.periodDisplayName(period),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = periodDropdownExpanded,
                        onDismissRequest = { periodDropdownExpanded = false }
                    ) {
                        listOf("Daily", "Weekly", "Monthly", "Yearly").forEach { item ->
                            DropdownMenuItem(
                                text = { Text(strings.periodDisplayName(item), fontWeight = FontWeight.Medium) },
                                onClick = {
                                    period = item
                                    periodDropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = { showInsightsModal = true },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("open_insights_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Insights,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = strings.insightsTitle,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    IconButton(
                        onClick = { onToggleExemptMode(!isExemptMode) },
                        modifier = Modifier.testTag("exempt_mode_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isExemptMode) Icons.Default.PauseCircle else Icons.Default.PauseCircleOutline,
                            contentDescription = strings.exemptModeTitle,
                            tint = if (isExemptMode) StatusExempt else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    IconButton(
                        onClick = { showCalendarModal = true },
                        modifier = Modifier.testTag("open_calendar_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = strings.calendar,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // Sister's Exempt Mode banner
            if (isExemptMode) {
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = StatusExempt.copy(alpha = 0.12f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ShieldMoon,
                            contentDescription = null,
                            tint = StatusExempt,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = strings.exemptBannerText,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = StatusExempt
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Hero Card: Big On Time % + 2 stats (On Time and Late/Qaza)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("salah_hero_card")
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "$onTimePercentage%",
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (isExemptMode) StatusExempt else MaterialTheme.colorScheme.primary
                    )

                    Text(
                        text = if (isExemptMode) {
                            "${strings.onTimeRateLabel} (${strings.periodDisplayName(period)} • ${strings.paused})"
                        } else {
                            "${strings.onTimeRateLabel} (${strings.periodDisplayName(period)})"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (isExemptMode) StatusExempt else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        StatCounterColumn(label = strings.statusOnTime, count = stats.onTime, color = StatusOnTime)
                        StatCounterColumn(label = strings.statusLateQaza, count = stats.lateQaza, color = StatusLate)
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = strings.todaysPrayersHeader,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(12.dp))
        }

        // Today's 5 prayers with One-Tap Status Pills ("Choose" by default; bluish "Exempt" when paused)
        items(PrayerName.entries) { prayer ->
            // Prayers offered before Exempt Mode was turned on keep their own status
            val loggedStatus = SalahStatus.fromValue(todayMap[prayer.displayName])
            val currentStatus = if (isExemptMode && loggedStatus == SalahStatus.BLANK) {
                SalahStatus.EXEMPT
            } else {
                loggedStatus
            }

            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .testTag("tracker_row_${prayer.displayName}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.prayerDisplayName(prayer.displayName),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    StatusPillSelector(
                        status = currentStatus,
                        isExemptLocked = isExemptMode,
                        onSelectStatus = { newStatus ->
                            onSetPrayerStatus(todayKey, prayer.displayName, newStatus)
                        }
                    )
                }
            }
        }

        // Inline Fixed Salah Insights Section below Today's Prayers
        item {
            Spacer(modifier = Modifier.height(22.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Insights,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.insightsTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            fixedInsights.forEachIndexed { idx, insight ->
                InsightItemCard(insight = insight, index = idx)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // Fixed Database Salah Insights Modal BottomSheet (opened when user taps "Insights" button)
    if (showInsightsModal) {
        ModalBottomSheet(
            onDismissRequest = { showInsightsModal = false },
            sheetState = insightsSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("insights_bottom_sheet")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Insights,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = strings.insightsTitle,
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = strings.insightsSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            scope.launch { insightsSheetState.hide() }.invokeOnCompletion {
                                showInsightsModal = false
                            }
                        }
                    ) {
                        Icon(Icons.Default.Close, contentDescription = strings.close)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                fixedInsights.forEachIndexed { idx, insight ->
                    InsightItemCard(insight = insight, index = idx)
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    // Month Calendar BottomSheet synced with real system calendar
    if (showCalendarModal) {
        ModalBottomSheet(
            onDismissRequest = { showCalendarModal = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            CalendarBottomSheetContent(
                salahLogs = salahLogs,
                initialSelectedDateKey = todayKey,
                onDismiss = {
                    scope.launch { sheetState.hide() }.invokeOnCompletion {
                        showCalendarModal = false
                    }
                },
                onSetPrayerStatus = onSetPrayerStatus
            )
        }
    }
}

@Composable
private fun InsightItemCard(insight: FixedSalahInsight, index: Int) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, insight.accentColor.copy(alpha = 0.28f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .testTag("salah_insight_card_$index")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(insight.accentColor)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = insight.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = insight.description,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatCounterColumn(label: String, count: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "$count",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = color
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// One-Tap Status Pill ("Choose" by default; bluish "Exempt" when paused for sister's cycle)
@Composable
fun StatusPillSelector(
    status: SalahStatus,
    isExemptLocked: Boolean = false,
    onSelectStatus: (SalahStatus) -> Unit
) {
    val strings = LocalAppStrings.current
    var expanded by remember { mutableStateOf(false) }

    val isBlank = status == SalahStatus.BLANK
    val pillBorderColor = when (status) {
        SalahStatus.ON_TIME -> StatusOnTime
        SalahStatus.LATE_QAZA -> StatusLate
        SalahStatus.EXEMPT -> StatusExempt
        SalahStatus.BLANK -> MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    }
    val pillBgColor = when (status) {
        SalahStatus.ON_TIME -> StatusOnTime.copy(alpha = 0.15f)
        SalahStatus.LATE_QAZA -> StatusLate.copy(alpha = 0.15f)
        SalahStatus.EXEMPT -> StatusExempt.copy(alpha = 0.15f)
        SalahStatus.BLANK -> Color.Transparent
    }
    val pillTextColor = when (status) {
        SalahStatus.ON_TIME -> StatusOnTime
        SalahStatus.LATE_QAZA -> StatusLate
        SalahStatus.EXEMPT -> StatusExempt
        SalahStatus.BLANK -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pillLabel = strings.statusDisplayName(status)

    Box {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = pillBgColor,
            border = BorderStroke(1.2.dp, pillBorderColor),
            modifier = Modifier
                .defaultMinSize(minWidth = 92.dp, minHeight = 34.dp)
                .clickable(enabled = !isExemptLocked) { expanded = true }
                .testTag("status_pill_${status.name}")
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = pillTextColor
                )
            }
        }

        if (!isExemptLocked) {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("🟢 ${strings.statusOnTime}", fontWeight = FontWeight.Medium) },
                    onClick = {
                        onSelectStatus(SalahStatus.ON_TIME)
                        expanded = false
                    }
                )
                DropdownMenuItem(
                    text = { Text("🟠 ${strings.statusLateQaza}", fontWeight = FontWeight.Medium) },
                    onClick = {
                        onSelectStatus(SalahStatus.LATE_QAZA)
                        expanded = false
                    }
                )
                DropdownMenuItem(
                    text = { Text("🔵 ${strings.statusExempt}", fontWeight = FontWeight.Medium) },
                    onClick = {
                        onSelectStatus(SalahStatus.EXEMPT)
                        expanded = false
                    }
                )
                if (!isBlank) {
                    DropdownMenuItem(
                        text = { Text("⚪ ${strings.reset}", fontWeight = FontWeight.Normal) },
                        onClick = {
                            onSelectStatus(SalahStatus.BLANK)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun CalendarBottomSheetContent(
    salahLogs: Map<String, Map<String, String>>,
    initialSelectedDateKey: String = AppPreferencesRepository.getTodayKey(),
    onDismiss: () -> Unit,
    onSetPrayerStatus: (dateKey: String, prayer: String, status: SalahStatus) -> Unit
) {
    val strings = LocalAppStrings.current
    var currentCalendar by remember { mutableStateOf(Calendar.getInstance()) }
    var selectedDateKey by remember { mutableStateOf(initialSelectedDateKey) }
    val realTodayKey = remember { AppPreferencesRepository.getTodayKey() }

    val year = currentCalendar.get(Calendar.YEAR)
    val month = currentCalendar.get(Calendar.MONTH) // 0-based

    val monthName = remember(year, month) {
        SimpleDateFormat("LLLL", strings.locale).format(currentCalendar.time)
    }

    val daysInMonth = remember(year, month) {
        val tempCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        tempCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    val firstDayOfWeek = remember(year, month) {
        val tempCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        tempCal.get(Calendar.DAY_OF_WEEK) - 1
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .testTag("calendar_bottom_sheet")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    val prev = currentCalendar.clone() as Calendar
                    prev.add(Calendar.MONTH, -1)
                    currentCalendar = prev
                }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = strings.previousMonth)
                }

                Text(
                    text = "$monthName $year",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                IconButton(onClick = {
                    val next = currentCalendar.clone() as Calendar
                    next.add(Calendar.MONTH, 1)
                    currentCalendar = next
                }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = strings.nextMonth)
                }
            }

            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = strings.close)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Weekday header
        val weekdays = remember(strings) {
            val letter = SimpleDateFormat("EEEEE", strings.locale)
            // 1 February 2026 was a Sunday, the first column
            (1..7).map { letter.format(GregorianCalendar(2026, Calendar.FEBRUARY, it).time) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
            weekdays.forEach { dayLetter ->
                Text(
                    text = dayLetter,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.width(36.dp),
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Month grid synced with real Gregorian calendar
        val totalCells = firstDayOfWeek + daysInMonth
        val rows = (totalCells + 6) / 7

        for (r in 0 until rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                for (c in 0 until 7) {
                    val cellIndex = r * 7 + c
                    val dayNum = cellIndex - firstDayOfWeek + 1

                    if (dayNum in 1..daysInMonth) {
                        val dateKey = AppPreferencesRepository.formatDateKey(year, month + 1, dayNum)
                        val isSelected = dateKey == selectedDateKey
                        val isToday = dateKey == realTodayKey
                        val dayLogs = salahLogs[dateKey] ?: emptyMap()

                        val loggedStatuses = dayLogs.values.map { SalahStatus.fromValue(it) }
                            .filter {
                                it == SalahStatus.ON_TIME ||
                                    it == SalahStatus.LATE_QAZA ||
                                    it == SalahStatus.EXEMPT
                            }

                        val dotColor = when {
                            loggedStatuses.isEmpty() -> null
                            loggedStatuses.all { it == SalahStatus.EXEMPT } -> StatusExempt
                            loggedStatuses.any { it == SalahStatus.LATE_QAZA } -> StatusLate
                            else -> StatusOnTime
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    when {
                                        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                        isToday -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                                        else -> Color.Transparent
                                    }
                                )
                                .clickable { selectedDateKey = dateKey },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "$dayNum",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (isToday && !isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                if (dotColor != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                } else {
                                    Spacer(modifier = Modifier.height(5.dp))
                                }
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.size(38.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        val selectedDayLogs = salahLogs[selectedDateKey] ?: emptyMap()
        val selectedDayStatuses = PrayerName.ORDERED.map { p ->
            SalahStatus.fromValue(selectedDayLogs[p.displayName])
        }
        val dayOnTimeCount = selectedDayStatuses.count { it == SalahStatus.ON_TIME }
        val dayLateQazaCount = selectedDayStatuses.count { it == SalahStatus.LATE_QAZA }
        val dayExemptCount = selectedDayStatuses.count { it == SalahStatus.EXEMPT }
        val dayChooseCount = selectedDayStatuses.count { it == SalahStatus.BLANK }

        // Selected Date Header & Day Breakdown Summary
        Text(
            text = "${strings.prayersOnDatePrefix} $selectedDateKey",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = buildString {
                append("${strings.statusOnTime}: $dayOnTimeCount  •  ${strings.statusLateQaza}: $dayLateQazaCount")
                if (dayExemptCount > 0) {
                    append("  •  ${strings.statusExempt}: $dayExemptCount")
                }
                append("  •  ${strings.statusChoose}: $dayChooseCount")
            },
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        PrayerName.entries.forEach { prayer ->
            val statusStr = selectedDayLogs[prayer.displayName]
            val currentStatus = SalahStatus.fromValue(statusStr)

            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.prayerDisplayName(prayer.displayName),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                    )
                    StatusPillSelector(
                        status = currentStatus,
                        onSelectStatus = { newSt ->
                            onSetPrayerStatus(selectedDateKey, prayer.displayName, newSt)
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

/** The five fixed statistics about the logged prayers: best and weakest prayer, best and hardest weekday, overall. */
fun generateFixedSalahInsights(
    salahLogs: Map<String, Map<String, String>>,
    strings: AppStrings
): List<FixedSalahInsight> {
    val byPrayer = PrayerName.ORDERED.associateWith { Tally() }
    val byWeekday = (Calendar.SUNDAY..Calendar.SATURDAY).associateWith { Tally() }
    val overall = Tally()
    var trackedDays = 0
    var fullDays = 0

    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    for ((dateKey, dayMap) in salahLogs) {
        val date = try { sdf.parse(dateKey) } catch (_: Exception) { null }
        val weekday = date?.let { byWeekday[Calendar.getInstance().apply { time = it }.get(Calendar.DAY_OF_WEEK)] }
        val day = Tally()
        for (prayer in PrayerName.ORDERED) {
            val tallies = listOfNotNull(byPrayer.getValue(prayer), weekday, overall, day)
            when (SalahStatus.fromValue(dayMap[prayer.displayName])) {
                SalahStatus.ON_TIME -> tallies.forEach { it.onTime++ }
                SalahStatus.LATE_QAZA -> tallies.forEach { it.late++ }
                SalahStatus.BLANK, SalahStatus.EXEMPT -> {}
            }
        }
        if (day.total > 0) trackedDays++
        if (day.onTime == PrayerName.ORDERED.size) fullDays++
    }

    val weekdayNames = DateFormatSymbols.getInstance(strings.locale).weekdays

    fun <K> best(title: String, tallies: Map<K, Tally>, nameOf: (K) -> String): FixedSalahInsight {
        val (key, tally) = tallies.entries.filter { it.value.onTime > 0 }
            .maxWithOrNull(compareBy({ it.value.onTimeRate }, { it.value.onTime }))
            ?: return FixedSalahInsight(title, strings.noDataYet, StatusOnTime)
        return FixedSalahInsight(
            title = "$title: ${nameOf(key)}",
            description = strings.onTimeStat.fill(
                "rate" to tally.onTimeRate, "count" to tally.onTime, "total" to tally.total
            ),
            accentColor = StatusOnTime
        )
    }

    fun <K> hardest(title: String, tallies: Map<K, Tally>, nameOf: (K) -> String): FixedSalahInsight {
        val (key, tally) = tallies.entries.filter { it.value.late > 0 }
            .maxWithOrNull(compareBy({ it.value.late }, { it.value.late * 100 / it.value.total }))
            ?: return if (overall.total > 0) {
                FixedSalahInsight(title, strings.allOnTime.fill("total" to overall.total), StatusOnTime)
            } else {
                FixedSalahInsight(title, strings.noDataYet, StatusLate)
            }
        return FixedSalahInsight(
            title = "$title: ${nameOf(key)}",
            description = strings.lateStat.fill("count" to tally.late, "total" to tally.total),
            accentColor = StatusLate
        )
    }

    return listOf(
        best(strings.bestPrayerTitle, byPrayer) { strings.prayerDisplayName(it.displayName) },
        hardest(strings.worstPrayerTitle, byPrayer) { strings.prayerDisplayName(it.displayName) },
        best(strings.bestDayTitle, byWeekday) { weekdayNames[it] },
        hardest(strings.worstDayTitle, byWeekday) { weekdayNames[it] },
        FixedSalahInsight(
            title = strings.overallTitle,
            description = if (overall.total == 0) strings.noDataYet else strings.overallStat.fill(
                "days" to trackedDays,
                "onTime" to overall.onTime,
                "late" to overall.late,
                "rate" to overall.onTimeRate,
                "full" to fullDays
            ),
            accentColor = StatusExempt
        )
    )
}

private class Tally(var onTime: Int = 0, var late: Int = 0) {
    val total get() = onTime + late
    val onTimeRate get() = if (total == 0) 0 else onTime * 100 / total
}

data class SalahCounts(val onTime: Int, val lateQaza: Int)

/**
 * Calculates On Time and Late/Qaza counts for the selected period (Daily, Weekly, Monthly, Yearly).
 * Strictly counts only ON_TIME and LATE_QAZA; EXEMPT and BLANK ("Choose") prayers are excluded.
 */
fun calculateSalahCounts(
    salahLogs: Map<String, Map<String, String>>,
    period: String
): SalahCounts {
    var onTime = 0
    var lateQaza = 0

    val todayMidnight = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val currentYear = todayMidnight.get(Calendar.YEAR)
    val currentMonth = todayMidnight.get(Calendar.MONTH) + 1
    val currentDay = todayMidnight.get(Calendar.DAY_OF_MONTH)

    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    for ((dateKey, dayMap) in salahLogs) {
        val date = try { sdf.parse(dateKey) } catch (_: Exception) { null } ?: continue
        val cal = Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val daysDiff = ((todayMidnight.timeInMillis - cal.timeInMillis) / (24L * 60L * 60L * 1000L)).toInt()

        val matches = when (period) {
            "Daily" -> y == currentYear && m == currentMonth && d == currentDay
            "Weekly" -> daysDiff in 0..6
            "Monthly" -> y == currentYear && m == currentMonth
            "Yearly" -> y == currentYear || daysDiff in 0..364
            else -> y == currentYear && m == currentMonth && d == currentDay
        }

        if (matches) {
            for (statusStr in dayMap.values) {
                when (SalahStatus.fromValue(statusStr)) {
                    SalahStatus.ON_TIME -> onTime++
                    SalahStatus.LATE_QAZA -> lateQaza++
                    SalahStatus.BLANK, SalahStatus.EXEMPT -> {
                        // Exempt days/prayers and Choose (unlogged) prayers are excluded from calculation
                    }
                }
            }
        }
    }

    return SalahCounts(onTime, lateQaza)
}
