package com.example.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import com.example.core.FormatUtils
import com.example.core.TimeUtils
import com.example.data.local.ChartOverlaySettings
import com.example.data.model.Candle
import com.example.data.model.DrawingType
import com.example.data.model.MarketBias
import com.example.data.model.MitigationStatus
import com.example.data.model.SavedDrawing
import com.example.data.model.SessionLevelSet
import com.example.data.model.SmcAnalysisResult
import com.example.data.model.StructureEventType
import com.example.data.model.StructureTier
import com.example.data.model.SwingPoint
import com.example.data.model.SwingType
import com.example.data.model.TradePlan
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BearishRed
import com.example.ui.theme.BullishGreen
import com.example.ui.theme.ChartDrawBox
import com.example.ui.theme.ChartFvgBear
import com.example.ui.theme.ChartFvgBull
import com.example.ui.theme.ChartSignalSl
import com.example.ui.theme.ChartSignalTp2
import com.example.ui.theme.ChartStructBear
import com.example.ui.theme.ChartStructBull
import com.example.ui.theme.CyanInfo
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorderSubtle
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.VioletAi

/**
 * Interactive native Compose Canvas Candlestick Chart supporting:
 * - Pinch zoom & horizontal pan
 * - Tap crosshair readout
 * - Volume histogram
 * - Deterministic SMC/ICT overlays (BOS/CHOCH/MSS, FVGs with mitigation, Order Blocks, Equal Highs/Lows, P/D equilibrium, Session levels)
 * - Persistent user drawings (Horizontal Line, Trendline, Rectangle, Fibonacci retracement with 0..100% + golden zone)
 */
@Composable
fun InteractiveCandlestickChart(
    symbol: String,
    candles: List<Candle>,
    smc: SmcAnalysisResult?,
    sessionLevels: SessionLevelSet,
    overlays: ChartOverlaySettings,
    savedDrawings: List<SavedDrawing>,
    activeDrawingTool: DrawingType?,
    onDrawingCreated: (type: DrawingType, price1: Double, time1: Long, price2: Double?, time2: Long?) -> Unit,
    onCrosshairCandle: (Candle?) -> Unit,
    modifier: Modifier = Modifier,
    activeTradePlan: TradePlan? = null,
    tzId: String = TimeUtils.DEFAULT_TIMEZONE_ID,
    isDailyOrHigher: Boolean = false,
    bidPrice: Double? = null,
    magnetSnap: Boolean = false,
    resetSignal: Int = 0
) {
    var visibleCount by remember(symbol, resetSignal, candles.size > 0) { mutableFloatStateOf(72f) }
    var scrollOffset by remember(symbol, resetSignal) { mutableFloatStateOf(0f) }
    var crosshairIndex by remember(symbol, resetSignal) { mutableStateOf<Int?>(null) }
    var pendingAnchor by remember { mutableStateOf<Pair<Double, Long>?>(null) }

    val fibLevels = listOf(0.0, 0.236, 0.382, 0.5, 0.618, 0.705, 0.786, 1.0)

    Box(
        modifier = modifier
            .background(ObsidianBg)
            .pointerInput(candles, activeDrawingTool) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (zoom != 1f) {
                        visibleCount = (visibleCount / zoom).coerceIn(22f, candles.size.toFloat().coerceAtLeast(22f))
                    }
                    if (pan.x != 0f && candles.isNotEmpty()) {
                        val chartW = (size.width - 140f).coerceAtLeast(100f)
                        val pxPerCandle = chartW / visibleCount
                        val maxScroll = (candles.size - visibleCount).coerceAtLeast(0f)
                        scrollOffset = (scrollOffset + pan.x / pxPerCandle).coerceIn(0f, maxScroll)
                    }
                }
            }
            .pointerInput(candles, activeDrawingTool, visibleCount, scrollOffset, magnetSnap) {
                detectTapGestures { offset ->
                    if (candles.isEmpty()) return@detectTapGestures
                    val rightAxisW = 140f
                    val chartW = (size.width - rightAxisW).coerceAtLeast(100f)
                    val topPad = 24f
                    val volReserve = if (overlays.showVolume) size.height * 0.14f else 0f
                    val chartH = (size.height - topPad - volReserve - 28f).coerceAtLeast(80f)

                    val vis = visibleCount.toInt().coerceIn(10, candles.size)
                    val endIdx = (candles.size - scrollOffset.toInt()).coerceIn(vis, candles.size)
                    val startIdx = (endIdx - vis).coerceAtLeast(0)
                    val slice = candles.subList(startIdx, endIdx)
                    val minP = slice.minOf { it.low }
                    val maxP = slice.maxOf { it.high }
                    val pad = ((maxP - minP) * 0.08).coerceAtLeast(maxP * 0.0005)
                    val lo = minP - pad
                    val hi = maxP + pad

                    val localIdx = ((offset.x / chartW) * slice.size).toInt().coerceIn(0, slice.lastIndex)
                    val absIdx = startIdx + localIdx
                    val candle = candles[absIdx]
                    val rawTappedPrice = hi - ((offset.y - topPad) / chartH).coerceIn(0f, 1f) * (hi - lo)
                    val tappedPrice = if (magnetSnap && activeDrawingTool != null) {
                        listOf(candle.high, candle.low, candle.open, candle.close)
                            .minByOrNull { kotlin.math.abs(it - rawTappedPrice) } ?: rawTappedPrice
                    } else {
                        rawTappedPrice
                    }

                    if (activeDrawingTool != null) {
                        when (activeDrawingTool) {
                            DrawingType.HORIZONTAL_LINE -> {
                                onDrawingCreated(DrawingType.HORIZONTAL_LINE, tappedPrice, candle.openTimeMs, null, null)
                                pendingAnchor = null
                            }
                            DrawingType.TRENDLINE, DrawingType.RECTANGLE, DrawingType.FIBONACCI -> {
                                val first = pendingAnchor
                                if (first == null) {
                                    pendingAnchor = tappedPrice to candle.openTimeMs
                                } else {
                                    onDrawingCreated(activeDrawingTool, first.first, first.second, tappedPrice, candle.openTimeMs)
                                    pendingAnchor = null
                                }
                            }
                        }
                    } else {
                        crosshairIndex = if (crosshairIndex == absIdx) null else absIdx
                        onCrosshairCandle(crosshairIndex?.let { candles.getOrNull(it) })
                    }
                }
            }
            .pointerInput(candles, activeDrawingTool) {
                if (activeDrawingTool == null) {
                    detectHorizontalDragGestures { _, dragAmount ->
                        if (candles.isNotEmpty()) {
                            val chartW = (size.width - 140f).coerceAtLeast(100f)
                            val pxPerCandle = chartW / visibleCount
                            val maxScroll = (candles.size - visibleCount).coerceAtLeast(0f)
                            scrollOffset = (scrollOffset + dragAmount / pxPerCandle).coerceIn(0f, maxScroll)
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (candles.isEmpty()) return@Canvas

            val rightAxisW = 140f
            val chartW = (size.width - rightAxisW).coerceAtLeast(100f)
            val topPad = 24f
            val bottomPad = 28f
            val volHeight = if (overlays.showVolume) size.height * 0.14f else 0f
            val chartH = (size.height - topPad - bottomPad - volHeight).coerceAtLeast(80f)

            val vis = visibleCount.toInt().coerceIn(10, candles.size)
            val endIdx = (candles.size - scrollOffset.toInt()).coerceIn(vis, candles.size)
            val startIdx = (endIdx - vis).coerceAtLeast(0)
            val slice = candles.subList(startIdx, endIdx)

            val minRaw = slice.minOf { it.low }
            val maxRaw = slice.maxOf { it.high }
            val pad = ((maxRaw - minRaw) * 0.08).coerceAtLeast(maxRaw * 0.0005)
            val lo = minRaw - pad
            val hi = maxRaw + pad
            val span = (hi - lo).coerceAtLeast(1e-9)

            fun priceToY(p: Double): Float = topPad + ((hi - p) / span * chartH).toFloat()
            fun absIdxToX(idx: Int): Float = ((idx - startIdx) + 0.5f) * (chartW / slice.size)
            fun timeToX(ts: Long): Float {
                val nearest = candles.indexOfFirst { it.openTimeMs >= ts }.takeIf { it >= 0 } ?: candles.lastIndex
                return absIdxToX(nearest)
            }

            val candleStep = chartW / slice.size
            val bodyWidth = (candleStep * 0.64f).coerceIn(2f, 20f)
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            val labelPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#94A3B8")
                textSize = 24f
                isAntiAlias = true
                typeface = android.graphics.Typeface.MONOSPACE
            }

            // Grid + Price axis labels
            val gridSteps = 5
            for (g in 0..gridSteps) {
                val p = lo + (span * g / gridSteps)
                val y = priceToY(p)
                drawLine(ObsidianBorderSubtle, Offset(0f, y), Offset(chartW, y), strokeWidth = 1f)
                drawContext.canvas.nativeCanvas.drawText(
                    FormatUtils.formatPrice(p, symbol),
                    chartW + 10f,
                    y + 8f,
                    labelPaint
                )
            }

            // Premium / Discount Overlay
            if (overlays.showPremiumDiscount && smc?.premiumDiscount != null) {
                val pd = smc.premiumDiscount
                val eqY = priceToY(pd.equilibrium)
                val highY = priceToY(pd.swingHigh).coerceIn(topPad, topPad + chartH)
                val lowY = priceToY(pd.swingLow).coerceIn(topPad, topPad + chartH)
                if (eqY > highY) {
                    drawRect(VioletAi.copy(alpha = 0.045f), Offset(0f, highY), Size(chartW, eqY - highY))
                }
                if (lowY > eqY) {
                    drawRect(CyanInfo.copy(alpha = 0.045f), Offset(0f, eqY), Size(chartW, lowY - eqY))
                }
                if (eqY in topPad..(topPad + chartH)) {
                    drawLine(AmberWarn.copy(alpha = 0.55f), Offset(0f, eqY), Offset(chartW, eqY), strokeWidth = 1.5f, pathEffect = dashEffect)
                    labelPaint.color = AmberWarn.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("EQ 50%", 10f, eqY - 6f, labelPaint)
                    labelPaint.color = TextSecondary.toArgb()
                }
            }

            // Fair Value Gaps (FVG) — distinct teal/magenta colors so they never blend with candles
            if (overlays.showFvg && smc != null) {
                smc.fvgs.takeLast(14).forEach { fvg ->
                    if (fvg.mitigation == MitigationStatus.MITIGATED) return@forEach
                    val x1 = absIdxToX(fvg.formationIndex).coerceIn(0f, chartW)
                    val yTop = priceToY(fvg.upper).coerceIn(topPad, topPad + chartH)
                    val yBot = priceToY(fvg.lower).coerceIn(topPad, topPad + chartH)
                    if (yBot - yTop < 2f) return@forEach
                    val c = if (fvg.direction == MarketBias.BULLISH) ChartFvgBull else ChartFvgBear
                    val alpha = if (fvg.mitigation == MitigationStatus.PARTIAL) 0.12f else 0.22f
                    drawRect(c.copy(alpha = alpha), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(12f), yBot - yTop))
                    drawRect(c.copy(alpha = 0.55f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(12f), yBot - yTop), style = Stroke(1f))
                    labelPaint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("FVG (${fvg.mitigation.label})", x1 + 6f, yTop - 4f, labelPaint)
                    labelPaint.color = TextSecondary.toArgb()
                }
            }

            // Order Blocks (OB)
            if (overlays.showOrderBlocks && smc != null) {
                smc.orderBlocks.takeLast(8).forEach { ob ->
                    if (ob.mitigation == MitigationStatus.MITIGATED) return@forEach
                    val x1 = absIdxToX(ob.originIndex).coerceIn(0f, chartW)
                    val yTop = priceToY(ob.upper).coerceIn(topPad, topPad + chartH)
                    val yBot = priceToY(ob.lower).coerceIn(topPad, topPad + chartH)
                    val c = if (ob.direction == MarketBias.BULLISH) CyanInfo else VioletAi
                    drawRect(c.copy(alpha = 0.18f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(16f), (yBot - yTop).coerceAtLeast(6f)))
                    drawRect(c.copy(alpha = 0.65f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(16f), (yBot - yTop).coerceAtLeast(6f)), style = Stroke(1.2f))
                    labelPaint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("OB (${ob.direction.label})", x1 + 6f, yTop + 18f, labelPaint)
                    labelPaint.color = TextSecondary.toArgb()
                }
            }

            // Rejection Blocks (RB)
            if (overlays.showRejectionBlocks && smc != null) {
                smc.rejectionBlocks.takeLast(6).forEach { rb ->
                    if (rb.mitigation == MitigationStatus.MITIGATED) return@forEach
                    val x1 = absIdxToX(rb.originIndex).coerceIn(0f, chartW)
                    val yTop = priceToY(rb.upper).coerceIn(topPad, topPad + chartH)
                    val yBot = priceToY(rb.lower).coerceIn(topPad, topPad + chartH)
                    val c = if (rb.direction == MarketBias.BULLISH) BullishGreen else BearishRed
                    drawRect(c.copy(alpha = 0.16f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(14f), (yBot - yTop).coerceAtLeast(6f)))
                    drawRect(c.copy(alpha = 0.6f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(14f), (yBot - yTop).coerceAtLeast(6f)), style = Stroke(1.1f))
                    labelPaint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("RB (${rb.direction.label})", x1 + 6f, yTop + 16f, labelPaint)
                    labelPaint.color = TextSecondary.toArgb()
                }
            }

            // Breaker Blocks (BB)
            if (overlays.showBreakerBlocks && smc != null) {
                smc.breakerBlocks.takeLast(6).forEach { bb ->
                    if (bb.mitigation == MitigationStatus.MITIGATED) return@forEach
                    val x1 = absIdxToX(bb.originIndex).coerceIn(0f, chartW)
                    val yTop = priceToY(bb.upper).coerceIn(topPad, topPad + chartH)
                    val yBot = priceToY(bb.lower).coerceIn(topPad, topPad + chartH)
                    val c = GoldAccent
                    drawRect(c.copy(alpha = 0.18f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(14f), (yBot - yTop).coerceAtLeast(6f)))
                    drawRect(c.copy(alpha = 0.65f), Offset(x1, yTop), Size((chartW - x1).coerceAtLeast(14f), (yBot - yTop).coerceAtLeast(6f)), style = Stroke(1.2f))
                    labelPaint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText("BB (${bb.direction.label})", x1 + 6f, yTop + 16f, labelPaint)
                    labelPaint.color = TextSecondary.toArgb()
                }
            }

            // Swing Structure Labels (HH, HL, LH, LL) on confirmed swing points
            if (overlays.showStructure && smc != null) {
                val allSwings = smc.externalSwings.filter { it.confirmed }
                allSwings.forEach { sw ->
                    val x = absIdxToX(sw.index)
                    val y = priceToY(sw.price)
                    if (x in 0f..chartW && y in topPad..(topPad + chartH)) {
                        val lbl = sw.label?.short ?: if (sw.type == SwingType.HIGH) "H" else "L"
                        val col = if (sw.type == SwingType.HIGH) BullishGreen else BearishRed
                        drawCircle(col, radius = 4f, center = Offset(x, y))
                        labelPaint.color = col.toArgb()
                        val textY = if (sw.type == SwingType.HIGH) y - 10f else y + 22f
                        drawContext.canvas.nativeCanvas.drawText(lbl, x - 12f, textY, labelPaint)
                        labelPaint.color = TextSecondary.toArgb()
                    }
                }
            }

            // Equal Liquidity Pools (EQH / EQL only — individual Swing High/Low lines & labels omitted)
            if (overlays.showLiquidity && smc != null) {
                smc.liquidityLevels
                    .filter { it.equalCount >= 2 && !it.label.startsWith("Swing ") }
                    .take(4)
                    .forEach { lvl ->
                        val y = priceToY(lvl.price)
                        if (y !in topPad..(topPad + chartH)) return@forEach
                        val color = if (lvl.side.name == "BUY_SIDE") GoldAccent else CyanInfo
                        drawLine(color.copy(alpha = if (lvl.swept) 0.3f else 0.75f), Offset(0f, y), Offset(chartW, y), strokeWidth = 1.3f, pathEffect = dashEffect)
                        labelPaint.color = if (lvl.side.name == "BUY_SIDE") android.graphics.Color.parseColor("#F2C94C") else android.graphics.Color.parseColor("#38BDF8")
                        drawContext.canvas.nativeCanvas.drawText(if (lvl.swept) "${lvl.label} (swept)" else lvl.label, 8f, y - 5f, labelPaint)
                        labelPaint.color = android.graphics.Color.parseColor("#94A3B8")
                    }
            }

            // Session High/Low & PDH/PDL Levels
            if (overlays.showSessionLevels) {
                listOf(
                    "PDH" to sessionLevels.previousDayHigh,
                    "PDL" to sessionLevels.previousDayLow,
                    "LON H" to sessionLevels.londonHigh,
                    "LON L" to sessionLevels.londonLow,
                    "ASIA H" to sessionLevels.asianHigh,
                    "ASIA L" to sessionLevels.asianLow
                ).forEach { (tag, px) ->
                    if (px == null) return@forEach
                    val y = priceToY(px)
                    if (y !in topPad..(topPad + chartH)) return@forEach
                    drawLine(AmberWarn.copy(alpha = 0.5f), Offset(0f, y), Offset(chartW, y), strokeWidth = 1f, pathEffect = dashEffect)
                    labelPaint.color = android.graphics.Color.parseColor("#F59E0B")
                    drawContext.canvas.nativeCanvas.drawText(tag, chartW - 88f, y - 4f, labelPaint)
                    labelPaint.color = android.graphics.Color.parseColor("#94A3B8")
                }
            }

            // Volume histogram
            if (overlays.showVolume) {
                val maxVol = slice.maxOf { it.volume }.coerceAtLeast(1e-9)
                val volBase = size.height - bottomPad
                slice.forEachIndexed { i, c ->
                    val x = (i + 0.5f) * candleStep
                    val vh = ((c.volume / maxVol) * volHeight * 0.85f).toFloat()
                    val col = if (c.bullish) BullishGreen.copy(alpha = 0.25f) else BearishRed.copy(alpha = 0.25f)
                    drawRect(col, Offset(x - bodyWidth / 2f, volBase - vh), Size(bodyWidth, vh))
                }
            }

            // Candlesticks
            slice.forEachIndexed { i, c ->
                val x = (i + 0.5f) * candleStep
                val col = if (c.bullish) BullishGreen else BearishRed
                val yHigh = priceToY(c.high)
                val yLow = priceToY(c.low)
                val yTop = priceToY(c.bodyTop)
                val yBot = priceToY(c.bodyBottom)
                val bHeight = (yBot - yTop).coerceAtLeast(2f)

                drawLine(col, Offset(x, yHigh), Offset(x, yLow), strokeWidth = 1.6f)
                drawRect(col, Offset(x - bodyWidth / 2f, yTop), Size(bodyWidth, bHeight))
            }

            // Structure Events (BOS / CHOCH / MSS) — distinct blue/orange palette
            if (overlays.showStructure && smc != null) {
                smc.structureEvents
                    .filter { it.tier == StructureTier.EXTERNAL && it.breakCandleIndex in startIdx until endIdx }
                    .takeLast(8)
                    .forEach { ev ->
                        val x1 = absIdxToX(ev.brokenSwingIndex).coerceIn(0f, chartW)
                        val x2 = absIdxToX(ev.breakCandleIndex).coerceIn(x1 + 10f, chartW)
                        val y = priceToY(ev.levelPrice)
                        if (y !in topPad..(topPad + chartH)) return@forEach
                        val col = if (ev.direction == MarketBias.BULLISH) ChartStructBull else ChartStructBear
                        drawLine(col, Offset(x1, y), Offset(x2, y), strokeWidth = 2f)
                        labelPaint.color = col.toArgb()
                        val tag = if (ev.type == StructureEventType.MSS) "MSS" else ev.type.label
                        drawContext.canvas.nativeCanvas.drawText(tag, (x1 + x2) / 2f - 20f, y - 6f, labelPaint)
                        labelPaint.color = TextSecondary.toArgb()
                    }
            }

            // User Saved Drawings (always visually distinct from candle green/red)
            savedDrawings.forEach { d ->
                val color = if (d.drawingType == DrawingType.RECTANGLE.name && d.colorHex == 0xFF00E59BL) {
                    ChartDrawBox
                } else {
                    Color(d.colorHex)
                }
                when (d.drawingType) {
                    DrawingType.HORIZONTAL_LINE.name -> {
                        val y = priceToY(d.price1)
                        if (y in topPad..(topPad + chartH)) {
                            drawLine(color, Offset(0f, y), Offset(chartW, y), strokeWidth = 2.2f)
                            labelPaint.color = color.toArgb()
                            drawContext.canvas.nativeCanvas.drawText(d.label.ifBlank { FormatUtils.formatPrice(d.price1, symbol) }, 12f, y - 6f, labelPaint)
                            labelPaint.color = TextSecondary.toArgb()
                        }
                    }
                    DrawingType.TRENDLINE.name -> {
                        val p2 = d.price2 ?: return@forEach
                        val t2 = d.time2Ms ?: return@forEach
                        drawLine(color, Offset(timeToX(d.time1Ms), priceToY(d.price1)), Offset(timeToX(t2), priceToY(p2)), strokeWidth = 2.4f)
                    }
                    DrawingType.RECTANGLE.name -> {
                        val p2 = d.price2 ?: return@forEach
                        val t2 = d.time2Ms ?: return@forEach
                        val x1 = minOf(timeToX(d.time1Ms), timeToX(t2))
                        val x2 = maxOf(timeToX(d.time1Ms), timeToX(t2))
                        val y1 = minOf(priceToY(d.price1), priceToY(p2))
                        val y2 = maxOf(priceToY(d.price1), priceToY(p2))
                        drawRect(color.copy(alpha = 0.14f), Offset(x1, y1), Size((x2 - x1).coerceAtLeast(8f), (y2 - y1).coerceAtLeast(4f)))
                        drawRect(color, Offset(x1, y1), Size((x2 - x1).coerceAtLeast(8f), (y2 - y1).coerceAtLeast(4f)), style = Stroke(1.6f))
                    }
                    DrawingType.FIBONACCI.name -> {
                        val p2 = d.price2 ?: return@forEach
                        val hiF = maxOf(d.price1, p2)
                        val loF = minOf(d.price1, p2)
                        val range = hiF - loF
                        fibLevels.forEach { lvl ->
                            val ratio = if (d.reversed) 1.0 - lvl else lvl
                            val price = loF + range * ratio
                            val y = priceToY(price)
                            if (y !in topPad..(topPad + chartH)) return@forEach
                            val fibCol = when {
                                lvl in 0.618..0.786 -> GoldAccent
                                lvl > 0.5 -> VioletAi
                                lvl < 0.5 -> CyanInfo
                                else -> AmberWarn
                            }
                            drawLine(fibCol.copy(alpha = 0.8f), Offset(0f, y), Offset(chartW, y), strokeWidth = 1.4f, pathEffect = dashEffect)
                            labelPaint.color = fibCol.toArgb()
                            drawContext.canvas.nativeCanvas.drawText("${String.format(java.util.Locale.US, "%.1f%%", lvl * 100)} (${FormatUtils.formatPrice(price, symbol)})", 10f, y - 4f, labelPaint)
                        }
                        labelPaint.color = TextSecondary.toArgb()
                    }
                }
            }

            // Active Signal Levels (Entry, SL, TP1, TP2) + Shaded R:R Zone
            activeTradePlan?.let { plan ->
                val yEntry = priceToY(plan.entryMid).coerceIn(topPad, topPad + chartH)
                val ySl = priceToY(plan.stopLoss).coerceIn(topPad, topPad + chartH)
                val yTp2 = priceToY(plan.takeProfit2).coerceIn(topPad, topPad + chartH)
                val riskTop = minOf(yEntry, ySl)
                val riskH = (maxOf(yEntry, ySl) - riskTop)
                if (riskH > 2f) {
                    drawRect(ChartSignalSl.copy(alpha = 0.08f), Offset(0f, riskTop), Size(chartW, riskH))
                }
                val rewardTop = minOf(yEntry, yTp2)
                val rewardH = (maxOf(yEntry, yTp2) - rewardTop)
                if (rewardH > 2f) {
                    drawRect(ChartSignalTp2.copy(alpha = 0.07f), Offset(0f, rewardTop), Size(chartW, rewardH))
                }

                val sidePrefix = if (plan.direction == MarketBias.BULLISH) "BUY" else "SELL"
                val signalLevels = listOf(
                    Triple("$sidePrefix ENTRY", plan.entryMid, GoldAccent to GoldAccent.toArgb()),
                    Triple("SL", plan.stopLoss, ChartSignalSl to ChartSignalSl.toArgb()),
                    Triple("TP1", plan.takeProfit1, CyanInfo to CyanInfo.toArgb()),
                    Triple("TP2", plan.takeProfit2, ChartSignalTp2 to ChartSignalTp2.toArgb())
                )
                val pillBgPaint = Paint().apply {
                    color = android.graphics.Color.parseColor("#CC0B1118")
                    isAntiAlias = true
                }
                val textBounds = android.graphics.Rect()
                signalLevels.forEachIndexed { idx, (tag, px, colors) ->
                    val y = priceToY(px)
                    val formatted = "$tag ${FormatUtils.formatPrice(px, symbol)}"
                    labelPaint.color = colors.second
                    labelPaint.getTextBounds(formatted, 0, formatted.length, textBounds)
                    val pillW = textBounds.width() + 18f
                    val pillH = 28f
                    if (y in topPad..(topPad + chartH)) {
                        drawLine(
                            colors.first.copy(alpha = 0.92f),
                            Offset(0f, y),
                            Offset(chartW, y),
                            strokeWidth = 2.2f,
                            pathEffect = dashEffect
                        )
                        val pillTop = (y - pillH - 2f).coerceIn(topPad, topPad + chartH - pillH)
                        drawContext.canvas.nativeCanvas.drawRoundRect(
                            8f,
                            pillTop,
                            8f + pillW,
                            pillTop + pillH,
                            8f,
                            8f,
                            pillBgPaint
                        )
                        drawContext.canvas.nativeCanvas.drawText(formatted, 16f, pillTop + 20f, labelPaint)
                    } else {
                        val arrowTag = if (y < topPad) "▲ $formatted" else "▼ $formatted"
                        labelPaint.getTextBounds(arrowTag, 0, arrowTag.length, textBounds)
                        val edgeW = textBounds.width() + 18f
                        val edgeTop = if (y < topPad) topPad + 4f + idx * 30f else topPad + chartH - pillH - 4f - idx * 30f
                        if (edgeTop in topPad..(topPad + chartH - pillH)) {
                            drawContext.canvas.nativeCanvas.drawRoundRect(
                                8f,
                                edgeTop,
                                8f + edgeW,
                                edgeTop + pillH,
                                8f,
                                8f,
                                pillBgPaint
                            )
                            drawContext.canvas.nativeCanvas.drawText(arrowTag, 16f, edgeTop + 20f, labelPaint)
                        }
                    }
                }
                labelPaint.color = android.graphics.Color.parseColor("#94A3B8")
            }

            // Live Bid line (if distinct from last price)
            bidPrice?.let { b ->
                val by = priceToY(b)
                if (by in topPad..(topPad + chartH) && kotlin.math.abs(b - slice.last().close) > 1e-8) {
                    drawLine(CyanInfo.copy(alpha = 0.55f), Offset(0f, by), Offset(chartW, by), strokeWidth = 1f, pathEffect = dashEffect)
                }
            }

            // Live last price line
            val lastPrice = slice.last().close
            val lastY = priceToY(lastPrice).coerceIn(topPad, topPad + chartH)
            val liveCol = if (slice.last().bullish) BullishGreen else BearishRed
            drawLine(liveCol.copy(alpha = 0.8f), Offset(0f, lastY), Offset(chartW, lastY), strokeWidth = 1.4f, pathEffect = dashEffect)
            drawRect(liveCol, Offset(chartW + 2f, lastY - 16f), Size(rightAxisW - 6f, 32f))
            labelPaint.color = android.graphics.Color.parseColor("#022016")
            drawContext.canvas.nativeCanvas.drawText(FormatUtils.formatPrice(lastPrice, symbol), chartW + 8f, lastY + 8f, labelPaint)

            // Bottom time axis labels
            val axisY = size.height - 6f
            drawLine(ObsidianBorderSubtle, Offset(0f, size.height - bottomPad), Offset(chartW, size.height - bottomPad), strokeWidth = 1f)
            labelPaint.color = TextSecondary.toArgb()
            val timeSlots = 4
            for (slot in 0..timeSlots) {
                val localIdx = ((slice.lastIndex * slot) / timeSlots).coerceIn(0, slice.lastIndex)
                val ts = slice[localIdx].openTimeMs
                val x = ((localIdx + 0.5f) * candleStep).coerceIn(6f, chartW - 68f)
                val txt = if (isDailyOrHigher) TimeUtils.formatShortDate(ts, tzId) else TimeUtils.formatTimeOnly(ts, tzId)
                drawContext.canvas.nativeCanvas.drawText(txt, x, axisY, labelPaint)
            }

            // Pending 2-point drawing anchor
            pendingAnchor?.let { (p, t) ->
                drawCircle(GoldAccent, radius = 8f, center = Offset(timeToX(t).coerceIn(0f, chartW), priceToY(p)))
            }

            // Crosshair
            crosshairIndex?.takeIf { it in startIdx until endIdx }?.let { absIdx ->
                val x = absIdxToX(absIdx)
                val y = priceToY(candles[absIdx].close)
                drawLine(Color.White.copy(alpha = 0.45f), Offset(x, topPad), Offset(x, size.height - bottomPad), strokeWidth = 1f, pathEffect = dashEffect)
                drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, y), Offset(chartW, y), strokeWidth = 1f, pathEffect = dashEffect)
            }
        }
    }
}
