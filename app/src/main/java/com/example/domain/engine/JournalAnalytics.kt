package com.example.domain.engine

import com.example.data.model.JournalTrade
import com.example.data.model.MarketBias
import com.example.data.model.MarketQuote
import com.example.data.model.PositionSizeResult
import com.example.data.model.RiskConfig
import kotlin.math.abs

data class StrategyStats(
    val strategy: String,
    val totalTrades: Int,
    val winRate: Double,
    val netPnl: Double,
    val avgRMultiple: Double?,
    val profitFactor: Double?,
    val maxDrawdown: Double,
    val smallSampleWarning: Boolean
)

data class PerformanceSummary(
    val totalTrades: Int,
    val openTrades: Int,
    val closedTrades: Int,
    val wins: Int,
    val losses: Int,
    val breakevens: Int,
    val winRate: Double?,
    val grossProfit: Double,
    val grossLoss: Double,
    val netPnl: Double,
    val avgWin: Double?,
    val avgLoss: Double?,
    val largestWin: Double?,
    val largestLoss: Double?,
    val profitFactor: Double?,
    val avgPlannedRr: Double?,
    val avgRMultiple: Double?,
    val maxDrawdown: Double,
    val maxConsecutiveWins: Int,
    val maxConsecutiveLosses: Int,
    val rulesFollowedPct: Double?,
    val riskFollowedPct: Double?,
    val equityCurve: List<Pair<String, Double>>,
    val strategyStats: List<StrategyStats>,
    val expectancyUsd: Double? = null,
    val expectancyR: Double? = null,
    val pairStats: List<StrategyStats> = emptyList(),
    val sessionStats: List<StrategyStats> = emptyList()
)

object JournalAnalytics {

    fun compute(trades: List<JournalTrade>): PerformanceSummary {
        val open = trades.count { it.status == "OPEN" }
        val closed = trades
            .filter { it.status != "OPEN" && it.actualPnl != null }
            .sortedBy { it.exitTimeMs ?: it.entryTimeMs }

        val wins = closed.filter { (it.actualPnl ?: 0.0) > 0.0 }
        val losses = closed.filter { (it.actualPnl ?: 0.0) < 0.0 }
        val breakevens = closed.filter { (it.actualPnl ?: 0.0) == 0.0 }

        val grossProfit = wins.sumOf { it.actualPnl ?: 0.0 }
        val grossLoss = abs(losses.sumOf { it.actualPnl ?: 0.0 })
        val netPnl = grossProfit - grossLoss

        val winRate = if (closed.isNotEmpty()) wins.size.toDouble() / closed.size * 100.0 else null
        val avgWin = if (wins.isNotEmpty()) grossProfit / wins.size else null
        val avgLoss = if (losses.isNotEmpty()) grossLoss / losses.size else null
        val largestWin = wins.maxOfOrNull { it.actualPnl ?: 0.0 }
        val largestLoss = losses.minOfOrNull { it.actualPnl ?: 0.0 }
        val profitFactor = if (grossLoss > 0.0) grossProfit / grossLoss else null
        val avgPlannedRr = trades.map { it.plannedRr }.filter { it > 0.0 }.takeIf { it.isNotEmpty() }?.average()
        val avgR = closed.mapNotNull { it.rMultiple }.takeIf { it.isNotEmpty() }?.average()

        // Equity curve & max drawdown
        var equity = 0.0
        var peak = 0.0
        var maxDd = 0.0
        val curve = mutableListOf<Pair<String, Double>>()
        var curWinStreak = 0
        var curLossStreak = 0
        var maxWinStreak = 0
        var maxLossStreak = 0

        closed.forEachIndexed { idx, trade ->
            val pnl = trade.actualPnl ?: 0.0
            equity += pnl
            if (equity > peak) peak = equity
            val dd = peak - equity
            if (dd > maxDd) maxDd = dd
            curve += "${idx + 1}" to equity

            if (pnl > 0) {
                curWinStreak++; curLossStreak = 0
                if (curWinStreak > maxWinStreak) maxWinStreak = curWinStreak
            } else if (pnl < 0) {
                curLossStreak++; curWinStreak = 0
                if (curLossStreak > maxLossStreak) maxLossStreak = curLossStreak
            } else {
                curWinStreak = 0; curLossStreak = 0
            }
        }

        val rulesPct = if (trades.isNotEmpty()) trades.count { it.followedRules }.toDouble() / trades.size * 100.0 else null
        val riskPct = if (trades.isNotEmpty()) trades.count { it.followedRisk }.toDouble() / trades.size * 100.0 else null

        val expectancyUsd = if (closed.isNotEmpty()) {
            val pWin = wins.size.toDouble() / closed.size
            val pLoss = losses.size.toDouble() / closed.size
            pWin * (avgWin ?: 0.0) - pLoss * (avgLoss ?: 0.0)
        } else null
        val rTrades = closed.mapNotNull { it.rMultiple }
        val expectancyR = if (rTrades.isNotEmpty()) {
            val rWins = rTrades.filter { it > 0.0 }
            val rLosses = rTrades.filter { it < 0.0 }
            val pWinR = rWins.size.toDouble() / rTrades.size
            val pLossR = rLosses.size.toDouble() / rTrades.size
            val avgWinR = rWins.takeIf { it.isNotEmpty() }?.average() ?: 0.0
            val avgLossR = rLosses.takeIf { it.isNotEmpty() }?.map { abs(it) }?.average() ?: 0.0
            pWinR * avgWinR - pLossR * avgLossR
        } else null

        val strategies = computeGroupStats(closed) { it.strategy.ifBlank { "Untagged" } }
        val pairs = computeGroupStats(closed) { it.symbol.uppercase().ifBlank { "Unknown" } }
        val sessions = computeGroupStats(closed) { it.sessionName.ifBlank { "Untagged" } }

        return PerformanceSummary(
            totalTrades = trades.size,
            openTrades = open,
            closedTrades = closed.size,
            wins = wins.size,
            losses = losses.size,
            breakevens = breakevens.size,
            winRate = winRate,
            grossProfit = grossProfit,
            grossLoss = grossLoss,
            netPnl = netPnl,
            avgWin = avgWin,
            avgLoss = avgLoss,
            largestWin = largestWin,
            largestLoss = largestLoss,
            profitFactor = profitFactor,
            avgPlannedRr = avgPlannedRr,
            avgRMultiple = avgR,
            maxDrawdown = maxDd,
            maxConsecutiveWins = maxWinStreak,
            maxConsecutiveLosses = maxLossStreak,
            rulesFollowedPct = rulesPct,
            riskFollowedPct = riskPct,
            equityCurve = curve,
            strategyStats = strategies,
            expectancyUsd = expectancyUsd,
            expectancyR = expectancyR,
            pairStats = pairs,
            sessionStats = sessions
        )
    }

    private fun computeGroupStats(
        closed: List<JournalTrade>,
        keySelector: (JournalTrade) -> String
    ): List<StrategyStats> {
        return closed.groupBy(keySelector).map { (label, list) ->
            val sWins = list.filter { (it.actualPnl ?: 0.0) > 0.0 }
            val sLosses = list.filter { (it.actualPnl ?: 0.0) < 0.0 }
            val gp = sWins.sumOf { it.actualPnl ?: 0.0 }
            val gl = abs(sLosses.sumOf { it.actualPnl ?: 0.0 })
            var eq = 0.0; var pk = 0.0; var dd = 0.0
            list.forEach { t ->
                eq += t.actualPnl ?: 0.0
                if (eq > pk) pk = eq
                if (pk - eq > dd) dd = pk - eq
            }
            StrategyStats(
                strategy = label,
                totalTrades = list.size,
                winRate = if (list.isNotEmpty()) sWins.size.toDouble() / list.size * 100.0 else 0.0,
                netPnl = gp - gl,
                avgRMultiple = list.mapNotNull { it.rMultiple }.takeIf { it.isNotEmpty() }?.average(),
                profitFactor = if (gl > 0.0) gp / gl else null,
                maxDrawdown = dd,
                smallSampleWarning = list.size < 10
            )
        }.sortedByDescending { it.totalTrades }
    }

    fun convertQuoteToUsdRate(quoteCurrency: String, quotes: Map<String, MarketQuote>): Double? {
        return when (val q = quoteCurrency.uppercase(java.util.Locale.US)) {
            "USD", "USDT" -> 1.0
            "JPY" -> quotes["USDJPY"]?.price?.takeIf { it > 0.0 }?.let { 1.0 / it }
            "CHF" -> quotes["USDCHF"]?.price?.takeIf { it > 0.0 }?.let { 1.0 / it }
            "CAD" -> quotes["USDCAD"]?.price?.takeIf { it > 0.0 }?.let { 1.0 / it }
            "GBP", "EUR", "AUD", "NZD" -> quotes["${q}USD"]?.price?.takeIf { it > 0.0 }
            else -> null
        }
    }

    fun calculatePnl(
        direction: String,
        entry: Double,
        exit: Double,
        size: Double,
        contractSize: Double,
        quoteToUsdRate: Double = 1.0,
        commission: Double = 0.0
    ): Double? {
        if (entry <= 0 || exit <= 0 || size <= 0 || contractSize <= 0 || quoteToUsdRate <= 0) return null
        val diff = if (direction.equals("LONG", ignoreCase = true)) exit - entry else entry - exit
        return (diff * size * contractSize * quoteToUsdRate) - abs(commission)
    }

    fun calculateRMultiple(direction: String, entry: Double, stopLoss: Double, exit: Double): Double? {
        val risk = if (direction.equals("LONG", ignoreCase = true)) entry - stopLoss else stopLoss - entry
        if (risk <= 0.0) return null
        val move = if (direction.equals("LONG", ignoreCase = true)) exit - entry else entry - exit
        return move / risk
    }

    fun calculatePositionSize(
        config: RiskConfig,
        direction: MarketBias,
        entry: Double,
        stopLoss: Double,
        takeProfit: Double?,
        contractSize: Double?,
        quoteIsUsd: Boolean,
        quoteToUsdRate: Double? = if (quoteIsUsd) 1.0 else null
    ): PositionSizeResult {
        val warnings = mutableListOf<String>()
        val riskAmount = if (config.useFixedRisk) config.fixedRiskAmount else config.accountBalance * (config.riskPercent / 100.0)
        val stopDist = when (direction) {
            MarketBias.BULLISH -> entry - stopLoss
            MarketBias.BEARISH -> stopLoss - entry
            else -> abs(entry - stopLoss)
        }

        if (riskAmount <= 0.0) warnings += "Risk amount must be greater than zero."
        if (entry <= 0.0 || stopLoss <= 0.0) warnings += "Entry and Stop-Loss must be positive prices."
        if (stopDist <= 0.0) warnings += "Stop-Loss is on the wrong side of Entry for ${direction.label}."

        val rr = if (takeProfit != null && takeProfit > 0.0) {
            MtfEngine.calculateRiskReward(direction, entry, stopLoss, takeProfit)
        } else null
        if (rr != null && rr < config.minRiskReward) {
            warnings += "R:R (${String.format(java.util.Locale.US, "1:%.2f", rr)}) is below minimum ${String.format(java.util.Locale.US, "1:%.2f", config.minRiskReward)}."
        }

        val effectiveRate = if (quoteIsUsd) 1.0 else quoteToUsdRate?.takeIf { it > 0.0 }
        if (effectiveRate == null) {
            warnings += "Live FX conversion rate unavailable for non-USD quote currency."
        }
        if (contractSize == null || contractSize <= 0.0) {
            warnings += "Contract size specification missing for this instrument."
        }

        if (warnings.any { it.contains("wrong side") || it.contains("positive") || it.contains("zero") }) {
            return PositionSizeResult(false, riskAmount, stopDist.coerceAtLeast(0.0), null, null, null, rr, warnings)
        }

        val units = if (effectiveRate != null && stopDist > 0.0) riskAmount / (stopDist * effectiveRate) else null
        val lots = if (units != null && contractSize != null && contractSize > 0.0) units / contractSize else null
        val potentialReward = if (rr != null) riskAmount * rr else null

        return PositionSizeResult(
            valid = units != null,
            riskAmount = riskAmount,
            stopDistance = stopDist,
            units = units,
            lots = lots,
            potentialReward = potentialReward,
            riskReward = rr,
            warnings = warnings
        )
    }

    fun exportCsv(trades: List<JournalTrade>): String {
        val header = "ID,Symbol,Direction,Status,Entry,StopLoss,TakeProfit,Exit,Size,PlannedRR,ActualPnL,RMultiple,Session,Timeframe,Strategy,FollowedRules,FollowedRisk"
        val rows = trades.map { t ->
            listOf(
                t.id, t.symbol, t.direction, t.status,
                t.entryPrice, t.stopLoss, t.takeProfit, t.exitPrice ?: "",
                t.positionSize, t.plannedRr, t.actualPnl ?: "", t.rMultiple ?: "",
                t.sessionName, t.timeframe, "\"${t.strategy.replace("\"", "\"\"")}\"",
                t.followedRules, t.followedRisk
            ).joinToString(",")
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    fun exportJson(trades: List<JournalTrade>): String {
        val arr = org.json.JSONArray()
        trades.forEach { t ->
            arr.put(org.json.JSONObject().apply {
                put("id", t.id)
                put("symbol", t.symbol)
                put("direction", t.direction)
                put("status", t.status)
                put("entryPrice", t.entryPrice)
                put("stopLoss", t.stopLoss)
                put("takeProfit", t.takeProfit)
                put("exitPrice", t.exitPrice ?: org.json.JSONObject.NULL)
                put("positionSize", t.positionSize)
                put("plannedRr", t.plannedRr)
                put("actualPnl", t.actualPnl ?: org.json.JSONObject.NULL)
                put("rMultiple", t.rMultiple ?: org.json.JSONObject.NULL)
                put("session", t.sessionName)
                put("timeframe", t.timeframe)
                put("strategy", t.strategy)
                put("followedRules", t.followedRules)
                put("followedRisk", t.followedRisk)
            })
        }
        return arr.toString(2)
    }
}
