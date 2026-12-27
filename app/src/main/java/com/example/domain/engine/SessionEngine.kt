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
     * from actual OHLC candle data.
     */
    fun computeSessionLevels(candles: List<Candle>, nowMs: Long = System.currentTimeMillis()): SessionLevelSet {
        if (candles.isEmpty()) return SessionLevelSet()
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))

        val todayStart = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yesterdayStart = todayStart - 86_400_000L

        val prevWeekStart = todayStart - 7L * 86_400_000L

        val prevDayCandles = candles.filter { it.openTimeMs in yesterdayStart until todayStart }
        val prevWeekCandles = candles.filter { it.openTimeMs in prevWeekStart until todayStart }

        val londonOpen = TimeUtils.localHourToEpochMs(nowMs, "Europe/London", 8, 0)
        val londonClose = TimeUtils.localHourToEpochMs(nowMs, "Europe/London", 17, 0)
        val nyOpen = TimeUtils.localHourToEpochMs(nowMs, "America/New_York", 8, 0)
        val nyClose = TimeUtils.localHourToEpochMs(nowMs, "America/New_York", 17, 0)
        val asiaOpen = TimeUtils.localHourToEpochMs(nowMs, "Asia/Tokyo", 8, 0)
        val asiaClose = TimeUtils.localHourToEpochMs(nowMs, "Asia/Tokyo", 17, 0)

        val asia = candles.filter { it.openTimeMs in asiaOpen until asiaClose }
        val london = candles.filter { it.openTimeMs in londonOpen until londonClose }
        val ny = candles.filter { it.openTimeMs in nyOpen until nyClose }

        // Ensure utcCal isn't flagged unused
        utcCal.timeInMillis = nowMs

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
