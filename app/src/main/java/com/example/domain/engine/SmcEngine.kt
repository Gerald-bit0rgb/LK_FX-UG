package com.example.domain.engine

import com.example.core.FormatUtils
import com.example.data.model.BreakMethod
import com.example.data.model.Candle
import com.example.data.model.DisplacementEvent
import com.example.data.model.FvgZone
import com.example.data.model.LiquidityLevel
import com.example.data.model.LiquiditySide
import com.example.data.model.LiquiditySweep
import com.example.data.model.MarketBias
import com.example.data.model.MitigationStatus
import com.example.data.model.OrderBlock
import com.example.data.model.PremiumDiscountRange
import com.example.data.model.SmcAnalysisResult
import com.example.data.model.SmcConfig
import com.example.data.model.StructureEvent
import com.example.data.model.StructureEventType
import com.example.data.model.StructureLabel
import com.example.data.model.StructureTier
import com.example.data.model.SwingPoint
import com.example.data.model.SwingType
import kotlin.math.abs

/**
 * Deterministic Smart Money Concepts (SMC) & Inner Circle Trader (ICT) analysis engine.
 * - Uses only closed candles for confirmed historical structure to prevent repainting / look-ahead bias.
 * - Keeps internal and external swings strictly separated.
 * - Generates transparent human-readable explanations for every detected event.
 */
object SmcEngine {

    fun analyze(
        symbol: String,
        timeframe: String,
        allCandles: List<Candle>,
        config: SmcConfig = SmcConfig(),
        nowMs: Long = System.currentTimeMillis()
    ): SmcAnalysisResult {
        val sorted = allCandles
            .filter { it.open > 0 && it.high >= it.low && it.close > 0 && it.openTimeMs > 0 }
            .distinctBy { it.openTimeMs }
            .sortedBy { it.openTimeMs }

        if (sorted.size < 10) {
            val latest = sorted.lastOrNull()
            return SmcAnalysisResult(
                symbol = symbol,
                timeframe = timeframe,
                analyzedAtMs = nowMs,
                lastCandleTimeMs = latest?.openTimeMs ?: 0L,
                currentPrice = latest?.close ?: 0.0,
                bias = MarketBias.UNCLEAR,
                externalSwings = emptyList(),
                internalSwings = emptyList(),
                structureEvents = emptyList(),
                fvgs = emptyList(),
                orderBlocks = emptyList(),
                liquidityLevels = emptyList(),
                sweeps = emptyList(),
                premiumDiscount = null,
                displacements = emptyList(),
                consolidation = false,
                summaryExplanation = "Insufficient closed candle history (${sorted.size} candles) to evaluate $timeframe structure reliably."
            )
        }

        // Separate closed candles for confirmed structure evaluation
        val closedCandles = sorted.filter { it.closed }.ifEmpty { sorted.dropLast(1) }
        val currentPrice = sorted.last().close

        val externalSwings = classifySwings(
            detectSwings(closedCandles, config.externalLeftBars, config.externalRightBars, StructureTier.EXTERNAL, timeframe)
        )
        val internalSwings = classifySwings(
            detectSwings(closedCandles, config.internalLeftBars, config.internalRightBars, StructureTier.INTERNAL, timeframe)
        )

        val atrSeries = computeAtr(closedCandles, period = 14)
        val displacements = detectDisplacement(closedCandles, atrSeries, config.displacementAtrMultiple)
        val fvgs = detectFvgs(closedCandles, symbol, timeframe, config.minFvgPct)

        val structureEvents = detectStructureEvents(
            candles = closedCandles,
            swings = externalSwings,
            tier = StructureTier.EXTERNAL,
            symbol = symbol,
            timeframe = timeframe,
            method = config.breakMethod,
            displacements = displacements,
            fvgs = fvgs
        ) + detectStructureEvents(
            candles = closedCandles,
            swings = internalSwings,
            tier = StructureTier.INTERNAL,
            symbol = symbol,
            timeframe = timeframe,
            method = config.breakMethod,
            displacements = displacements,
            fvgs = fvgs
        )

        val sortedEvents = structureEvents.sortedWith(compareBy({ it.timestampMs }, { it.tier.ordinal }))
        val orderBlocks = detectOrderBlocks(closedCandles, sortedEvents, timeframe)
        val rejectionBlocks = detectRejectionBlocks(closedCandles, timeframe)
        val breakerBlocks = detectBreakerBlocks(closedCandles, orderBlocks, timeframe)
        val liquidityLevels = detectLiquidityLevels(closedCandles, externalSwings, config.equalLevelTolerancePct, symbol)
        val sweeps = detectLiquiditySweeps(closedCandles, liquidityLevels, config.sweepMethod, symbol, timeframe)

        val consolidation = detectConsolidation(closedCandles, sortedEvents.filter { it.tier == StructureTier.EXTERNAL }, atrSeries)
        val bias = determineBias(sortedEvents.filter { it.tier == StructureTier.EXTERNAL }, externalSwings, consolidation)

        val lastHigh = externalSwings.lastOrNull { it.type == SwingType.HIGH && it.confirmed }
        val lastLow = externalSwings.lastOrNull { it.type == SwingType.LOW && it.confirmed }
        val premiumDiscount = if (lastHigh != null && lastLow != null && lastHigh.price > lastLow.price) {
            PremiumDiscountRange(
                swingHigh = lastHigh.price,
                swingLow = lastLow.price,
                highTimeMs = lastHigh.timestampMs,
                lowTimeMs = lastLow.timestampMs,
                currentPrice = currentPrice,
                tier = StructureTier.EXTERNAL
            )
        } else null

        val summary = buildSummaryExplanation(symbol, timeframe, bias, sortedEvents, fvgs, orderBlocks, sweeps, premiumDiscount, consolidation)

        return SmcAnalysisResult(
            symbol = symbol,
            timeframe = timeframe,
            analyzedAtMs = nowMs,
            lastCandleTimeMs = sorted.last().openTimeMs,
            currentPrice = currentPrice,
            bias = bias,
            externalSwings = externalSwings,
            internalSwings = internalSwings,
            structureEvents = sortedEvents,
            fvgs = fvgs,
            orderBlocks = orderBlocks,
            rejectionBlocks = rejectionBlocks,
            breakerBlocks = breakerBlocks,
            liquidityLevels = liquidityLevels,
            sweeps = sweeps,
            premiumDiscount = premiumDiscount,
            displacements = displacements,
            consolidation = consolidation,
            summaryExplanation = summary,
            atrValue = atrSeries.lastOrNull() ?: 0.0
        )
    }

    fun detectSwings(
        candles: List<Candle>,
        leftBars: Int,
        rightBars: Int,
        tier: StructureTier,
        timeframe: String
    ): List<SwingPoint> {
        val result = mutableListOf<SwingPoint>()
        if (candles.size < leftBars + 1) return result

        for (i in leftBars until candles.size) {
            val candidate = candles[i]
            val confirmed = (i + rightBars) < candles.size
            val endRight = minOf(candles.size - 1, i + rightBars)

            var isSwingHigh = true
            var isSwingLow = true

            for (j in (i - leftBars) until i) {
                if (candles[j].high >= candidate.high) isSwingHigh = false
                if (candles[j].low <= candidate.low) isSwingLow = false
            }
            for (j in (i + 1)..endRight) {
                if (candles[j].high > candidate.high) isSwingHigh = false
                if (candles[j].low < candidate.low) isSwingLow = false
            }

            // Only emit developing swings for the last rightBars window if strictly dominant
            if (isSwingHigh && (confirmed || i >= candles.size - rightBars)) {
                result.add(
                    SwingPoint(
                        index = i,
                        timestampMs = candidate.openTimeMs,
                        price = candidate.high,
                        type = SwingType.HIGH,
                        tier = tier,
                        confirmed = confirmed,
                        timeframe = timeframe
                    )
                )
            }
            if (isSwingLow && (confirmed || i >= candles.size - rightBars)) {
                result.add(
                    SwingPoint(
                        index = i,
                        timestampMs = candidate.openTimeMs,
                        price = candidate.low,
                        type = SwingType.LOW,
                        tier = tier,
                        confirmed = confirmed,
                        timeframe = timeframe
                    )
                )
            }
        }
        return result
    }

    private fun classifySwings(raw: List<SwingPoint>): List<SwingPoint> {
        var prevHigh: Double? = null
        var prevLow: Double? = null
        return raw.map { pt ->
            when (pt.type) {
                SwingType.HIGH -> {
                    val label = prevHigh?.let { if (pt.price >= it) StructureLabel.HH else StructureLabel.LH }
                    if (pt.confirmed) prevHigh = pt.price
                    pt.copy(label = label)
                }
                SwingType.LOW -> {
                    val label = prevLow?.let { if (pt.price >= it) StructureLabel.HL else StructureLabel.LL }
                    if (pt.confirmed) prevLow = pt.price
                    pt.copy(label = label)
                }
            }
        }
    }

    fun computeAtr(candles: List<Candle>, period: Int = 14): List<Double> {
        if (candles.isEmpty()) return emptyList()
        val tr = MutableList(candles.size) { 0.0 }
        tr[0] = candles[0].totalRange
        for (i in 1 until candles.size) {
            val prevClose = candles[i - 1].close
            val c = candles[i]
            tr[i] = maxOf(
                c.high - c.low,
                abs(c.high - prevClose),
                abs(c.low - prevClose)
            )
        }
        val atr = MutableList(candles.size) { tr[0] }
        for (i in candles.indices) {
            val start = (i - period + 1).coerceAtLeast(0)
            val slice = tr.subList(start, i + 1)
            atr[i] = slice.average()
        }
        return atr
    }

    fun detectDisplacement(
        candles: List<Candle>,
        atr: List<Double>,
        minAtrMultiple: Double
    ): List<DisplacementEvent> {
        val out = mutableListOf<DisplacementEvent>()
        for (i in 1 until candles.size) {
            val c = candles[i]
            val currentAtr = atr.getOrElse(i) { c.totalRange }.coerceAtLeast(1e-9)
            val bodyRatio = if (c.totalRange > 0) c.bodySize / c.totalRange else 0.0
            val atrMult = c.bodySize / currentAtr
            if (bodyRatio >= 0.65 && atrMult >= minAtrMultiple) {
                out.add(
                    DisplacementEvent(
                        candleIndex = i,
                        timestampMs = c.openTimeMs,
                        direction = if (c.bullish) MarketBias.BULLISH else MarketBias.BEARISH,
                        bodyRatio = bodyRatio,
                        atrMultiple = atrMult
                    )
                )
            }
        }
        return out
    }

    fun detectFvgs(
        candles: List<Candle>,
        symbol: String,
        timeframe: String,
        minGapPct: Double
    ): List<FvgZone> {
        val out = mutableListOf<FvgZone>()
        for (i in 2 until candles.size) {
            val c1 = candles[i - 2]
            val c2 = candles[i - 1]
            val c3 = candles[i]

            // Bullish FVG: c1.high < c3.low
            if (c1.high < c3.low && c2.close > c1.high) {
                val gapPct = ((c3.low - c1.high) / c2.close) * 100.0
                if (gapPct >= minGapPct) {
                    val (status, pct) = evaluateFvgMitigation(candles, i + 1, c3.low, c1.high, true)
                    out.add(
                        FvgZone(
                            id = "FVG_B_${symbol}_${timeframe}_${c2.openTimeMs}",
                            direction = MarketBias.BULLISH,
                            formationIndex = i - 1,
                            timestampMs = c2.openTimeMs,
                            timeframe = timeframe,
                            upper = c3.low,
                            lower = c1.high,
                            mitigation = status,
                            mitigationPercent = pct
                        )
                    )
                }
            }
            // Bearish FVG: c1.low > c3.high
            if (c1.low > c3.high && c2.close < c1.low) {
                val gapPct = ((c1.low - c3.high) / c2.close) * 100.0
                if (gapPct >= minGapPct) {
                    val (status, pct) = evaluateFvgMitigation(candles, i + 1, c1.low, c3.high, false)
                    out.add(
                        FvgZone(
                            id = "FVG_S_${symbol}_${timeframe}_${c2.openTimeMs}",
                            direction = MarketBias.BEARISH,
                            formationIndex = i - 1,
                            timestampMs = c2.openTimeMs,
                            timeframe = timeframe,
                            upper = c1.low,
                            lower = c3.high,
                            mitigation = status,
                            mitigationPercent = pct
                        )
                    )
                }
            }
        }
        return out
    }

    private fun evaluateFvgMitigation(
        candles: List<Candle>,
        startIndex: Int,
        upper: Double,
        lower: Double,
        bullish: Boolean
    ): Pair<MitigationStatus, Double> {
        val span = (upper - lower).coerceAtLeast(1e-9)
        var maxFill = 0.0
        for (j in startIndex until candles.size) {
            val c = candles[j]
            val fill = if (bullish) {
                when {
                    c.low <= lower -> 100.0
                    c.low < upper -> ((upper - c.low) / span) * 100.0
                    else -> 0.0
                }
            } else {
                when {
                    c.high >= upper -> 100.0
                    c.high > lower -> ((c.high - lower) / span) * 100.0
                    else -> 0.0
                }
            }
            if (fill > maxFill) maxFill = fill
            if (maxFill >= 100.0) return MitigationStatus.MITIGATED to 100.0
        }
        return when {
            maxFill >= 98.0 -> MitigationStatus.MITIGATED to 100.0
            maxFill > 0.0 -> MitigationStatus.PARTIAL to maxFill
            else -> MitigationStatus.UNMITIGATED to 0.0
        }
    }

    private fun detectStructureEvents(
        candles: List<Candle>,
        swings: List<SwingPoint>,
        tier: StructureTier,
        symbol: String,
        timeframe: String,
        method: BreakMethod,
        displacements: List<DisplacementEvent>,
        fvgs: List<FvgZone>
    ): List<StructureEvent> {
        val confirmed = swings.filter { it.confirmed }
        if (confirmed.size < 2) return emptyList()

        val events = mutableListOf<StructureEvent>()
        var trend: MarketBias = MarketBias.UNCLEAR
        var activeHigh: SwingPoint? = null
        var activeLow: SwingPoint? = null
        var brokenHighIds = mutableSetOf<Int>()
        var brokenLowIds = mutableSetOf<Int>()
        val displacementIndices = displacements.map { it.candleIndex }.toSet()

        var swingPtr = 0
        for (i in candles.indices) {
            while (swingPtr < confirmed.size && confirmed[swingPtr].index < i) {
                val s = confirmed[swingPtr]
                // Avoid marking swing available before its right-confirmation candles closed (zero look-ahead)
                if (s.type == SwingType.HIGH) activeHigh = s
                if (s.type == SwingType.LOW) activeLow = s
                swingPtr++
            }

            val c = candles[i]
            val bullRef = activeHigh
            if (bullRef != null && bullRef.index !in brokenHighIds) {
                val broken = if (method == BreakMethod.CANDLE_CLOSE) c.close > bullRef.price else c.high > bullRef.price
                if (broken) {
                    brokenHighIds.add(bullRef.index)
                    val isReversal = trend == MarketBias.BEARISH
                    val hasDisp = i in displacementIndices || (i - 1) in displacementIndices
                    val hasFvg = fvgs.any { it.direction == MarketBias.BULLISH && it.formationIndex in (i - 2)..(i + 1) }
                    val evType = when {
                        isReversal && hasDisp -> StructureEventType.MSS
                        isReversal -> StructureEventType.CHOCH
                        else -> StructureEventType.BOS
                    }
                    val priceStr = FormatUtils.formatPrice(bullRef.price, symbol)
                    val methodWord = if (method == BreakMethod.CANDLE_CLOSE) "closed above" else "wicked above"
                    val explanation = "${tier.label} bullish ${evType.label} detected because a candle $methodWord the confirmed swing high at $priceStr" +
                        (if (hasDisp) " with displacement" else "") +
                        (if (hasFvg) " supported by a bullish FVG." else ".")
                    events.add(
                        StructureEvent(
                            id = "${tier.name}_${evType.name}_B_${c.openTimeMs}",
                            type = evType,
                            direction = MarketBias.BULLISH,
                            tier = tier,
                            levelPrice = bullRef.price,
                            breakPrice = if (method == BreakMethod.CANDLE_CLOSE) c.close else c.high,
                            breakCandleIndex = i,
                            brokenSwingIndex = bullRef.index,
                            timestampMs = c.openTimeMs,
                            timeframe = timeframe,
                            method = method,
                            hasDisplacement = hasDisp,
                            supportedByFvg = hasFvg,
                            explanation = explanation
                        )
                    )
                    trend = MarketBias.BULLISH
                }
            }

            val bearRef = activeLow
            if (bearRef != null && bearRef.index !in brokenLowIds) {
                val broken = if (method == BreakMethod.CANDLE_CLOSE) c.close < bearRef.price else c.low < bearRef.price
                if (broken) {
                    brokenLowIds.add(bearRef.index)
                    val isReversal = trend == MarketBias.BULLISH
                    val hasDisp = i in displacementIndices || (i - 1) in displacementIndices
                    val hasFvg = fvgs.any { it.direction == MarketBias.BEARISH && it.formationIndex in (i - 2)..(i + 1) }
                    val evType = when {
                        isReversal && hasDisp -> StructureEventType.MSS
                        isReversal -> StructureEventType.CHOCH
                        else -> StructureEventType.BOS
                    }
                    val priceStr = FormatUtils.formatPrice(bearRef.price, symbol)
                    val methodWord = if (method == BreakMethod.CANDLE_CLOSE) "closed below" else "wicked below"
                    val explanation = "${tier.label} bearish ${evType.label} detected because a candle $methodWord the confirmed swing low at $priceStr" +
                        (if (hasDisp) " with displacement" else "") +
                        (if (hasFvg) " supported by a bearish FVG." else ".")
                    events.add(
                        StructureEvent(
                            id = "${tier.name}_${evType.name}_S_${c.openTimeMs}",
                            type = evType,
                            direction = MarketBias.BEARISH,
                            tier = tier,
                            levelPrice = bearRef.price,
                            breakPrice = if (method == BreakMethod.CANDLE_CLOSE) c.close else c.low,
                            breakCandleIndex = i,
                            brokenSwingIndex = bearRef.index,
                            timestampMs = c.openTimeMs,
                            timeframe = timeframe,
                            method = method,
                            hasDisplacement = hasDisp,
                            supportedByFvg = hasFvg,
                            explanation = explanation
                        )
                    )
                    trend = MarketBias.BEARISH
                }
            }
        }
        return events
    }

    private fun detectOrderBlocks(
        candles: List<Candle>,
        events: List<StructureEvent>,
        timeframe: String
    ): List<OrderBlock> {
        val out = mutableListOf<OrderBlock>()
        val relevantBreaks = events.filter { it.tier == StructureTier.EXTERNAL && (it.hasDisplacement || it.supportedByFvg) }
        for (ev in relevantBreaks) {
            val lookbackStart = (ev.breakCandleIndex - 10).coerceAtLeast(0)
            var originIdx = -1
            if (ev.direction == MarketBias.BULLISH) {
                for (j in (ev.breakCandleIndex - 1) downTo lookbackStart) {
                    if (!candles[j].bullish) {
                        originIdx = j
                        break
                    }
                }
            } else {
                for (j in (ev.breakCandleIndex - 1) downTo lookbackStart) {
                    if (candles[j].bullish) {
                        originIdx = j
                        break
                    }
                }
            }
            if (originIdx >= 0) {
                val origin = candles[originIdx]
                var mitigated = MitigationStatus.UNMITIGATED
                for (k in (ev.breakCandleIndex + 1) until candles.size) {
                    val c = candles[k]
                    if (ev.direction == MarketBias.BULLISH) {
                        if (c.close < origin.low) { mitigated = MitigationStatus.MITIGATED; break }
                        if (c.low <= origin.high) mitigated = MitigationStatus.PARTIAL
                    } else {
                        if (c.close > origin.high) { mitigated = MitigationStatus.MITIGATED; break }
                        if (c.high >= origin.low) mitigated = MitigationStatus.PARTIAL
                    }
                }
                out.add(
                    OrderBlock(
                        id = "OB_${ev.direction.name}_${origin.openTimeMs}",
                        direction = ev.direction,
                        originIndex = originIdx,
                        timestampMs = origin.openTimeMs,
                        timeframe = timeframe,
                        upper = origin.high,
                        lower = origin.low,
                        relatedBreakId = ev.id,
                        relatedBreakLabel = "${ev.direction.label} ${ev.type.label}",
                        mitigation = mitigated
                    )
                )
            }
        }
        return out.distinctBy { it.originIndex }
    }

    private fun detectLiquidityLevels(
        candles: List<Candle>,
        swings: List<SwingPoint>,
        tolerancePct: Double,
        symbol: String
    ): List<LiquidityLevel> {
        val confirmed = swings.filter { it.confirmed }
        val highs = confirmed.filter { it.type == SwingType.HIGH }
        val lows = confirmed.filter { it.type == SwingType.LOW }
        val out = mutableListOf<LiquidityLevel>()

        // Equal highs (BSL)
        val usedHighs = mutableSetOf<Int>()
        for (i in highs.indices) {
            if (i in usedHighs) continue
            val group = mutableListOf(highs[i])
            for (j in i + 1 until highs.size) {
                if (j in usedHighs) continue
                val diffPct = abs(highs[j].price - highs[i].price) / highs[i].price * 100.0
                if (diffPct <= tolerancePct) {
                    group.add(highs[j])
                    usedHighs.add(j)
                }
            }
            val avg = group.map { it.price }.average()
            val lastIdx = group.maxOf { it.index }
            val swept = candles.drop(lastIdx + 1).any { it.high > avg }
            if (group.size >= 2) {
                out.add(
                    LiquidityLevel(
                        id = "EQH_${symbol}_${group.last().timestampMs}",
                        side = LiquiditySide.BUY_SIDE,
                        price = avg,
                        label = "EQH (${group.size}x BSL)",
                        timestampMs = group.last().timestampMs,
                        equalCount = group.size,
                        swept = swept
                    )
                )
            }
        }
        highs.takeLast(3).forEach { h ->
            val swept = candles.drop(h.index + 1).any { it.high > h.price }
            out.add(
                LiquidityLevel(
                    id = "BSL_${symbol}_${h.timestampMs}",
                    side = LiquiditySide.BUY_SIDE,
                    price = h.price,
                    label = "Swing High BSL",
                    timestampMs = h.timestampMs,
                    equalCount = 1,
                    swept = swept
                )
            )
        }

        // Equal lows (SSL)
        val usedLows = mutableSetOf<Int>()
        for (i in lows.indices) {
            if (i in usedLows) continue
            val group = mutableListOf(lows[i])
            for (j in i + 1 until lows.size) {
                if (j in usedLows) continue
                val diffPct = abs(lows[j].price - lows[i].price) / lows[i].price * 100.0
                if (diffPct <= tolerancePct) {
                    group.add(lows[j])
                    usedLows.add(j)
                }
            }
            val avg = group.map { it.price }.average()
            val lastIdx = group.maxOf { it.index }
            val swept = candles.drop(lastIdx + 1).any { it.low < avg }
            if (group.size >= 2) {
                out.add(
                    LiquidityLevel(
                        id = "EQL_${symbol}_${group.last().timestampMs}",
                        side = LiquiditySide.SELL_SIDE,
                        price = avg,
                        label = "EQL (${group.size}x SSL)",
                        timestampMs = group.last().timestampMs,
                        equalCount = group.size,
                        swept = swept
                    )
                )
            }
        }
        lows.takeLast(3).forEach { l ->
            val swept = candles.drop(l.index + 1).any { it.low < l.price }
            out.add(
                LiquidityLevel(
                    id = "SSL_${symbol}_${l.timestampMs}",
                    side = LiquiditySide.SELL_SIDE,
                    price = l.price,
                    label = "Swing Low SSL",
                    timestampMs = l.timestampMs,
                    equalCount = 1,
                    swept = swept
                )
            )
        }
        return out.sortedByDescending { it.timestampMs }
    }

    private fun detectLiquiditySweeps(
        candles: List<Candle>,
        levels: List<LiquidityLevel>,
        method: BreakMethod,
        symbol: String,
        timeframe: String
    ): List<LiquiditySweep> {
        val out = mutableListOf<LiquiditySweep>()
        val recentStart = (candles.size - 40).coerceAtLeast(0)
        for (lvl in levels) {
            for (i in recentStart until candles.size) {
                val c = candles[i]
                if (c.openTimeMs <= lvl.timestampMs) continue
                if (lvl.side == LiquiditySide.SELL_SIDE) {
                    val tookLow = c.low < lvl.price
                    val reclaimed = if (method == BreakMethod.CANDLE_CLOSE) c.close > lvl.price else c.close >= lvl.price
                    if (tookLow && reclaimed) {
                        out.add(
                            LiquiditySweep(
                                id = "SWEEP_SSL_${lvl.id}_${c.openTimeMs}",
                                levelLabel = lvl.label,
                                levelPrice = lvl.price,
                                sweepExtreme = c.low,
                                direction = MarketBias.BULLISH,
                                candleIndex = i,
                                timestampMs = c.openTimeMs,
                                reclaimed = true,
                                method = method,
                                explanation = "Sell-side liquidity sweep of ${lvl.label} (${FormatUtils.formatPrice(lvl.price, symbol)}) on $timeframe; price dipped to ${FormatUtils.formatPrice(c.low, symbol)} and reclaimed above."
                            )
                        )
                        break
                    }
                } else {
                    val tookHigh = c.high > lvl.price
                    val reclaimed = if (method == BreakMethod.CANDLE_CLOSE) c.close < lvl.price else c.close <= lvl.price
                    if (tookHigh && reclaimed) {
                        out.add(
                            LiquiditySweep(
                                id = "SWEEP_BSL_${lvl.id}_${c.openTimeMs}",
                                levelLabel = lvl.label,
                                levelPrice = lvl.price,
                                sweepExtreme = c.high,
                                direction = MarketBias.BEARISH,
                                candleIndex = i,
                                timestampMs = c.openTimeMs,
                                reclaimed = true,
                                method = method,
                                explanation = "Buy-side liquidity sweep of ${lvl.label} (${FormatUtils.formatPrice(lvl.price, symbol)}) on $timeframe; price spiked to ${FormatUtils.formatPrice(c.high, symbol)} and rejected below."
                            )
                        )
                        break
                    }
                }
            }
        }
        return out.sortedBy { it.timestampMs }
    }

    private fun detectConsolidation(
        candles: List<Candle>,
        externalEvents: List<StructureEvent>,
        atr: List<Double>
    ): Boolean {
        if (candles.size < 20) return false
        val recent = candles.takeLast(14)
        val rangeHigh = recent.maxOf { it.high }
        val rangeLow = recent.minOf { it.low }
        val avgAtr = atr.takeLast(14).average().coerceAtLeast(1e-9)
        val rangeInAtr = (rangeHigh - rangeLow) / avgAtr
        val recentBreak = externalEvents.any { it.breakCandleIndex >= candles.size - 12 }
        return !recentBreak && rangeInAtr < 4.0
    }

    private fun determineBias(
        externalEvents: List<StructureEvent>,
        externalSwings: List<SwingPoint>,
        consolidation: Boolean
    ): MarketBias {
        if (consolidation) return MarketBias.RANGING
        val lastEvent = externalEvents.lastOrNull()
        if (lastEvent != null) return lastEvent.direction
        val highs = externalSwings.filter { it.type == SwingType.HIGH && it.confirmed }.takeLast(2)
        val lows = externalSwings.filter { it.type == SwingType.LOW && it.confirmed }.takeLast(2)
        if (highs.size == 2 && lows.size == 2) {
            if (highs[1].price > highs[0].price && lows[1].price > lows[0].price) return MarketBias.BULLISH
            if (highs[1].price < highs[0].price && lows[1].price < lows[0].price) return MarketBias.BEARISH
        }
        return MarketBias.UNCLEAR
    }

    private fun buildSummaryExplanation(
        symbol: String,
        timeframe: String,
        bias: MarketBias,
        events: List<StructureEvent>,
        fvgs: List<FvgZone>,
        obs: List<OrderBlock>,
        sweeps: List<LiquiditySweep>,
        pd: PremiumDiscountRange?,
        consolidation: Boolean
    ): String {
        val lastExt = events.lastOrNull { it.tier == StructureTier.EXTERNAL }
        val unmitFvg = fvgs.count { it.mitigation != MitigationStatus.MITIGATED }
        val activeOb = obs.count { it.mitigation != MitigationStatus.MITIGATED }
        val pdText = pd?.let { "${it.zoneLabel} (${String.format(java.util.Locale.US, "%.0f%%", it.rangePercent)} of external range)" } ?: "Range undefined"
        return buildString {
            append("$symbol [$timeframe] shows ${bias.label.uppercase()} external structure")
            if (consolidation) append(" (tight consolidation detected — avoid forcing directional bias)")
            append(". ")
            if (lastExt != null) {
                append("Latest break: ${lastExt.direction.label} ${lastExt.type.label} at ${FormatUtils.formatPrice(lastExt.levelPrice, symbol)}. ")
            }
            append("Position: $pdText. Active zones: $unmitFvg FVG(s), $activeOb OB(s), ${sweeps.size} recent sweep(s).")
        }
    }

    private fun detectRejectionBlocks(candles: List<Candle>, timeframe: String): List<com.example.data.model.RejectionBlock> {
        val out = mutableListOf<com.example.data.model.RejectionBlock>()
        for (i in 2 until candles.size) {
            val c = candles[i]
            val range = c.totalRange
            if (range <= 0) continue
            val upperWick = c.high - maxOf(c.open, c.close)
            val lowerWick = minOf(c.open, c.close) - c.low
            if (upperWick / range >= 0.55) {
                out.add(
                    com.example.data.model.RejectionBlock(
                        id = "RB_B_${c.openTimeMs}",
                        direction = MarketBias.BEARISH,
                        originIndex = i,
                        timestampMs = c.openTimeMs,
                        timeframe = timeframe,
                        upper = c.high,
                        lower = maxOf(c.open, c.close),
                        wickRatio = upperWick / range,
                        mitigation = MitigationStatus.UNMITIGATED
                    )
                )
            } else if (lowerWick / range >= 0.55) {
                out.add(
                    com.example.data.model.RejectionBlock(
                        id = "RB_U_${c.openTimeMs}",
                        direction = MarketBias.BULLISH,
                        originIndex = i,
                        timestampMs = c.openTimeMs,
                        timeframe = timeframe,
                        upper = minOf(c.open, c.close),
                        lower = c.low,
                        wickRatio = lowerWick / range,
                        mitigation = MitigationStatus.UNMITIGATED
                    )
                )
            }
        }
        return out.takeLast(10)
    }

    private fun detectBreakerBlocks(candles: List<Candle>, orderBlocks: List<OrderBlock>, timeframe: String): List<com.example.data.model.BreakerBlock> {
        val out = mutableListOf<com.example.data.model.BreakerBlock>()
        for (ob in orderBlocks) {
            if (ob.mitigation == MitigationStatus.MITIGATED) {
                val dir = if (ob.direction == MarketBias.BULLISH) MarketBias.BEARISH else MarketBias.BULLISH
                out.add(
                    com.example.data.model.BreakerBlock(
                        id = "BB_${ob.id}",
                        direction = dir,
                        originIndex = ob.originIndex,
                        timestampMs = ob.timestampMs,
                        timeframe = timeframe,
                        upper = ob.upper,
                        lower = ob.lower,
                        mitigation = MitigationStatus.UNMITIGATED
                    )
                )
            }
        }
        return out.takeLast(8)
    }
}
