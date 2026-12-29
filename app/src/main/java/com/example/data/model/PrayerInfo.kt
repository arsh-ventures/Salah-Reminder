package com.example.data.model

import java.util.Locale

enum class PrayerName(val displayName: String) {
    FAJR("Fajr"),
    DHUHR("Dhuhr"),
    ASR("Asr"),
    MAGHRIB("Maghrib"),
    ISHA("Isha");

    companion object {
        val ORDERED = listOf(FAJR, DHUHR, ASR, MAGHRIB, ISHA)

        fun fromString(str: String): PrayerName? {
            return entries.firstOrNull { it.displayName.equals(str, ignoreCase = true) || it.name.equals(str, ignoreCase = true) }
        }
    }
}

enum class SalahStatus(val label: String) {
    BLANK("Choose"),
    ON_TIME("On Time"),
    LATE_QAZA("Late/Qaza"),
    EXEMPT("Exempt");

    companion object {
        fun fromValue(value: String?): SalahStatus {
            if (value.isNullOrBlank()) return BLANK
            return when {
                value.equals("ON_TIME", ignoreCase = true) || value.equals("On Time", ignoreCase = true) -> ON_TIME
                value.equals("LATE_QAZA", ignoreCase = true) ||
                    value.equals("Late/Qaza", ignoreCase = true) ||
                    value.equals("LATE", ignoreCase = true) ||
                    value.equals("Late", ignoreCase = true) ||
                    value.equals("MISSED", ignoreCase = true) ||
                    value.equals("Missed", ignoreCase = true) -> LATE_QAZA
                value.equals("EXEMPT", ignoreCase = true) || value.equals("Exempt", ignoreCase = true) -> EXEMPT
                else -> BLANK
            }
        }
    }
}

object PrayerTimeUtils {
    val defaultPrayerTimes: Map<String, String> = mapOf(
        PrayerName.FAJR.displayName to "05:15",
        PrayerName.DHUHR.displayName to "12:30",
        PrayerName.ASR.displayName to "15:45",
        PrayerName.MAGHRIB.displayName to "18:20",
        PrayerName.ISHA.displayName to "19:45"
    )

    fun formatDisplayTime(hhmm: String, is24Hour: Boolean): String {
        val parts = hhmm.split(":")
        if (parts.size != 2) return hhmm
        val hour = parts[0].toIntOrNull() ?: return hhmm
        val minute = parts[1].toIntOrNull() ?: return hhmm

        return if (is24Hour) {
            String.format(Locale.US, "%02d:%02d", hour, minute)
        } else {
            val period = if (hour >= 12) "PM" else "AM"
            val h12 = when {
                hour == 0 -> 12
                hour > 12 -> hour - 12
                else -> hour
            }
            String.format(Locale.US, "%02d:%02d %s", h12, minute, period)
        }
    }
}
