package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.core.TimeUtils
import com.example.data.local.ChartOverlaySettings
import com.example.data.model.Candle
import com.example.data.model.DrawingType
import com.example.data.model.FeedStatus
import com.example.data.model.MarketBias
import com.example.data.model.SavedDrawing
import com.example.data.model.SupportedInstruments
import com.example.data.model.Timeframe
import com.example.ui.components.BiasBadge
import com.example.ui.components.ErrorStateView
import com.example.ui.components.FeedStatusBadge
import com.example.ui.components.InteractiveCandlestickChart
import com.example.ui.components.LoadingStateView
import com.example.ui.components.MetricCell
import com.example.ui.components.StatusPill
import com.example.ui.theme.BearishRed
import com.example.ui.theme.BearishRedMuted
import com.example.ui.theme.BullishGreen
import com.example.ui.theme.BullishGreenMuted
import com.example.ui.theme.CyanInfo
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.MonoPriceSmall
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceVariant
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.ui.viewmodel.MarketUiState

@Composable
fun ChartScreen(
    state: MarketUiState,
    tzId: String,
    overlays: ChartOverlaySettings,
    savedDrawings: List<SavedDrawing>,
    watchlistSymbols: Set<String> = emptySet(),
    onSelectSymbol: (String) -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onRefresh: () -> Unit,
    onUpdateOverlays: (ChartOverlaySettings) -> Unit,
    onSaveDrawing: (SavedDrawing) -> Unit,
    onDeleteDrawing: (String) -> Unit,
    onToggleWatchlist: (String) -> Unit = {}
) {
    var symbolMenuOpen by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var activeTool by remember { mutableStateOf<DrawingType?>(null) }
    var hoveredCandle by remember { mutableStateOf<Candle?>(null) }
    val isWatched = state.selectedSymbol in watchlistSymbols
    val mtfMatch = state.mtfResult?.takeIf { it.symbol.equals(state.selectedSymbol, ignoreCase = true) }
    val activePlan = mtfMatch?.tradePlan ?: state.chartSignalPlan
    val signalBadgeText = when {
        mtfMatch?.tradePlan != null -> "MTF ${mtfMatch.status.label.uppercase()}"
        state.chartSignalPlan != null -> "CHART ${state.selectedTimeframe.code}"
        else -> null
    }

    val symbolDrawings = savedDrawings.filter {
        it.symbol.equals(state.selectedSymbol, true) && it.timeframe == state.selectedTimeframe.code
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Instrument + Timeframe Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box {
                Surface(
                    onClick = { symbolMenuOpen = true },
                    shape = RoundedCornerShape(10.dp),
                    color = ObsidianSurfaceVariant,
                    modifier = Modifier
                        .height(48.dp)
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(10.dp))
                        .testTag("chart_symbol_picker")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(state.selectedSymbol, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                        Spacer(Modifier.width(8.dp))
                        FeedStatusBadge(state.selectedQuote?.feedStatus ?: FeedStatus.CONNECTING, wsLive = state.wsConnected)
                    }
                }
                DropdownMenu(expanded = symbolMenuOpen, onDismissRequest = { symbolMenuOpen = false }) {
                    SupportedInstruments.list.forEach { inst ->
                        DropdownMenuItem(
                            text = { Text("${inst.symbol} · ${inst.provider.displayName}") },
                            onClick = {
                                symbolMenuOpen = false
                                onSelectSymbol(inst.symbol)
                            }
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onToggleWatchlist(state.selectedSymbol) },
                    modifier = Modifier.testTag("chart_watchlist_toggle")
                ) {
                    Icon(
                        imageVector = if (isWatched) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription = if (isWatched) "Remove from signal watchlist" else "Add to signal watchlist",
                        tint = if (isWatched) GoldAccent else TextSecondary
                    )
                }
                Box {
                    IconButton(onClick = { layersOpen = true }, modifier = Modifier.testTag("chart_layers_button")) {
                        Icon(Icons.Outlined.Layers, contentDescription = "SMC Overlay Layers", tint = CyanInfo)
                    }
                    DropdownMenu(expanded = layersOpen, onDismissRequest = { layersOpen = false }) {
                        OverlayToggleItem("Volume", overlays.showVolume) { onUpdateOverlays(overlays.copy(showVolume = it)) }
                        OverlayToggleItem("Swings (HH/HL/LH/LL)", overlays.showSwings) { onUpdateOverlays(overlays.copy(showSwings = it)) }
                        OverlayToggleItem("Structure (BOS/CHOCH/MSS)", overlays.showStructure) { onUpdateOverlays(overlays.copy(showStructure = it)) }
                        OverlayToggleItem("Fair Value Gaps", overlays.showFvg) { onUpdateOverlays(overlays.copy(showFvg = it)) }
                        OverlayToggleItem("Order Blocks", overlays.showOrderBlocks) { onUpdateOverlays(overlays.copy(showOrderBlocks = it)) }
                        OverlayToggleItem("Liquidity (BSL/SSL)", overlays.showLiquidity) { onUpdateOverlays(overlays.copy(showLiquidity = it)) }
                        OverlayToggleItem("Premium / Discount", overlays.showPremiumDiscount) { onUpdateOverlays(overlays.copy(showPremiumDiscount = it)) }
                        OverlayToggleItem("Session H/L & PDH/PDL", overlays.showSessionLevels) { onUpdateOverlays(overlays.copy(showSessionLevels = it)) }
                    }
                }
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("chart_refresh_button")) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh chart", tint = TextSecondary)
                }
            }
        }

        // Timeframe Bar (M1 .. W1)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Timeframe.entries.forEach { tf ->
                val enabled = tf in state.selectedInstrument.supportedTimeframes
                val selected = state.selectedTimeframe == tf
                FilterChip(
                    selected = selected,
                    onClick = { if (enabled) onSelectTimeframe(tf) },
                    enabled = enabled,
                    label = { Text(tf.code, style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldContainer,
                        selectedLabelColor = EmeraldPrimary
                    ),
                    modifier = Modifier.height(48.dp)
                )
            }
        }

        // OHLC Readout & SMC Bias Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurfaceVariant)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val c = hoveredCandle ?: state.candles.lastOrNull()
            if (c != null) {
                Text(
                    text = "O:${FormatUtils.formatPrice(c.open, state.selectedSymbol)} H:${FormatUtils.formatPrice(c.high, state.selectedSymbol)} L:${FormatUtils.formatPrice(c.low, state.selectedSymbol)} C:${FormatUtils.formatPrice(c.close, state.selectedSymbol)}",
                    style = MonoPriceSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text("No candle data", style = MonoPriceSmall, color = TextTertiary, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(8.dp))
            state.smcResult?.let { BiasBadge(it.bias) }
        }

        // Visible Chart-Grounded BUY / SELL Signal Strip
        if (activePlan != null) {
            val isBuy = activePlan.direction == MarketBias.BULLISH
            val accent = if (isBuy) BullishGreen else BearishRed
            val bg = if (isBuy) BullishGreenMuted else BearishRedMuted
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .border(1.dp, accent.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("chart_signal_banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            text = if (isBuy) "BUY SIGNAL" else "SELL SIGNAL",
                            color = accent,
                            backgroundColor = bg,
                            showDot = true
                        )
                        if (signalBadgeText != null) {
                            StatusPill(
                                text = signalBadgeText,
                                color = CyanInfo,
                                backgroundColor = ObsidianSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "R:R ${FormatUtils.formatRatio(activePlan.riskRewardTp2)}",
                        style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                        color = accent
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Entry", FormatUtils.formatPrice(activePlan.entryMid, state.selectedSymbol), GoldAccent, Modifier.weight(1f))
                    MetricCell("SL", FormatUtils.formatPrice(activePlan.stopLoss, state.selectedSymbol), BearishRed, Modifier.weight(1f))
                    MetricCell("TP1", FormatUtils.formatPrice(activePlan.takeProfit1, state.selectedSymbol), CyanInfo, Modifier.weight(1f))
                    MetricCell("TP2", FormatUtils.formatPrice(activePlan.takeProfit2, state.selectedSymbol), BullishGreen, Modifier.weight(1f))
                }
            }
        } else if (state.smcResult != null && !state.candlesLoading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chart Signal (${state.selectedTimeframe.code}): ${state.smcResult.bias.label} — awaiting directional BOS/CHOCH & swing structure",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Interactive Candlestick Chart Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when {
                state.candlesLoading -> LoadingStateView("Loading ${state.selectedSymbol} ${state.selectedTimeframe.code}...")
                state.candlesError != null -> ErrorStateView(
                    message = state.candlesError,
                    offline = true,
                    onRetry = onRefresh
                )
                else -> InteractiveCandlestickChart(
                    symbol = state.selectedSymbol,
                    candles = state.candles,
                    smc = state.smcResult,
                    sessionLevels = state.sessionLevels,
                    overlays = overlays,
                    savedDrawings = symbolDrawings,
                    activeDrawingTool = activeTool,
                    onDrawingCreated = { type, p1, t1, p2, t2 ->
                        onSaveDrawing(
                            SavedDrawing(
                                symbol = state.selectedSymbol,
                                timeframe = state.selectedTimeframe.code,
                                drawingType = type.name,
                                price1 = p1,
                                time1Ms = t1,
                                price2 = p2,
                                time2Ms = t2,
                                colorHex = when (type) {
                                    DrawingType.HORIZONTAL_LINE -> 0xFF38BDF8
                                    DrawingType.TRENDLINE -> 0xFFF2C94C
                                    DrawingType.RECTANGLE -> 0xFF00E59B
                                    DrawingType.FIBONACCI -> 0xFFF59E0B
                                },
                                label = "${type.label} ${FormatUtils.formatPrice(p1, state.selectedSymbol)}"
                            )
                        )
                        activeTool = null
                    },
                    onCrosshairCandle = { hoveredCandle = it },
                    activeTradePlan = activePlan,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Drawing Toolbar & Active Hint
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .border(1.dp, ObsidianBorder)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            if (activeTool != null) {
                Text(
                    text = if (activeTool == DrawingType.HORIZONTAL_LINE) {
                        "Tap chart to place horizontal line (auto-saved to cloud)."
                    } else {
                        "Tap 2 points on chart to draw ${activeTool!!.label}."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = GoldAccent,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DrawingType.entries.forEach { tool ->
                    val selected = activeTool == tool
                    FilterChip(
                        selected = selected,
                        onClick = { activeTool = if (selected) null else tool },
                        label = { Text(tool.label) },
                        modifier = Modifier.height(48.dp)
                    )
                }
                if (symbolDrawings.isNotEmpty()) {
                    IconButton(
                        onClick = { symbolDrawings.lastOrNull()?.let { onDeleteDrawing(it.id) } },
                        modifier = Modifier.testTag("chart_delete_last_drawing")
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete latest drawing", tint = TextSecondary)
                    }
                    Text("${symbolDrawings.size} saved", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                }
            }
            Text(
                text = "Pinch to zoom · Drag to pan · Tap candle for crosshair · Times in ${TimeUtils.tzShortLabel(tzId)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
    }
}

@Composable
private fun OverlayToggleItem(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(12.dp))
                Switch(checked = checked, onCheckedChange = onToggle)
            }
        },
        onClick = { onToggle(!checked) }
    )
}
