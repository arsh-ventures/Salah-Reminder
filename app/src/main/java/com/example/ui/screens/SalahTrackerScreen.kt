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
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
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
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.theme.StatusExempt
import com.example.ui.theme.StatusLate
import com.example.ui.theme.StatusOnTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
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
    val fixedInsights = remember(salahLogs, todayKey) {
        generateFixedSalahInsights(salahLogs)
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
                                contentDescription = "Select Period",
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
                            contentDescription = "Salah Insights",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Insights",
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
                            contentDescription = "Open Calendar",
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
                            "${strings.onTimeRateLabel} (${strings.periodDisplayName(period)} • Paused)"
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
                        text = "Salah Insights (From Your History)",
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
                                text = "Salah Tracker Insights",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "100% local database statistics • No AI used",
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
                        Icon(Icons.Default.Close, contentDescription = "Close Insights")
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
    val pillLabel = when (status) {
        SalahStatus.BLANK -> strings.statusChoose.ifBlank { "Choose" }
        SalahStatus.EXEMPT -> strings.statusExempt.ifBlank { "Exempt" }
        else -> strings.statusDisplayName(status)
    }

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
                        text = { Text("⚪ Reset (${strings.statusChoose})", fontWeight = FontWeight.Normal) },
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
        SimpleDateFormat("MMMM", Locale.getDefault()).format(currentCalendar.time)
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
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Month")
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
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next Month")
                }
            }

            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Weekday header
        val weekdays = listOf("S", "M", "T", "W", "T", "F", "S")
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

/**
 * Generates 5 deterministic, local-database-driven insights (2-3 lines each, zero AI)
 * analyzing which prayer is most On Time, which prayer is missed/delayed most,
 * which weekday has the most timely namaz, which weekday has the most missed namaz,
 * and overall consistency.
 */
fun generateFixedSalahInsights(
    salahLogs: Map<String, Map<String, String>>
): List<FixedSalahInsight> {
    val prayerOnTime = mutableMapOf<String, Int>()
    val prayerLate = mutableMapOf<String, Int>()
    PrayerName.ORDERED.forEach {
        prayerOnTime[it.displayName] = 0
        prayerLate[it.displayName] = 0
    }

    val weekdayNames = mapOf(
        Calendar.SUNDAY to "Sunday",
        Calendar.MONDAY to "Monday",
        Calendar.TUESDAY to "Tuesday",
        Calendar.WEDNESDAY to "Wednesday",
        Calendar.THURSDAY to "Thursday",
        Calendar.FRIDAY to "Friday",
        Calendar.SATURDAY to "Saturday"
    )
    val dayOnTime = mutableMapOf<Int, Int>()
    val dayLate = mutableMapOf<Int, Int>()
    for (d in Calendar.SUNDAY..Calendar.SATURDAY) {
        dayOnTime[d] = 0
        dayLate[d] = 0
    }

    var totalOnTime = 0
    var totalLate = 0
    var trackedDaysCount = 0
    var perfectFiveDaysCount = 0

    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    for ((dateKey, dayMap) in salahLogs) {
        val parsedDate = try { sdf.parse(dateKey) } catch (_: Exception) { null }
        val dayOfWeek = if (parsedDate != null) {
            Calendar.getInstance().apply { time = parsedDate }.get(Calendar.DAY_OF_WEEK)
        } else {
            null
        }

        var dayHasTrackedPrayer = false
        var dayOnTimeForThisDate = 0

        for (prayer in PrayerName.ORDERED) {
            val status = SalahStatus.fromValue(dayMap[prayer.displayName])
            when (status) {
                SalahStatus.ON_TIME -> {
                    prayerOnTime[prayer.displayName] = (prayerOnTime[prayer.displayName] ?: 0) + 1
                    if (dayOfWeek != null) {
                        dayOnTime[dayOfWeek] = (dayOnTime[dayOfWeek] ?: 0) + 1
                    }
                    totalOnTime++
                    dayOnTimeForThisDate++
                    dayHasTrackedPrayer = true
                }
                SalahStatus.LATE_QAZA -> {
                    prayerLate[prayer.displayName] = (prayerLate[prayer.displayName] ?: 0) + 1
                    if (dayOfWeek != null) {
                        dayLate[dayOfWeek] = (dayLate[dayOfWeek] ?: 0) + 1
                    }
                    totalLate++
                    dayHasTrackedPrayer = true
                }
                SalahStatus.BLANK, SalahStatus.EXEMPT -> {}
            }
        }

        if (dayHasTrackedPrayer) {
            trackedDaysCount++
        }
        if (dayOnTimeForThisDate == 5) {
            perfectFiveDaysCount++
        }
    }

    val insights = mutableListOf<FixedSalahInsight>()

    // 1. Most Timely Prayer (e.g. "Your Dhuhr is on time most consistently")
    val bestPrayerEntry = PrayerName.ORDERED.map { p ->
        val name = p.displayName
        val ot = prayerOnTime[name] ?: 0
        val lq = prayerLate[name] ?: 0
        val total = ot + lq
        val rate = if (total > 0) (ot * 100) / total else -1
        Triple(name, ot, Pair(total, rate))
    }.filter { it.second > 0 }
        .maxWithOrNull(compareBy<Triple<String, Int, Pair<Int, Int>>> { it.third.second }.thenBy { it.second })

    if (bestPrayerEntry != null) {
        val pName = bestPrayerEntry.first
        val ot = bestPrayerEntry.second
        val total = bestPrayerEntry.third.first
        val rate = bestPrayerEntry.third.second
        insights.add(
            FixedSalahInsight(
                title = "Most Timely Prayer: $pName",
                description = "Your $pName prayer is on time most consistently with a $rate% On-Time rate ($ot of $total logged).\nKeep anchoring your daily routine around $pName to strengthen all five prayers.",
                accentColor = StatusOnTime
            )
        )
    } else {
        insights.add(
            FixedSalahInsight(
                title = "Most Timely Prayer: Waiting for Logs",
                description = "Mark your daily prayers as On Time or Late/Qaza to see which prayer you offer most punctually.\nOnce logged, this insight will highlight your strongest daily salah.",
                accentColor = StatusOnTime
            )
        )
    }

    // 2. Most Missed / Delayed Prayer (e.g. "You are missing Fajr / Asr more")
    val mostMissedPrayer = PrayerName.ORDERED.map { p ->
        val name = p.displayName
        val ot = prayerOnTime[name] ?: 0
        val lq = prayerLate[name] ?: 0
        val total = ot + lq
        val lateRate = if (total > 0) (lq * 100) / total else 0
        Triple(name, lq, Pair(total, lateRate))
    }.filter { it.second > 0 }
        .maxWithOrNull(compareBy<Triple<String, Int, Pair<Int, Int>>> { it.second }.thenBy { it.third.second })

    if (mostMissedPrayer != null) {
        val pName = mostMissedPrayer.first
        val lq = mostMissedPrayer.second
        val total = mostMissedPrayer.third.first
        val lateRate = mostMissedPrayer.third.second
        insights.add(
            FixedSalahInsight(
                title = "Prayer Needing Focus: $pName",
                description = "You are missing or praying $pName Late/Qaza more often than other prayers ($lq of $total logged, $lateRate% late).\nTry preparing 10 minutes before the $pName Azaan alarm so you catch it on time.",
                accentColor = StatusLate
            )
        )
    } else if (totalOnTime > 0) {
        insights.add(
            FixedSalahInsight(
                title = "Zero Missed Prayers Logged",
                description = "MashaAllah, you have 0 Late/Qaza prayers across all $totalOnTime tracked prayers.\nEvery logged salah in your database has been offered On Time.",
                accentColor = StatusOnTime
            )
        )
    } else {
        insights.add(
            FixedSalahInsight(
                title = "Most Missed Prayer Analysis",
                description = "No Late/Qaza prayers have been recorded in your tracker database yet.\nIf you miss or delay Fajr, Asr, or any other salah, it will be pinpointed here.",
                accentColor = StatusLate
            )
        )
    }

    // 3. Best Day of the Week (Most Timely Namaz Day)
    val bestWeekday = (Calendar.SUNDAY..Calendar.SATURDAY).map { dayInt ->
        val ot = dayOnTime[dayInt] ?: 0
        val lq = dayLate[dayInt] ?: 0
        val total = ot + lq
        val rate = if (total > 0) (ot * 100) / total else -1
        Triple(weekdayNames[dayInt] ?: "Friday", ot, Pair(total, rate))
    }.filter { it.second > 0 }
        .maxWithOrNull(compareBy<Triple<String, Int, Pair<Int, Int>>> { it.third.second }.thenBy { it.second })

    if (bestWeekday != null) {
        val dName = bestWeekday.first
        val ot = bestWeekday.second
        val total = bestWeekday.third.first
        val rate = bestWeekday.third.second
        insights.add(
            FixedSalahInsight(
                title = "Most Timely Namaz Day: $dName",
                description = "$dName is your best day of the week with $rate% of logged prayers offered On Time ($ot of $total prayers).\nYour routine on ${dName}s sets a great benchmark for the rest of the week.",
                accentColor = StatusOnTime
            )
        )
    } else {
        insights.add(
            FixedSalahInsight(
                title = "Most Timely Day of the Week",
                description = "Track your prayers across a few days to discover which day of the week you pray most on time.\nYour strongest weekday pattern will appear here automatically.",
                accentColor = StatusOnTime
            )
        )
    }

    // 4. Day Missing Namaz Most (Most Challenging Day of the Week)
    val worstWeekday = (Calendar.SUNDAY..Calendar.SATURDAY).map { dayInt ->
        val ot = dayOnTime[dayInt] ?: 0
        val lq = dayLate[dayInt] ?: 0
        val total = ot + lq
        val lateRate = if (total > 0) (lq * 100) / total else 0
        Triple(weekdayNames[dayInt] ?: "Monday", lq, Pair(total, lateRate))
    }.filter { it.second > 0 }
        .maxWithOrNull(compareBy<Triple<String, Int, Pair<Int, Int>>> { it.second }.thenBy { it.third.second })

    if (worstWeekday != null) {
        val dName = worstWeekday.first
        val lq = worstWeekday.second
        val total = worstWeekday.third.first
        insights.add(
            FixedSalahInsight(
                title = "Most Challenging Day: $dName",
                description = "You miss or delay namaz most frequently on ${dName}s ($lq Late/Qaza out of $total logged prayers).\nKeep extra attention on your $dName schedule so busy hours don't delay your salah.",
                accentColor = StatusLate
            )
        )
    } else {
        insights.add(
            FixedSalahInsight(
                title = "Most Challenging Day of the Week",
                description = "No weekday shows recurring Late/Qaza prayers in your database so far.\nKeep logging daily responses from the 30-minute tracker notification to monitor weekly trends.",
                accentColor = StatusExempt
            )
        )
    }

    // 5. Overall Consistency & Full 5/5 On-Time Days Summary
    val totalLoggedPrayers = totalOnTime + totalLate
    val overallRate = if (totalLoggedPrayers > 0) (totalOnTime * 100) / totalLoggedPrayers else 0
    insights.add(
        FixedSalahInsight(
            title = "Overall Consistency & Full Days",
            description = "Across $trackedDaysCount tracked day(s), you logged $totalOnTime On Time and $totalLate Late/Qaza prayers ($overallRate% punctuality).\nYou completed all 5 daily prayers On Time on $perfectFiveDaysCount day(s) in your local history.",
            accentColor = StatusExempt
        )
    )

    return insights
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
