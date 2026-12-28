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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AddAlert
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.core.TimeUtils
import com.example.core.TradeCopyHelper
import com.example.data.local.ChartOverlaySettings
import com.example.data.model.Candle
import com.example.data.model.DrawingType
import com.example.data.model.FeedStatus
import com.example.data.model.JournalTrade
import com.example.data.model.MarketBias
import com.example.data.model.PriceAlert
import com.example.data.model.SavedDrawing
import com.example.data.model.SupportedInstruments
import com.example.data.model.Timeframe
import com.example.domain.engine.TradeLifecycleEngine
import com.example.ui.components.BiasBadge
import com.example.ui.components.CopyablePriceCell
import com.example.ui.components.ErrorStateView
import com.example.ui.components.FeedStatusBadge
import com.example.ui.components.InteractiveCandlestickChart
import com.example.ui.components.LoadingStateView
import com.example.ui.components.QuickPriceAlertDialog
import com.example.ui.components.StatusPill
import com.example.ui.components.buildJournalTradeFromPlan
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberWarn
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
    defaultBalance: Double = 10_000.0,
    defaultRiskPct: Double = 1.0,
    onSelectSymbol: (String) -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onRefresh: () -> Unit,
    onUpdateOverlays: (ChartOverlaySettings) -> Unit,
    onSaveDrawing: (SavedDrawing) -> Unit,
    onDeleteDrawing: (String) -> Unit,
    onToggleWatchlist: (String) -> Unit = {},
    onAddAlert: (PriceAlert) -> Unit = {},
    onLogSignalToJournal: (JournalTrade) -> Unit = {},
    onSendToRiskCalc: (symbol: String, direction: MarketBias, entry: Double, sl: Double, tp: Double) -> Unit = { _, _, _, _, _ -> }
) {
    var symbolMenuOpen by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var drawingsDialogOpen by remember { mutableStateOf(false) }
    var alertDialogOpen by remember { mutableStateOf(false) }
    var magnetEnabled by remember { mutableStateOf(true) }
    var chartResetCounter by remember { mutableIntStateOf(0) }
    var activeTool by remember { mutableStateOf<DrawingType?>(null) }
    var hoveredCandle by remember { mutableStateOf<Candle?>(null) }
    val isWatched = state.selectedSymbol in watchlistSymbols
    val mtfMatch = state.mtfResult?.takeIf { it.symbol.equals(state.selectedSymbol, ignoreCase = true) }
    val activePlan = mtfMatch?.tradePlan ?: state.chartSignalPlan
    val lotBadge = remember(activePlan, state.selectedSymbol, defaultBalance, defaultRiskPct, state.quotes) {
        activePlan?.let {
            TradeLifecycleEngine.formatLotBadge(state.selectedSymbol, it, defaultBalance, defaultRiskPct, state.quotes)
        }
    }
    val newsWarning = remember(state.selectedSymbol, state.calendarEvents) {
        TradeLifecycleEngine.findUpcomingNewsWarning(state.selectedSymbol, state.calendarEvents)
    }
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
                        Column {
                            Text(
                                text = state.selectedSymbol,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1
                            )
                            val activeProv = com.example.ui.components.formatActiveProviderLabel(
                                symbol = state.selectedSymbol,
                                defaultProviderName = state.selectedInstrument.provider.displayName,
                                quote = state.selectedQuote
                            ).substringAfter("— ").trim()
                            Text(
                                text = activeProv,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (com.example.ui.components.isLiveProviderHighlight(state.selectedQuote)) BullishGreen else TextTertiary,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FeedStatusBadge(
                            status = state.selectedQuote?.feedStatus ?: FeedStatus.CONNECTING,
                            wsLive = state.wsConnected,
                            connectionStatus = state.selectedQuote?.connectionStatus
                        )
                    }
                }
                DropdownMenu(expanded = symbolMenuOpen, onDismissRequest = { symbolMenuOpen = false }) {
                    SupportedInstruments.list.forEach { inst ->
                        val q = state.quotes[inst.symbol]
                        DropdownMenuItem(
                            text = {
                                Text(
                                    com.example.ui.components.formatActiveProviderLabel(
                                        symbol = inst.symbol,
                                        defaultProviderName = inst.provider.displayName,
                                        quote = q
                                    )
                                )
                            },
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
                        OverlayToggleItem("Structure (HH/HL/LH/LL & BOS/CHOCH)", overlays.showStructure) { onUpdateOverlays(overlays.copy(showStructure = it)) }
                        OverlayToggleItem("Fair Value Gaps (FVG)", overlays.showFvg) { onUpdateOverlays(overlays.copy(showFvg = it)) }
                        OverlayToggleItem("Order Blocks (OB)", overlays.showOrderBlocks) { onUpdateOverlays(overlays.copy(showOrderBlocks = it)) }
                        OverlayToggleItem("Rejection Blocks (RB)", overlays.showRejectionBlocks) { onUpdateOverlays(overlays.copy(showRejectionBlocks = it)) }
                        OverlayToggleItem("Breaker Blocks (BB)", overlays.showBreakerBlocks) { onUpdateOverlays(overlays.copy(showBreakerBlocks = it)) }
                        OverlayToggleItem("Equal Highs/Lows (EQH/EQL)", overlays.showLiquidity) { onUpdateOverlays(overlays.copy(showLiquidity = it)) }
                        OverlayToggleItem("Premium / Discount", overlays.showPremiumDiscount) { onUpdateOverlays(overlays.copy(showPremiumDiscount = it)) }
                        OverlayToggleItem("Session H/L & PDH/PDL", overlays.showSessionLevels) { onUpdateOverlays(overlays.copy(showSessionLevels = it)) }
                    }
                }
                IconButton(
                    onClick = { alertDialogOpen = true },
                    modifier = Modifier.testTag("chart_quick_alert_button")
                ) {
                    Icon(Icons.Outlined.AddAlert, contentDescription = "Set price alert", tint = GoldAccent)
                }
                IconButton(
                    onClick = {
                        chartResetCounter++
                        hoveredCandle = null
                    },
                    modifier = Modifier.testTag("chart_reset_zoom")
                ) {
                    Icon(Icons.Outlined.CenterFocusStrong, contentDescription = "Jump to live & reset zoom", tint = TextSecondary)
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
            val spreadText = state.selectedQuote?.spread?.takeIf { it > 0.0 }?.let {
                " · Sp:${FormatUtils.formatPrice(it, state.selectedSymbol)}"
            }.orEmpty()
            if (c != null) {
                Text(
                    text = "O:${FormatUtils.formatPrice(c.open, state.selectedSymbol)} H:${FormatUtils.formatPrice(c.high, state.selectedSymbol)} L:${FormatUtils.formatPrice(c.low, state.selectedSymbol)} C:${FormatUtils.formatPrice(c.close, state.selectedSymbol)}$spreadText",
                    style = MonoPriceSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text("No candle data", style = MonoPriceSmall, color = TextTertiary, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(8.dp))
            state.smcResult?.let { BiasBadge(it.bias) }
        }

        // Visible Chart-Grounded BUY / SELL Signal Strip (1-tap copy on every level)
        if (activePlan != null) {
            val context = LocalContext.current
            val haptic = LocalHapticFeedback.current
            val isBuy = activePlan.direction == MarketBias.BULLISH
            val accent = if (isBuy) BullishGreen else BearishRed
            val bg = if (isBuy) BullishGreenMuted else BearishRedMuted
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .border(1.dp, accent.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("chart_signal_banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        Text(
                            text = "R:R ${FormatUtils.formatRatio(activePlan.riskRewardTp2)}",
                            style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                            color = accent
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                onLogSignalToJournal(
                                    buildJournalTradeFromPlan(
                                        symbol = state.selectedSymbol,
                                        plan = activePlan,
                                        balance = defaultBalance,
                                        riskPercent = defaultRiskPct,
                                        quotes = state.quotes,
                                        strategyLabel = "LK_FX Chart ${state.selectedTimeframe.code}",
                                        entryReason = mtfMatch?.directionAnalysis?.summaryExplanation
                                            ?: state.smcResult?.summaryExplanation.orEmpty(),
                                        signalId = "${state.selectedSymbol}_chart_${state.selectedTimeframe.code}"
                                    )
                                )
                            },
                            modifier = Modifier.testTag("chart_log_journal")
                        ) {
                            Icon(
                                Icons.Outlined.BookmarkAdd,
                                contentDescription = "Send signal to Trading Journal",
                                tint = EmeraldPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                onSendToRiskCalc(
                                    state.selectedSymbol,
                                    activePlan.direction,
                                    activePlan.entryMid,
                                    activePlan.stopLoss,
                                    activePlan.takeProfit2
                                )
                            },
                            modifier = Modifier.testTag("chart_send_risk_calc")
                        ) {
                            Icon(
                                Icons.Outlined.Calculate,
                                contentDescription = "Calculate lot size",
                                tint = GoldAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                TradeCopyHelper.copyFullSignal(context, state.selectedSymbol, activePlan)
                            },
                            modifier = Modifier.testTag("chart_copy_full_signal")
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = "Copy full signal",
                                tint = CyanInfo,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { TradeCopyHelper.openMetaTrader5(context) },
                            modifier = Modifier.testTag("chart_open_mt5")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open MetaTrader 5",
                                tint = EmeraldPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (lotBadge != null || activePlan.spreadWarning != null || newsWarning != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (lotBadge != null) {
                            StatusPill(
                                text = "Size: $lotBadge (${defaultRiskPct}%)",
                                color = EmeraldPrimary,
                                backgroundColor = EmeraldContainer
                            )
                        }
                        val warnMsg = newsWarning ?: activePlan.spreadWarning
                        if (warnMsg != null) {
                            Text(
                                text = warnMsg,
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberWarn,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CopyablePriceCell("Entry", FormatUtils.formatPrice(activePlan.entryMid, state.selectedSymbol), GoldAccent, Modifier.weight(1f), tag = "copy_chart_entry")
                    CopyablePriceCell("SL", FormatUtils.formatPrice(activePlan.stopLoss, state.selectedSymbol), BearishRed, Modifier.weight(1f), tag = "copy_chart_sl")
                    CopyablePriceCell("TP1", FormatUtils.formatPrice(activePlan.takeProfit1, state.selectedSymbol), CyanInfo, Modifier.weight(1f), tag = "copy_chart_tp1")
                    CopyablePriceCell("TP2", FormatUtils.formatPrice(activePlan.takeProfit2, state.selectedSymbol), BullishGreen, Modifier.weight(1f), tag = "copy_chart_tp2")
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
                                    DrawingType.RECTANGLE -> 0xFF818CF8
                                    DrawingType.FIBONACCI -> 0xFFF59E0B
                                },
                                label = "${type.label} ${FormatUtils.formatPrice(p1, state.selectedSymbol)}"
                            )
                        )
                        activeTool = null
                    },
                    onCrosshairCandle = { hoveredCandle = it },
                    activeTradePlan = activePlan,
                    tzId = tzId,
                    isDailyOrHigher = state.selectedTimeframe in setOf(Timeframe.D1, Timeframe.W1, Timeframe.MN1),
                    bidPrice = state.selectedQuote?.bid,
                    magnetSnap = magnetEnabled,
                    resetSignal = chartResetCounter,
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
                        "Tap chart to place horizontal line${if (magnetEnabled) " (OHLC Magnet ON)" else ""}."
                    } else {
                        "Tap 2 points on chart to draw ${activeTool!!.label}${if (magnetEnabled) " (OHLC Magnet ON)" else ""}."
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
                FilterChip(
                    selected = magnetEnabled,
                    onClick = { magnetEnabled = !magnetEnabled },
                    label = { Text("Magnet") },
                    modifier = Modifier.height(48.dp)
                )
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
                    TextButton(
                        onClick = { drawingsDialogOpen = true },
                        modifier = Modifier.height(48.dp).testTag("chart_manage_drawings")
                    ) {
                        Text("Drawings (${symbolDrawings.size})", color = CyanInfo)
                    }
                }
            }
            Text(
                text = "Pinch to zoom · Drag to pan · Tap candle for crosshair · Times in ${TimeUtils.tzShortLabel(tzId)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
    }

    if (drawingsDialogOpen) {
        AlertDialog(
            onDismissRequest = { drawingsDialogOpen = false },
            title = { Text("Saved Drawings (${state.selectedSymbol})") },
            text = {
                if (symbolDrawings.isEmpty()) {
                    Text("No saved drawings for ${state.selectedSymbol} ${state.selectedTimeframe.code}.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(symbolDrawings, key = { it.id }) { d ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(d.label.ifBlank { d.drawingType }, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
                                    Text(
                                        "P1: ${FormatUtils.formatPrice(d.price1, state.selectedSymbol)}" +
                                            (d.price2?.let { " → P2: ${FormatUtils.formatPrice(it, state.selectedSymbol)}" } ?: ""),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextTertiary
                                    )
                                }
                                IconButton(onClick = { onDeleteDrawing(d.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete drawing", tint = BearishRed)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { drawingsDialogOpen = false }) { Text("Done") }
            }
        )
    }

    if (alertDialogOpen) {
        QuickPriceAlertDialog(
            symbol = state.selectedSymbol,
            livePrice = state.selectedQuote?.price,
            plan = activePlan,
            timeframeCode = state.selectedTimeframe.code,
            onDismiss = { alertDialogOpen = false },
            onCreate = {
                onAddAlert(it)
                alertDialogOpen = false
            }
        )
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
