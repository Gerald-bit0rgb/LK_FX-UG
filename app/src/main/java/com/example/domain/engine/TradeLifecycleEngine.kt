package com.example.domain.engine

import com.example.core.FormatUtils
import com.example.data.model.JournalTrade
import com.example.data.model.MarketBias
import com.example.data.model.MarketQuote
import com.example.data.model.PriceAlert
import com.example.data.model.SessionLevelSet
import com.example.data.model.SupportedInstruments
import com.example.data.model.TradePlan
import com.example.data.network.EconomicEvent

data class EvaluatedPriceAlert(
    val livePrice: Double,
    val title: String,
    val message: String
)

enum class SignalMilestone(val label: String) {
    ENTRY_TRIGGERED("Entry Triggered"),
    TP1_HIT("SL Movement / Break-Even Signal (TP1 Hit)"),
    TP2_HIT("TP2 Target Reached"),
    SL_HIT("SL Hit — Setup Invalidated")
}

data class LifecycleNotificationEvent(
    val symbol: String,
    val milestone: SignalMilestone,
    val livePrice: Double,
    val plan: TradePlan
)

data class OpenTradeLiveStatus(
    val livePrice: Double?,
    val floatingPnlUsd: Double?,
    val liveRMultiple: Double?,
    val milestoneLabel: String?
)

object TradeLifecycleEngine {

    /**
     * Evaluates all PriceAlert conditions supported by Firestore rules:
     * CROSS_ABOVE, CROSS_BELOW, PCT_MOVE, SESSION_HIGH, SESSION_LOW, PDH, PDL.
     */
    fun evaluatePriceAlert(
        alert: PriceAlert,
        quote: MarketQuote?,
        sessionLevels: SessionLevelSet? = null
    ): EvaluatedPriceAlert? {
        val px = quote?.price?.takeIf { it > 0.0 } ?: return null
        val pxStr = FormatUtils.formatPrice(px, alert.symbol)
        return when (alert.condition.uppercase()) {
            "CROSS_ABOVE" -> {
                if (alert.targetValue > 0.0 && px >= alert.targetValue) {
                    val targetStr = FormatUtils.formatPrice(alert.targetValue, alert.symbol)
                    EvaluatedPriceAlert(px, "${alert.symbol} Price Alert Triggered", "Crossed above $targetStr at $pxStr")
                } else null
            }
            "CROSS_BELOW" -> {
                if (alert.targetValue > 0.0 && px <= alert.targetValue) {
                    val targetStr = FormatUtils.formatPrice(alert.targetValue, alert.symbol)
                    EvaluatedPriceAlert(px, "${alert.symbol} Price Alert Triggered", "Crossed below $targetStr at $pxStr")
                } else null
            }
            "PCT_MOVE" -> {
                val pct = quote.changePercent24h ?: return null
                val threshold = alert.targetValue
                if (threshold > 0.0 && kotlin.math.abs(pct) >= threshold) {
                    EvaluatedPriceAlert(
                        px,
                        "${alert.symbol} Volatility Alert",
                        "24h move ${FormatUtils.formatPercent(pct)} reached ${String.format(java.util.Locale.US, "%.2f%%", threshold)} threshold ($pxStr)"
                    )
                } else null
            }
            "PDH" -> {
                val level = sessionLevels?.previousDayHigh ?: alert.targetValue.takeIf { it > 0.0 } ?: return null
                if (px >= level) {
                    EvaluatedPriceAlert(
                        px,
                        "${alert.symbol} PDH Liquidity Sweep",
                        "Price hit Previous Day High ${FormatUtils.formatPrice(level, alert.symbol)} at $pxStr"
                    )
                } else null
            }
            "PDL" -> {
                val level = sessionLevels?.previousDayLow ?: alert.targetValue.takeIf { it > 0.0 } ?: return null
                if (px <= level) {
                    EvaluatedPriceAlert(
                        px,
                        "${alert.symbol} PDL Liquidity Sweep",
                        "Price hit Previous Day Low ${FormatUtils.formatPrice(level, alert.symbol)} at $pxStr"
                    )
                } else null
            }
            "SESSION_HIGH" -> {
                val level = listOfNotNull(
                    sessionLevels?.newYorkHigh,
                    sessionLevels?.londonHigh,
                    sessionLevels?.asianHigh
                ).maxOrNull() ?: quote.high24h ?: alert.targetValue.takeIf { it > 0.0 } ?: return null
                if (px >= level) {
                    EvaluatedPriceAlert(
                        px,
                        "${alert.symbol} Session High Sweep",
                        "Price swept Session High ${FormatUtils.formatPrice(level, alert.symbol)} at $pxStr"
                    )
                } else null
            }
            "SESSION_LOW" -> {
                val level = listOfNotNull(
                    sessionLevels?.newYorkLow,
                    sessionLevels?.londonLow,
                    sessionLevels?.asianLow
                ).minOrNull() ?: quote.low24h ?: alert.targetValue.takeIf { it > 0.0 } ?: return null
                if (px <= level) {
                    EvaluatedPriceAlert(
                        px,
                        "${alert.symbol} Session Low Sweep",
                        "Price swept Session Low ${FormatUtils.formatPrice(level, alert.symbol)} at $pxStr"
                    )
                } else null
            }
            else -> null
        }
    }

    /**
     * Stateful execution-order milestone evaluator:
     * NEVER fires TP1/TP2 alerts for a pending setup that was never filled in the entry zone.
     */
    fun evaluateStatefulMilestone(
        plan: TradePlan,
        livePrice: Double,
        entryFilled: Boolean,
        tp1AlreadyHit: Boolean = false
    ): SignalMilestone? {
        if (livePrice <= 0.0) return null
        return if (!entryFilled) {
            when (plan.direction) {
                MarketBias.BULLISH -> when {
                    livePrice <= plan.stopLoss -> SignalMilestone.SL_HIT
                    livePrice in plan.entryZoneLow..plan.entryZoneHigh -> SignalMilestone.ENTRY_TRIGGERED
                    else -> null
                }
                MarketBias.BEARISH -> when {
                    livePrice >= plan.stopLoss -> SignalMilestone.SL_HIT
                    livePrice in plan.entryZoneLow..plan.entryZoneHigh -> SignalMilestone.ENTRY_TRIGGERED
                    else -> null
                }
                else -> null
            }
        } else {
            val activeStop = if (tp1AlreadyHit) plan.entryMid else plan.stopLoss
            when (plan.direction) {
                MarketBias.BULLISH -> when {
                    livePrice <= activeStop -> SignalMilestone.SL_HIT
                    livePrice >= plan.takeProfit2 -> SignalMilestone.TP2_HIT
                    !tp1AlreadyHit && livePrice >= plan.takeProfit1 -> SignalMilestone.TP1_HIT
                    else -> null
                }
                MarketBias.BEARISH -> when {
                    livePrice >= activeStop -> SignalMilestone.SL_HIT
                    livePrice <= plan.takeProfit2 -> SignalMilestone.TP2_HIT
                    !tp1AlreadyHit && livePrice <= plan.takeProfit1 -> SignalMilestone.TP1_HIT
                    else -> null
                }
                else -> null
            }
        }
    }

    /**
     * Detects stacked correlated currency exposure (e.g., Long EURUSD + Long GBPUSD + Short USDCHF).
     * Returns a concise institutional risk warning if 2+ open trades share the same net currency bet.
     */
    fun evaluateCorrelationWarning(
        newSymbol: String,
        newDirection: MarketBias,
        openTrades: List<JournalTrade>
    ): String? {
        if (newDirection != MarketBias.BULLISH && newDirection != MarketBias.BEARISH) return null
        val newSym = newSymbol.uppercase()
        fun exposureMap(sym: String, isLong: Boolean): Map<String, Int> {
            val sign = if (isLong) 1 else -1
            return when {
                sym in setOf("XAUUSD", "PAXGUSDT", "SLV", "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT", "NAS100", "US30", "QQQ", "DIA") ->
                    mapOf("USD" to -sign)
                sym.length == 6 && sym.all { it.isLetter() } ->
                    mapOf(sym.substring(0, 3) to sign, sym.substring(3, 6) to -sign)
                else -> emptyMap()
            }
        }
        val newExp = exposureMap(newSym, newDirection == MarketBias.BULLISH)
        if (newExp.isEmpty()) return null
        val netByCurrency = mutableMapOf<String, Int>()
        openTrades.filter { it.status.equals("OPEN", ignoreCase = true) }.forEach { tr ->
            val exp = exposureMap(tr.symbol.uppercase(), tr.direction.equals("LONG", ignoreCase = true))
            exp.forEach { (ccy, v) -> netByCurrency[ccy] = (netByCurrency[ccy] ?: 0) + v }
        }
        val stacked = newExp.entries.firstOrNull { (ccy, delta) ->
            val existing = netByCurrency[ccy] ?: 0
            (existing > 0 && delta > 0) || (existing < 0 && delta < 0)
        } ?: return null
        val count = kotlin.math.abs((netByCurrency[stacked.key] ?: 0) + stacked.value)
        val side = if (stacked.value > 0) "LONG" else "SHORT"
        return "Correlated exposure: $count× stacked $side ${stacked.key} risk across open trades."
    }

    /** Daily max loss circuit breaker (default 3% of account equity). */
    fun isDailyLossLimitReached(
        trades: List<JournalTrade>,
        accountBalance: Double,
        maxDailyLossPct: Double = 3.0,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (accountBalance <= 0.0 || maxDailyLossPct <= 0.0) return false
        val dayStart = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("America/New_York")).apply {
            timeInMillis = nowMs
            set(java.util.Calendar.HOUR_OF_DAY, 17)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            if (timeInMillis > nowMs) add(java.util.Calendar.DAY_OF_YEAR, -1)
        }.timeInMillis
        val todayPnl = trades
            .filter { !it.status.equals("OPEN", ignoreCase = true) && (it.exitTimeMs ?: it.entryTimeMs) >= dayStart }
            .sumOf { it.actualPnl ?: 0.0 }
        return todayPnl <= -(accountBalance * (maxDailyLossPct / 100.0))
    }

    fun evaluatePlanMilestone(plan: TradePlan, livePrice: Double): SignalMilestone? {
        if (livePrice <= 0.0) return null
        return when (plan.direction) {
            MarketBias.BULLISH -> when {
                livePrice <= plan.stopLoss -> SignalMilestone.SL_HIT
                livePrice >= plan.takeProfit2 -> SignalMilestone.TP2_HIT
                livePrice >= plan.takeProfit1 -> SignalMilestone.TP1_HIT
                livePrice in plan.entryZoneLow..plan.entryZoneHigh -> SignalMilestone.ENTRY_TRIGGERED
                else -> null
            }
            MarketBias.BEARISH -> when {
                livePrice >= plan.stopLoss -> SignalMilestone.SL_HIT
                livePrice <= plan.takeProfit2 -> SignalMilestone.TP2_HIT
                livePrice <= plan.takeProfit1 -> SignalMilestone.TP1_HIT
                livePrice in plan.entryZoneLow..plan.entryZoneHigh -> SignalMilestone.ENTRY_TRIGGERED
                else -> null
            }
            else -> null
        }
    }

    fun evaluateOpenTrade(trade: JournalTrade, quotes: Map<String, MarketQuote>): OpenTradeLiveStatus {
        val quote = quotes[trade.symbol]
        val live = quote?.price ?: return OpenTradeLiveStatus(null, null, null, null)
        val inst = SupportedInstruments.bySymbol(trade.symbol)
        val rate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes) ?: 1.0
        val pnl = JournalAnalytics.calculatePnl(
            direction = trade.direction,
            entry = trade.entryPrice,
            exit = live,
            size = trade.positionSize,
            contractSize = inst.contractSize ?: 1.0,
            quoteToUsdRate = rate
        )
        val rMult = JournalAnalytics.calculateRMultiple(trade.direction, trade.entryPrice, trade.stopLoss, live)
        val isLong = trade.direction.equals("LONG", ignoreCase = true)
        val milestone = when {
            isLong && trade.takeProfit > 0 && live >= trade.takeProfit -> "TP HIT"
            !isLong && trade.takeProfit > 0 && live <= trade.takeProfit -> "TP HIT"
            isLong && trade.stopLoss > 0 && live <= trade.stopLoss -> "SL HIT"
            !isLong && trade.stopLoss > 0 && live >= trade.stopLoss -> "SL HIT"
            rMult != null && rMult >= 1.0 -> "+${String.format(java.util.Locale.US, "%.1f", rMult)}R (BE safe)"
            else -> null
        }
        return OpenTradeLiveStatus(live, pnl, rMult, milestone)
    }

    fun findUpcomingNewsWarning(
        symbol: String,
        events: List<EconomicEvent>,
        nowMs: Long = System.currentTimeMillis()
    ): String? {
        if (events.isEmpty()) return null
        val currencies = currenciesForSymbol(symbol)
        if (currencies.isEmpty()) return null
        val windowStart = nowMs - 15 * 60_000L
        val windowEnd = nowMs + 90 * 60_000L

        val upcoming = events
            .filter { it.impact.equals("High", ignoreCase = true) && it.country.uppercase() in currencies }
            .filter { it.timestampMs in windowStart..windowEnd }
            .minByOrNull { kotlin.math.abs(it.timestampMs - nowMs) }
            ?: return null

        val diffMin = (upcoming.timestampMs - nowMs) / 60_000L
        return if (diffMin >= 0) {
            "High-impact ${upcoming.country} news in ${diffMin}m: ${upcoming.title}"
        } else {
            "High-impact ${upcoming.country} news released ${-diffMin}m ago: ${upcoming.title}"
        }
    }

    fun currenciesForSymbol(symbol: String): Set<String> {
        val up = symbol.uppercase()
        return when {
            up in setOf("XAUUSD", "PAXGUSDT", "SLV", "QQQ", "DIA", "NAS100", "US30", "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT") -> setOf("USD")
            up.length == 6 && up.all { it.isLetter() } -> setOf(up.substring(0, 3), up.substring(3, 6))
            else -> emptySet()
        }
    }

    fun calculateRecommendedSize(
        symbol: String,
        plan: TradePlan,
        balance: Double,
        riskPercent: Double,
        quotes: Map<String, MarketQuote>
    ): Double? {
        val inst = SupportedInstruments.bySymbol(symbol)
        val rate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes) ?: return null
        val riskAmt = balance * (riskPercent / 100.0)
        val stopDist = kotlin.math.abs(plan.entryMid - plan.stopLoss)
        if (riskAmt <= 0.0 || stopDist <= 0.0) return null
        val contract = inst.contractSize ?: 1.0
        val units = riskAmt / (stopDist * rate)
        val rawSize = if (contract > 1.0) units / contract else units
        if (rawSize <= 0.0 || rawSize.isNaN() || rawSize.isInfinite()) return null
        return if (contract > 1.0) {
            kotlin.math.round(rawSize.coerceAtLeast(0.01) * 100.0) / 100.0
        } else {
            kotlin.math.round(rawSize * 1000.0) / 1000.0
        }
    }

    fun formatLotBadge(
        symbol: String,
        plan: TradePlan,
        balance: Double,
        riskPercent: Double,
        quotes: Map<String, MarketQuote>
    ): String? {
        val inst = SupportedInstruments.bySymbol(symbol)
        val contract = inst.contractSize ?: 1.0
        val sizeVal = calculateRecommendedSize(symbol, plan, balance, riskPercent, quotes) ?: return null
        val label = if (contract > 1.0) "lots" else "units"
        val formatted = if (contract > 1.0) {
            String.format(java.util.Locale.US, "%.2f", sizeVal)
        } else if (sizeVal >= 10.0) {
            String.format(java.util.Locale.US, "%.2f", sizeVal)
        } else {
            String.format(java.util.Locale.US, "%.3f", sizeVal)
        }
        return "$formatted $label"
    }
}
