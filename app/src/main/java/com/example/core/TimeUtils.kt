package com.example.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Timezone utilities storing UTC internally and defaulting display to EAT (UTC+3).
 * Uses java.util.TimeZone for DST-safe handling across API 24+.
 */
object TimeUtils {
    const val DEFAULT_TIMEZONE_ID = "Africa/Nairobi" // EAT (UTC+3), no DST
    const val UTC_ID = "UTC"

    fun availableTimezones(): List<Pair<String, String>> = listOf(
        "Africa/Nairobi" to "EAT (UTC+3)",
        "UTC" to "UTC (UTC+0)",
        "Europe/London" to "London (GMT/BST)",
        "America/New_York" to "New York (EST/EDT)",
        "Asia/Tokyo" to "Tokyo (JST)",
        "Australia/Sydney" to "Sydney (AEST/AEDT)",
        "Asia/Dubai" to "Dubai (GST, UTC+4)"
    )

    fun formatDateTime(epochMs: Long, tzId: String = DEFAULT_TIMEZONE_ID): String {
        if (epochMs <= 0L) return "N/A"
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(tzId)
        return fmt.format(Date(epochMs))
    }

    fun formatTimeOnly(epochMs: Long, tzId: String = DEFAULT_TIMEZONE_ID): String {
        if (epochMs <= 0L) return "N/A"
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(tzId)
        return fmt.format(Date(epochMs))
    }

    fun formatTimeWithSeconds(epochMs: Long, tzId: String = DEFAULT_TIMEZONE_ID): String {
        if (epochMs <= 0L) return "N/A"
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(tzId)
        return fmt.format(Date(epochMs))
    }

    fun formatShortDate(epochMs: Long, tzId: String = DEFAULT_TIMEZONE_ID): String {
        if (epochMs <= 0L) return "N/A"
        val fmt = SimpleDateFormat("MMM dd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(tzId)
        return fmt.format(Date(epochMs))
    }

    fun formatFullUtc(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone(UTC_ID)
        return fmt.format(Date(epochMs))
    }

    fun tzShortLabel(tzId: String): String {
        return when (tzId) {
            "Africa/Nairobi" -> "EAT"
            "UTC" -> "UTC"
            else -> TimeZone.getTimeZone(tzId).getDisplayName(false, TimeZone.SHORT, Locale.US)
        }
    }

    fun formatDurationMinutes(totalMinutes: Long): String {
        val safe = totalMinutes.coerceAtLeast(0L)
        val hours = safe / 60
        val mins = safe % 60
        return if (hours > 0) "${hours}h ${mins}m" else "${mins}m"
    }

    /**
     * Converts a local wall-clock hour/minute inside [sourceTzId] for the UTC date of [referenceMs]
     * into epoch milliseconds, accurately respecting Daylight Saving Time rules.
     */
    fun localHourToEpochMs(referenceMs: Long, sourceTzId: String, hour: Int, minute: Int = 0): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(sourceTzId))
        cal.timeInMillis = referenceMs
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
