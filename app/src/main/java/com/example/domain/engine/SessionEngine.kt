package com.example.domain.engine

import com.example.core.TimeUtils
import com.example.data.model.Candle
import com.example.data.model.SessionLevelSet
import java.util.Calendar
import java.util.TimeZone

data class TradingSessionDef(
    val name: String,
    val sourceTzId: String,
    val openHourLocal: Int,
    val closeHourLocal: Int
)

data class TradingSessionStatus(
    val name: String,
    val sourceTzId: String,
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val active: Boolean,
    val minutesUntilTransition: Long,
    val transitionLabel: String
)

data class KillzoneDef(
    val name: String,
    val description: String,
    val sourceTzId: String,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int
)

data class KillzoneStatus(
    val name: String,
    val description: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val active: Boolean,
    val minutesUntilTransition: Long,
    val transitionLabel: String
)

/**
 * DST-accurate forex/global trading sessions using java.util.TimeZone IANA IDs.
 * Never hardcodes London/New York UTC offsets.
 */
object SessionEngine {
    val sessions = listOf(
        TradingSessionDef("Sydney", "Australia/Sydney", openHourLocal = 7, closeHourLocal = 16),
        TradingSessionDef("Tokyo", "Asia/Tokyo", openHourLocal = 9, closeHourLocal = 18),
        TradingSessionDef("London", "Europe/London", openHourLocal = 8, closeHourLocal = 17),
        TradingSessionDef("New York", "America/New_York", openHourLocal = 8, closeHourLocal = 17)
    )

    val killzones = listOf(
        KillzoneDef("Asian Range", "Liquidity buildup & range setting", "America/New_York", 20, 0, 24, 0),
        KillzoneDef("London Open Killzone", "High-probability London sweep & MSS", "America/New_York", 2, 0, 5, 0),
        KillzoneDef("NY AM Killzone", "Peak FX & Indices expansion window", "America/New_York", 8, 30, 11, 0),
        KillzoneDef("NY PM Killzone", "Afternoon continuation / reversal window", "America/New_York", 13, 30, 16, 0)
    )

    fun isFxWeekendClosed(nowMs: Long = System.currentTimeMillis()): Boolean {
        val ny = Calendar.getInstance(TimeZone.getTimeZone("America/New_York")).apply {
            timeInMillis = nowMs
        }
        val day = ny.get(Calendar.DAY_OF_WEEK)
        val minsOfDay = ny.get(Calendar.HOUR_OF_DAY) * 60 + ny.get(Calendar.MINUTE)
        return when (day) {
            Calendar.SATURDAY -> true
            Calendar.FRIDAY -> minsOfDay >= 17 * 60
            Calendar.SUNDAY -> minsOfDay < 17 * 60
            else -> false
        }
    }

    fun evaluateKillzones(nowMs: Long = System.currentTimeMillis()): List<KillzoneStatus> {
        val weekendClosed = isFxWeekendClosed(nowMs)
        return killzones.map { kz ->
            val startMs = TimeUtils.localHourToEpochMs(nowMs, kz.sourceTzId, kz.startHour, kz.startMinute)
            val endMs = if (kz.endHour >= 24) {
                TimeUtils.localHourToEpochMs(nowMs, kz.sourceTzId, 0, 0) + 86_400_000L
            } else {
                TimeUtils.localHourToEpochMs(nowMs, kz.sourceTzId, kz.endHour, kz.endMinute)
            }
            val nyCal = Calendar.getInstance(TimeZone.getTimeZone(kz.sourceTzId)).apply { timeInMillis = nowMs }
            val dayOfWeek = nyCal.get(Calendar.DAY_OF_WEEK)
            val active = !weekendClosed && nowMs in startMs until endMs &&
                (dayOfWeek in Calendar.MONDAY..Calendar.FRIDAY || (dayOfWeek == Calendar.SUNDAY && kz.startHour >= 17))

            val (mins, label) = when {
                active -> ((endMs - nowMs) / 60_000L) to "Ends in"
                !weekendClosed && nowMs < startMs -> ((startMs - nowMs) / 60_000L) to "Starts in"
                else -> {
                    val nextDay = Calendar.getInstance(TimeZone.getTimeZone(kz.sourceTzId)).apply {
                        timeInMillis = startMs
                        add(Calendar.DAY_OF_YEAR, 1)
                        while (get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                            (get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY && kz.startHour < 17) ||
                            (get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY && kz.startHour >= 17)
                        ) {
                            add(Calendar.DAY_OF_YEAR, 1)
                        }
                    }
                    ((nextDay.timeInMillis - nowMs) / 60_000L) to "Starts in"
                }
            }

            KillzoneStatus(
                name = kz.name,
                description = kz.description,
                startTimeMs = startMs,
                endTimeMs = endMs,
                active = active,
                minutesUntilTransition = mins.coerceAtLeast(0L),
                transitionLabel = label
            )
        }
    }

    fun evaluateSessions(nowMs: Long = System.currentTimeMillis()): List<TradingSessionStatus> {
        return sessions.map { def ->
            val cal = Calendar.getInstance(TimeZone.getTimeZone(def.sourceTzId))
            cal.timeInMillis = nowMs
            val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
            val openMs = TimeUtils.localHourToEpochMs(nowMs, def.sourceTzId, def.openHourLocal, 0)
            val closeMs = TimeUtils.localHourToEpochMs(nowMs, def.sourceTzId, def.closeHourLocal, 0)

            val weekday = dayOfWeek in Calendar.MONDAY..Calendar.FRIDAY
            val active = weekday && nowMs in openMs until closeMs

            val (mins, label) = when {
                active -> ((closeMs - nowMs) / 60_000L) to "Closes in"
                nowMs < openMs && weekday -> ((openMs - nowMs) / 60_000L) to "Opens in"
                else -> {
                    val nextDay = Calendar.getInstance(TimeZone.getTimeZone(def.sourceTzId)).apply {
                        timeInMillis = openMs
                        add(Calendar.DAY_OF_YEAR, 1)
                        while (get(Calendar.DAY_OF_WEEK) !in Calendar.MONDAY..Calendar.FRIDAY) {
                            add(Calendar.DAY_OF_YEAR, 1)
                        }
                    }
                    ((nextDay.timeInMillis - nowMs) / 60_000L) to "Opens in"
                }
            }

            TradingSessionStatus(
                name = def.name,
                sourceTzId = def.sourceTzId,
                openTimeMs = openMs,
                closeTimeMs = closeMs,
                active = active,
                minutesUntilTransition = mins.coerceAtLeast(0L),
                transitionLabel = label
            )
        }
    }

    fun activeOverlaps(statuses: List<TradingSessionStatus>): List<String> {
        val activeNames = statuses.filter { it.active }.map { it.name }
        val overlaps = mutableListOf<String>()
        if ("London" in activeNames && "New York" in activeNames) overlaps += "London / New York Overlap"
        if ("Tokyo" in activeNames && "London" in activeNames) overlaps += "Tokyo / London Overlap"
        if ("Sydney" in activeNames && "Tokyo" in activeNames) overlaps += "Sydney / Tokyo Overlap"
        return overlaps
    }

    /**
     * Computes Asian, London, New York session highs/lows plus PDH/PDL/PWH/PWL
     * from actual OHLC candle data using institutional 5:00 PM New York FX rollover.
     */
    fun computeSessionLevels(candles: List<Candle>, nowMs: Long = System.currentTimeMillis()): SessionLevelSet {
        if (candles.isEmpty()) return SessionLevelSet()
        val nyTz = TimeZone.getTimeZone("America/New_York")

        // Institutional FX trading day rolls over at 17:00 America/New_York.
        val todayRollover = Calendar.getInstance(nyTz).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 17)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis > nowMs) {
                add(Calendar.DAY_OF_YEAR, -1)
            }
        }
        val currentDayStart = todayRollover.timeInMillis
        val prevDayStart = Calendar.getInstance(nyTz).apply {
            timeInMillis = currentDayStart
            add(Calendar.DAY_OF_YEAR, -1)
            // Skip Saturday/Sunday dead window to grab Friday's real session
            while (get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY) {
                add(Calendar.DAY_OF_YEAR, -1)
            }
        }.timeInMillis

        // True prior trading week: previous Sunday 17:00 NY -> this Sunday 17:00 NY
        val thisWeekStart = Calendar.getInstance(nyTz).apply {
            timeInMillis = currentDayStart
            while (get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY) {
                add(Calendar.DAY_OF_YEAR, -1)
            }
            set(Calendar.HOUR_OF_DAY, 17)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val prevWeekStart = thisWeekStart - 7L * 86_400_000L

        val prevDayCandles = candles.filter { it.openTimeMs in prevDayStart until currentDayStart }
        val prevWeekCandles = candles.filter { it.openTimeMs in prevWeekStart until thisWeekStart }

        fun latestWindow(tzId: String, startHour: Int, endHour: Int): Pair<Long, Long> {
            var start = TimeUtils.localHourToEpochMs(nowMs, tzId, startHour, 0)
            var end = TimeUtils.localHourToEpochMs(nowMs, tzId, endHour, 0)
            if (end <= start) end += 86_400_000L
            // If current session hasn't opened yet, look back to the most recent completed session
            if (nowMs < start) {
                start -= 86_400_000L
                end -= 86_400_000L
            }
            return start to end
        }

        val (asiaOpen, asiaClose) = latestWindow("Asia/Tokyo", 8, 17)
        val (londonOpen, londonClose) = latestWindow("Europe/London", 8, 17)
        val (nyOpen, nyClose) = latestWindow("America/New_York", 8, 17)

        val asia = candles.filter { it.openTimeMs in asiaOpen until asiaClose }
        val london = candles.filter { it.openTimeMs in londonOpen until londonClose }
        val ny = candles.filter { it.openTimeMs in nyOpen until nyClose }

        return SessionLevelSet(
            asianHigh = asia.maxOfOrNull { it.high },
            asianLow = asia.minOfOrNull { it.low },
            londonHigh = london.maxOfOrNull { it.high },
            londonLow = london.minOfOrNull { it.low },
            newYorkHigh = ny.maxOfOrNull { it.high },
            newYorkLow = ny.minOfOrNull { it.low },
            previousDayHigh = prevDayCandles.maxOfOrNull { it.high },
            previousDayLow = prevDayCandles.minOfOrNull { it.low },
            previousWeekHigh = prevWeekCandles.maxOfOrNull { it.high },
            previousWeekLow = prevWeekCandles.minOfOrNull { it.low }
        )
    }
}
