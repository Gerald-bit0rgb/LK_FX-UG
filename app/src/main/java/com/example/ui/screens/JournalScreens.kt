package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.FormatUtils
import com.example.data.model.JournalTrade
import com.example.data.model.MarketBias
import com.example.data.model.MarketQuote
import com.example.data.model.RiskConfig
import com.example.data.model.SupportedInstruments
import com.example.domain.engine.JournalAnalytics
import com.example.domain.engine.MtfEngine
import com.example.domain.engine.PerformanceSummary
import com.example.domain.engine.TradeLifecycleEngine
import com.example.ui.components.EmptyStateView
import com.example.ui.components.ErrorStateView
import com.example.ui.components.LoadingStateView
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BearishRed
import com.example.ui.theme.BearishRedMuted
import com.example.ui.theme.BullishGreen
import com.example.ui.theme.BullishGreenMuted
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanInfo
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceVariant
import com.example.ui.theme.TextOnEmerald
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.ui.viewmodel.DataUiState

data class RiskCalcPrefill(
    val symbol: String,
    val direction: MarketBias,
    val entry: Double,
    val stopLoss: Double,
    val takeProfit: Double
)

@Composable
fun JournalPerformanceScreen(
    tradesState: DataUiState<List<JournalTrade>>,
    performance: PerformanceSummary,
    quotes: Map<String, MarketQuote> = emptyMap(),
    defaultBalance: Double,
    defaultRiskPct: Double,
    defaultMinRr: Double,
    riskPrefill: RiskCalcPrefill? = null,
    initialTab: Int = if (riskPrefill != null) 2 else 0,
    onSaveRiskDefaults: (Double, Double, Double) -> Unit = { _, _, _ -> },
    onAddTrade: (JournalTrade) -> Unit,
    onUpdateTrade: (String, Map<String, Any?>) -> Unit,
    onDeleteTrade: (String) -> Unit
) {
    var tab by remember(initialTab, riskPrefill) { mutableIntStateOf(if (riskPrefill != null) 2 else initialTab) }
    var showAddDialog by remember { mutableStateOf(false) }
    var closingTrade by remember { mutableStateOf<JournalTrade?>(null) }
    var editingTrade by remember { mutableStateOf<JournalTrade?>(null) }
    val context = LocalContext.current

    val trades = (tradesState as? DataUiState.Success)?.data.orEmpty()

    Scaffold(
        containerColor = ObsidianBg,
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = EmeraldPrimary,
                    contentColor = TextOnEmerald,
                    modifier = Modifier.testTag("add_trade_fab")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "Add trade")
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            TabRow(selectedTabIndex = tab, containerColor = ObsidianSurface) {
                listOf("Journal", "Performance", "Risk Calc").forEachIndexed { idx, title ->
                    Tab(selected = tab == idx, onClick = { tab = idx }, text = { Text(title) }, modifier = Modifier.height(48.dp))
                }
            }
            when (tab) {
                0 -> JournalListTab(
                    tradesState = tradesState,
                    quotes = quotes,
                    onExportCsv = {
                        val csv = JournalAnalytics.exportCsv(trades)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_TEXT, csv)
                            putExtra(Intent.EXTRA_SUBJECT, "LK_FX_Journal_Export.csv")
                        }
                        context.startActivity(Intent.createChooser(share, "Export Journal CSV"))
                    },
                    onExportJson = {
                        val json = JournalAnalytics.exportJson(trades)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_TEXT, json)
                            putExtra(Intent.EXTRA_SUBJECT, "LK_FX_Journal_Export.json")
                        }
                        context.startActivity(Intent.createChooser(share, "Export Journal JSON"))
                    },
                    onCloseTrade = { closingTrade = it },
                    onEditTrade = { editingTrade = it },
                    onMoveToBe = { trade ->
                        onUpdateTrade(trade.id, mapOf("stopLoss" to trade.entryPrice))
                    },
                    onDeleteTrade = onDeleteTrade,
                    onAddClick = { showAddDialog = true }
                )
                1 -> PerformanceAnalyticsTab(performance)
                2 -> RiskCalculatorTab(
                    defaultBalance = defaultBalance,
                    defaultRiskPct = defaultRiskPct,
                    defaultMinRr = defaultMinRr,
                    quotes = quotes,
                    trades = trades,
                    prefill = riskPrefill,
                    onSaveRiskDefaults = onSaveRiskDefaults
                )
            }
        }
    }

    if (showAddDialog) {
        AddTradeDialog(
            openTrades = trades,
            defaultBalance = defaultBalance,
            onDismiss = { showAddDialog = false },
            onSave = {
                onAddTrade(it)
                showAddDialog = false
            }
        )
    }

    closingTrade?.let { trade ->
        CloseTradeDialog(
            trade = trade,
            livePrice = quotes[trade.symbol]?.price,
            quotes = quotes,
            onDismiss = { closingTrade = null },
            onConfirmClose = { exitPx, commissionFee, reason, lessons ->
                val inst = SupportedInstruments.bySymbol(trade.symbol)
                val contract = inst.contractSize ?: 1.0
                val rate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes) ?: 1.0
                val pnl = JournalAnalytics.calculatePnl(
                    direction = trade.direction,
                    entry = trade.entryPrice,
                    exit = exitPx,
                    size = trade.positionSize,
                    contractSize = contract,
                    quoteToUsdRate = rate,
                    commission = commissionFee
                )
                val rMult = JournalAnalytics.calculateRMultiple(trade.direction, trade.entryPrice, trade.stopLoss, exitPx)
                val status = when {
                    pnl == null -> "BREAKEVEN"
                    pnl > 0 -> "WIN"
                    pnl < 0 -> "LOSS"
                    else -> "BREAKEVEN"
                }
                val finalReason = if (commissionFee > 0.0) {
                    val feeNote = "Fee -${FormatUtils.formatCurrency(kotlin.math.abs(commissionFee))}"
                    if (reason.isBlank()) feeNote else "${reason.trim()} ($feeNote)"
                } else {
                    reason
                }
                onUpdateTrade(
                    trade.id,
                    mapOf(
                        "exitPrice" to exitPx,
                        "actualPnl" to pnl,
                        "rMultiple" to rMult,
                        "status" to status,
                        "exitReason" to finalReason,
                        "lessonsLearned" to lessons,
                        "exitTimeMs" to System.currentTimeMillis()
                    )
                )
                closingTrade = null
            }
        )
    }

    editingTrade?.let { trade ->
        EditOpenTradeDialog(
            trade = trade,
            onDismiss = { editingTrade = null },
            onSaveEdit = { newSl, newTp, newSize ->
                val rr = MtfEngine.calculateRiskReward(
                    if (trade.direction.equals("LONG", true)) MarketBias.BULLISH else MarketBias.BEARISH,
                    trade.entryPrice,
                    newSl,
                    newTp
                ) ?: trade.plannedRr
                onUpdateTrade(
                    trade.id,
                    mapOf(
                        "stopLoss" to newSl,
                        "takeProfit" to newTp,
                        "positionSize" to newSize,
                        "plannedRr" to rr
                    )
                )
                editingTrade = null
            }
        )
    }
}

@Composable
private fun JournalListTab(
    tradesState: DataUiState<List<JournalTrade>>,
    quotes: Map<String, MarketQuote>,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    onCloseTrade: (JournalTrade) -> Unit,
    onEditTrade: (JournalTrade) -> Unit,
    onMoveToBe: (JournalTrade) -> Unit,
    onDeleteTrade: (String) -> Unit,
    onAddClick: () -> Unit
) {
    var statusFilter by remember { mutableStateOf("ALL") }
    var viewingScreenshot by remember { mutableStateOf<Pair<String, String>?>(null) }

    viewingScreenshot?.let { (title, uri) ->
        AlertDialog(
            onDismissRequest = { viewingScreenshot = null },
            title = { Text("$title · Chart Screenshot") },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(10.dp))
                ) {
                    AsyncImage(
                        model = uri,
                        contentDescription = "Saved chart screenshot for $title",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingScreenshot = null }) { Text("Close") }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("ALL", "OPEN", "WIN", "LOSS", "BREAKEVEN").forEach { f ->
                    FilterChip(selected = statusFilter == f, onClick = { statusFilter = f }, label = { Text(f) }, modifier = Modifier.height(48.dp))
                }
                IconButton(onClick = onExportCsv) { Icon(Icons.Outlined.Share, contentDescription = "Export CSV", tint = CyanInfo) }
                TextButton(onClick = onExportJson) { Text("JSON", color = CyanInfo) }
            }
        }
        when (tradesState) {
            is DataUiState.Loading -> item { LoadingStateView("Syncing journal from Firestore...") }
            is DataUiState.Error -> item { ErrorStateView(tradesState.message) }
            is DataUiState.Success -> {
                val filtered = tradesState.data.filter { statusFilter == "ALL" || it.status == statusFilter }
                if (filtered.isEmpty()) {
                    item {
                        EmptyStateView(
                            title = "No trades logged",
                            message = "Log your manual entries or send confirmed LK_FX signals here to track discipline and real performance.",
                            actionLabel = "Log First Trade",
                            onAction = onAddClick
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { t ->
                        val statusColor = when (t.status) {
                            "WIN" -> BullishGreen
                            "LOSS" -> BearishRed
                            "OPEN" -> CyanInfo
                            else -> TextSecondary
                        }
                        val statusBg = when (t.status) {
                            "WIN" -> BullishGreenMuted
                            "LOSS" -> BearishRedMuted
                            "OPEN" -> CyanContainer
                            else -> ObsidianSurfaceVariant
                        }
                        val liveStatus = remember(t, quotes) {
                            if (t.status == "OPEN") TradeLifecycleEngine.evaluateOpenTrade(t, quotes) else null
                        }
                        TerminalCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("${t.symbol} · ${t.direction}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                                    StatusPill(t.status, statusColor, statusBg)
                                    liveStatus?.milestoneLabel?.let { hint ->
                                        StatusPill(
                                            text = hint,
                                            color = if (hint.contains("SL")) BearishRed else BullishGreen,
                                            backgroundColor = if (hint.contains("SL")) BearishRedMuted else BullishGreenMuted
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteTrade(t.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete trade", tint = TextTertiary)
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricCell("Entry", FormatUtils.formatPrice(t.entryPrice, t.symbol), Modifier.weight(1f))
                                MetricCell("SL", FormatUtils.formatPrice(t.stopLoss, t.symbol), BearishRed, Modifier.weight(1f))
                                MetricCell("TP", FormatUtils.formatPrice(t.takeProfit, t.symbol), BullishGreen, Modifier.weight(1f))
                                val pnlValue = t.actualPnl ?: liveStatus?.floatingPnlUsd
                                val pnlLabel = when {
                                    t.actualPnl != null -> FormatUtils.formatCurrency(t.actualPnl)
                                    liveStatus?.floatingPnlUsd != null -> "${FormatUtils.formatCurrency(liveStatus.floatingPnlUsd)}"
                                    liveStatus?.liveRMultiple != null -> String.format(java.util.Locale.US, "%+.2fR", liveStatus.liveRMultiple)
                                    else -> "Open"
                                }
                                val pnlCol = when {
                                    pnlValue != null -> if (pnlValue >= 0) BullishGreen else BearishRed
                                    liveStatus?.liveRMultiple != null -> if (liveStatus.liveRMultiple >= 0) BullishGreen else BearishRed
                                    else -> TextSecondary
                                }
                                MetricCell(if (t.status == "OPEN") "Live P&L" else "P&L", pnlLabel, pnlCol, Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(6.dp))
                            val liveTag = liveStatus?.livePrice?.let { " · Live ${FormatUtils.formatPrice(it, t.symbol)}" }.orEmpty()
                            Text("${t.strategy} · ${t.sessionName} · ${t.timeframe}$liveTag", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                            if (t.setupNotes.isNotBlank()) {
                                Text(t.setupNotes, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            if (!t.screenshotUri.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = { viewingScreenshot = "${t.symbol} ${t.direction}" to t.screenshotUri },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Outlined.Image, contentDescription = null, tint = CyanInfo, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("View Chart Screenshot")
                                }
                            }
                            if (t.status == "OPEN") {
                                Spacer(Modifier.height(8.dp))
                                val isAtBe = kotlin.math.abs(t.stopLoss - t.entryPrice) <= (t.entryPrice * 0.00005)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (!isAtBe) {
                                        OutlinedButton(
                                            onClick = { onMoveToBe(t) },
                                            modifier = Modifier.weight(1f).height(48.dp)
                                        ) {
                                            Text("SL → BE", maxLines = 1)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onEditTrade(t) },
                                        modifier = Modifier.weight(0.85f).height(48.dp)
                                    ) {
                                        Text("Edit", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onCloseTrade(t) },
                                        modifier = Modifier.weight(1.1f).height(48.dp)
                                    ) {
                                        Text("Close", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
private fun PerformanceAnalyticsTab(perf: PerformanceSummary) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TerminalCard {
                Text("Performance Overview", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Total", "${perf.totalTrades}", Modifier.weight(1f))
                    MetricCell("Closed", "${perf.closedTrades}", Modifier.weight(1f))
                    MetricCell("Win Rate", perf.winRate?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "N/A", BullishGreen, Modifier.weight(1f))
                    MetricCell("Profit Factor", perf.profitFactor?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "N/A", CyanInfo, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Net P&L", FormatUtils.formatCurrency(perf.netPnl), if (perf.netPnl >= 0) BullishGreen else BearishRed, Modifier.weight(1f))
                    MetricCell("Max DD", FormatUtils.formatCurrency(-perf.maxDrawdown), BearishRed, Modifier.weight(1f))
                    MetricCell("Avg R", perf.avgRMultiple?.let { String.format(java.util.Locale.US, "%.2fR", it) } ?: "N/A", Modifier.weight(1f))
                    MetricCell("Avg Plan R:R", FormatUtils.formatRatio(perf.avgPlannedRr), Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Win Streak", "${perf.maxConsecutiveWins}", BullishGreen, Modifier.weight(1f))
                    MetricCell("Loss Streak", "${perf.maxConsecutiveLosses}", BearishRed, Modifier.weight(1f))
                    MetricCell("Rules %", perf.rulesFollowedPct?.let { String.format(java.util.Locale.US, "%.0f%%", it) } ?: "N/A", Modifier.weight(1f))
                    MetricCell("Risk %", perf.riskFollowedPct?.let { String.format(java.util.Locale.US, "%.0f%%", it) } ?: "N/A", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell(
                        "Expectancy $",
                        perf.expectancyUsd?.let { FormatUtils.formatCurrency(it) } ?: "N/A",
                        if ((perf.expectancyUsd ?: 0.0) >= 0.0) BullishGreen else BearishRed,
                        Modifier.weight(1f)
                    )
                    MetricCell(
                        "Expectancy R",
                        perf.expectancyR?.let { String.format(java.util.Locale.US, "%+.2fR", it) } ?: "N/A",
                        if ((perf.expectancyR ?: 0.0) >= 0.0) BullishGreen else BearishRed,
                        Modifier.weight(1f)
                    )
                    MetricCell("Gross Win", FormatUtils.formatCurrency(perf.grossProfit), BullishGreen, Modifier.weight(1f))
                    MetricCell("Gross Loss", FormatUtils.formatCurrency(-perf.grossLoss), BearishRed, Modifier.weight(1f))
                }
            }
        }

        // Equity Curve
        item {
            TerminalCard {
                Text("Realized Equity Curve", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (perf.equityCurve.size < 2) {
                    Text(
                        "Close at least 2 trades in the Journal to render your actual equity curve (no sample curves shown).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                } else {
                    Canvas(modifier = Modifier.fillMaxWidth().height(160.dp)) {
                        val pts = listOf(0.0) + perf.equityCurve.map { it.second }
                        val minV = pts.minOrNull() ?: 0.0
                        val maxV = pts.maxOrNull() ?: 1.0
                        val span = (maxV - minV).coerceAtLeast(1.0)
                        val zeroY = size.height - (((0.0 - minV) / span) * size.height).toFloat()
                        drawLine(ObsidianBorder, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.5f)
                        val path = Path()
                        pts.forEachIndexed { idx, v ->
                            val x = (idx.toFloat() / (pts.size - 1)) * size.width
                            val y = size.height - (((v - minV) / span) * size.height).toFloat()
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        val col = if (perf.netPnl >= 0) BullishGreen else BearishRed
                        drawPath(path, col, style = Stroke(width = 4f, cap = StrokeCap.Round))
                    }
                }
            }
        }

        item { SectionHeader("Strategy Comparison", "Sample size < 10 flagged with warning") }
        if (perf.strategyStats.isEmpty()) {
            item {
                Text("No closed strategy records yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        } else {
            items(perf.strategyStats, key = { "strat_${it.strategy}" }) { st ->
                GroupStatsCard(st)
            }
        }

        if (perf.pairStats.isNotEmpty()) {
            item { SectionHeader("Performance by Instrument", "Realized edge breakdown across traded pairs") }
            items(perf.pairStats, key = { "pair_${it.strategy}" }) { st ->
                GroupStatsCard(st)
            }
        }

        if (perf.sessionStats.isNotEmpty()) {
            item { SectionHeader("Performance by Session", "Realized edge breakdown across trading sessions") }
            items(perf.sessionStats, key = { "sess_${it.strategy}" }) { st ->
                GroupStatsCard(st)
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun GroupStatsCard(st: com.example.domain.engine.StrategyStats) {
    TerminalCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(st.strategy, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
            if (st.smallSampleWarning) {
                StatusPill("n=${st.totalTrades} low sample", AmberWarn, AmberContainer)
            } else {
                StatusPill("n=${st.totalTrades}", CyanInfo, CyanContainer)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCell("WR", String.format(java.util.Locale.US, "%.0f%%", st.winRate), Modifier.weight(1f))
            MetricCell("Net", FormatUtils.formatCurrency(st.netPnl), if (st.netPnl >= 0) BullishGreen else BearishRed, Modifier.weight(1f))
            MetricCell("Avg R", st.avgRMultiple?.let { String.format(java.util.Locale.US, "%+.2fR", it) } ?: "N/A", Modifier.weight(1f))
            MetricCell("PF", st.profitFactor?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "N/A", Modifier.weight(1f))
            MetricCell("Max DD", FormatUtils.formatCurrency(-st.maxDrawdown), BearishRed, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RiskCalculatorTab(
    defaultBalance: Double,
    defaultRiskPct: Double,
    defaultMinRr: Double,
    quotes: Map<String, MarketQuote> = emptyMap(),
    trades: List<JournalTrade> = emptyList(),
    prefill: RiskCalcPrefill? = null,
    onSaveRiskDefaults: (Double, Double, Double) -> Unit = { _, _, _ -> }
) {
    var symbol by remember(prefill) { mutableStateOf(prefill?.symbol ?: "BTCUSDT") }
    var direction by remember(prefill) { mutableStateOf(prefill?.direction ?: MarketBias.BULLISH) }
    var balance by remember(defaultBalance) {
        val clean = if (defaultBalance % 1.0 == 0.0) defaultBalance.toLong().toString() else defaultBalance.toString()
        mutableStateOf(clean)
    }
    var riskPct by remember(defaultRiskPct) { mutableStateOf(defaultRiskPct.toString()) }
    var savedDefaults by remember(defaultBalance, defaultRiskPct) { mutableStateOf(false) }
    var entry by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.entry, it.symbol) } ?: "") }
    var sl by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.stopLoss, it.symbol) } ?: "") }
    var tp by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.takeProfit, it.symbol) } ?: "") }

    val inst = SupportedInstruments.bySymbol(symbol)
    val quoteIsUsd = inst.quoteCurrency in setOf("USD", "USDT")
    val convRate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes)
    val balVal = balance.toDoubleOrNull() ?: 0.0
    val dailyLimitHit = remember(trades, balVal) {
        TradeLifecycleEngine.isDailyLossLimitReached(trades, balVal.takeIf { it > 0.0 } ?: defaultBalance)
    }
    val corrWarning = remember(symbol, direction, trades) {
        TradeLifecycleEngine.evaluateCorrelationWarning(symbol, direction, trades)
    }
    val result = JournalAnalytics.calculatePositionSize(
        config = RiskConfig(
            accountBalance = balVal,
            riskPercent = riskPct.toDoubleOrNull() ?: 0.0,
            minRiskReward = defaultMinRr
        ),
        direction = direction,
        entry = entry.toDoubleOrNull() ?: 0.0,
        stopLoss = sl.toDoubleOrNull() ?: 0.0,
        takeProfit = tp.toDoubleOrNull(),
        contractSize = inst.contractSize,
        quoteIsUsd = quoteIsUsd,
        quoteToUsdRate = convRate
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (dailyLimitHit) {
            TerminalCard(borderColor = BearishRed) {
                Text("Daily Max Loss Circuit Breaker (≥3%)", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = BearishRed)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Realized losses since NY 17:00 rollover have reached ≥3% of account equity. Institutional discipline dictates halting new risk until next session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
        if (corrWarning != null) {
            TerminalCard(borderColor = AmberWarn) {
                Text("Portfolio Correlation Guardrail", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = AmberWarn)
                Spacer(Modifier.height(4.dp))
                Text(corrWarning, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        }
        TerminalCard {
            Text("Position Size & R:R Calculator", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = direction == MarketBias.BULLISH, onClick = { direction = MarketBias.BULLISH }, label = { Text("LONG") }, modifier = Modifier.height(48.dp))
                FilterChip(selected = direction == MarketBias.BEARISH, onClick = { direction = MarketBias.BEARISH }, label = { Text("SHORT") }, modifier = Modifier.height(48.dp))
            }
            Spacer(Modifier.height(6.dp))
            InstrumentDropdownPicker(selectedSymbol = symbol, onSelectSymbol = { symbol = it })
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = balance, onValueChange = { balance = it; savedDefaults = false }, label = { Text("Balance ($)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                OutlinedTextField(value = riskPct, onValueChange = { riskPct = it; savedDefaults = false }, label = { Text("Risk (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            }
            OutlinedTextField(value = entry, onValueChange = { entry = it }, label = { Text("Entry Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = sl, onValueChange = { sl = it }, label = { Text("Stop Loss") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                OutlinedTextField(value = tp, onValueChange = { tp = it }, label = { Text("Take Profit (opt)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    val b = balance.toDoubleOrNull() ?: defaultBalance
                    val r = riskPct.toDoubleOrNull() ?: defaultRiskPct
                    onSaveRiskDefaults(b, r, defaultMinRr)
                    savedDefaults = true
                },
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(if (savedDefaults) "Saved Balance & Risk as Default" else "Save Balance & Risk as App Default")
            }
        }

        TerminalCard {
            Text("MT5 Position Sizing", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCell("Risk ($)", FormatUtils.formatCurrency(result.riskAmount), BearishRed, Modifier.weight(1f))
                MetricCell("R:R", FormatUtils.formatRatio(result.riskReward), EmeraldPrimary, Modifier.weight(1f))
                MetricCell("Units", result.units?.let { String.format(java.util.Locale.US, "%.4f", it) } ?: "N/A", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCell("MT5 Lots", result.lots?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "N/A", CyanInfo, Modifier.weight(1f))
                MetricCell("Est Reward", result.potentialReward?.let { FormatUtils.formatCurrency(it) } ?: "N/A", BullishGreen, Modifier.weight(1f))
            }
            if (!quoteIsUsd && convRate != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Live conversion: 1 ${inst.quoteCurrency} = ${String.format(java.util.Locale.US, "%.5f", convRate)} USD",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanInfo
                )
            }
            if (result.warnings.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                result.warnings.forEach { w ->
                    Text("• $w", style = MaterialTheme.typography.bodySmall, color = AmberWarn)
                }
            }
        }
    }
}

@Composable
private fun InstrumentDropdownPicker(
    selectedSymbol: String,
    onSelectSymbol: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val inst = SupportedInstruments.bySymbol(selectedSymbol)
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(10.dp),
            color = ObsidianSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .border(1.dp, ObsidianBorder, RoundedCornerShape(10.dp))
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${inst.symbol} · ${inst.displayName}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Select instrument", tint = TextSecondary)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SupportedInstruments.list.forEach { item ->
                DropdownMenuItem(
                    text = {
                        Text(
                            "${item.symbol} · ${item.displayName}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelectSymbol(item.symbol)
                    }
                )
            }
        }
    }
}

@Composable
private fun AddTradeDialog(
    openTrades: List<JournalTrade>,
    defaultBalance: Double,
    onDismiss: () -> Unit,
    onSave: (JournalTrade) -> Unit
) {
    val context = LocalContext.current
    var symbol by remember { mutableStateOf("BTCUSDT") }
    var direction by remember { mutableStateOf("LONG") }
    var entry by remember { mutableStateOf("") }
    var sl by remember { mutableStateOf("") }
    var tp by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("0.01") }
    var strategy by remember { mutableStateOf("SMC Liquidity Sweep") }
    var notes by remember { mutableStateOf("") }
    var followedRules by remember { mutableStateOf(true) }
    var followedRisk by remember { mutableStateOf(true) }
    var screenshotUri by remember { mutableStateOf<String?>(null) }

    val bias = if (direction == "LONG") MarketBias.BULLISH else MarketBias.BEARISH
    val dailyLimitHit = remember(openTrades, defaultBalance) {
        TradeLifecycleEngine.isDailyLossLimitReached(openTrades, defaultBalance)
    }
    val corrWarning = remember(symbol, bias, openTrades) {
        TradeLifecycleEngine.evaluateCorrelationWarning(symbol, bias, openTrades)
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            screenshotUri = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Trade") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (dailyLimitHit) {
                    Text(
                        "⚠ Daily max loss circuit breaker active (≥3% equity lost today).",
                        style = MaterialTheme.typography.labelSmall,
                        color = BearishRed
                    )
                }
                if (corrWarning != null) {
                    Text(
                        "⚠ $corrWarning",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberWarn
                    )
                }
                InstrumentDropdownPicker(selectedSymbol = symbol, onSelectSymbol = { symbol = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = direction == "LONG", onClick = { direction = "LONG" }, label = { Text("LONG") }, modifier = Modifier.height(48.dp))
                    FilterChip(selected = direction == "SHORT", onClick = { direction = "SHORT" }, label = { Text("SHORT") }, modifier = Modifier.height(48.dp))
                }
                OutlinedTextField(value = entry, onValueChange = { entry = it }, label = { Text("Entry Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = sl, onValueChange = { sl = it }, label = { Text("Stop Loss") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = tp, onValueChange = { tp = it }, label = { Text("Take Profit") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = size, onValueChange = { size = it }, label = { Text("Position Size") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = strategy, onValueChange = { strategy = it }, label = { Text("Strategy") })
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Setup Notes") }, maxLines = 3)
                OutlinedButton(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (screenshotUri != null) "Screenshot Attached" else "Attach Chart Screenshot")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = followedRules, onCheckedChange = { followedRules = it })
                    Text("Followed entry rules", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = followedRisk, onCheckedChange = { followedRisk = it })
                    Text("Followed risk rules", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = entry.toDoubleOrNull() ?: return@Button
                val s = sl.toDoubleOrNull() ?: return@Button
                val t = tp.toDoubleOrNull() ?: return@Button
                val rr = MtfEngine.calculateRiskReward(
                    if (direction == "LONG") MarketBias.BULLISH else MarketBias.BEARISH,
                    e, s, t
                ) ?: 0.0
                onSave(
                    JournalTrade(
                        symbol = symbol.ifBlank { "BTCUSDT" },
                        direction = direction,
                        status = "OPEN",
                        entryPrice = e,
                        stopLoss = s,
                        takeProfit = t,
                        positionSize = size.toDoubleOrNull() ?: 0.0,
                        plannedRr = rr,
                        strategy = strategy,
                        setupNotes = notes,
                        followedRules = followedRules,
                        followedRisk = followedRisk,
                        screenshotUri = screenshotUri,
                        entryTimeMs = System.currentTimeMillis()
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CloseTradeDialog(
    trade: JournalTrade,
    livePrice: Double?,
    quotes: Map<String, MarketQuote>,
    onDismiss: () -> Unit,
    onConfirmClose: (Double, Double, String, String) -> Unit
) {
    val defaultExit = livePrice ?: trade.takeProfit
    var exitPrice by remember(trade.id, defaultExit) {
        mutableStateOf(FormatUtils.formatPrice(defaultExit, trade.symbol))
    }
    var commissionFee by remember { mutableStateOf("0") }
    var exitReason by remember { mutableStateOf("") }
    var lessons by remember { mutableStateOf("") }

    val parsedExit = exitPrice.replace(",", "").toDoubleOrNull()
    val parsedFee = commissionFee.replace(",", "").toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val inst = SupportedInstruments.bySymbol(trade.symbol)
    val rate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes) ?: 1.0
    val estPnl = parsedExit?.let { px ->
        JournalAnalytics.calculatePnl(
            direction = trade.direction,
            entry = trade.entryPrice,
            exit = px,
            size = trade.positionSize,
            contractSize = inst.contractSize ?: 1.0,
            quoteToUsdRate = rate,
            commission = parsedFee
        )
    }
    val estR = parsedExit?.let { px ->
        JournalAnalytics.calculateRMultiple(trade.direction, trade.entryPrice, trade.stopLoss, px)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Close ${trade.symbol} ${trade.direction}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (livePrice != null) {
                        OutlinedButton(onClick = { exitPrice = FormatUtils.formatPrice(livePrice, trade.symbol) }, modifier = Modifier.height(48.dp)) {
                            Text("Live")
                        }
                    }
                    OutlinedButton(onClick = { exitPrice = FormatUtils.formatPrice(trade.takeProfit, trade.symbol) }, modifier = Modifier.height(48.dp)) {
                        Text("TP")
                    }
                    OutlinedButton(onClick = { exitPrice = FormatUtils.formatPrice(trade.entryPrice, trade.symbol) }, modifier = Modifier.height(48.dp)) {
                        Text("BE")
                    }
                    OutlinedButton(onClick = { exitPrice = FormatUtils.formatPrice(trade.stopLoss, trade.symbol) }, modifier = Modifier.height(48.dp)) {
                        Text("SL")
                    }
                }
                OutlinedTextField(value = exitPrice, onValueChange = { exitPrice = it }, label = { Text("Exit Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = commissionFee, onValueChange = { commissionFee = it }, label = { Text("Commission / Swap Fee ($)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (estPnl != null || estR != null) {
                    val pnlColor = when {
                        (estPnl ?: 0.0) > 0.0 -> BullishGreen
                        (estPnl ?: 0.0) < 0.0 -> BearishRed
                        else -> TextSecondary
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, ObsidianBorder, RoundedCornerShape(8.dp))
                            .background(ObsidianSurfaceVariant, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Est. Net P&L: ${estPnl?.let { FormatUtils.formatCurrency(it) } ?: "N/A"}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = pnlColor
                        )
                        Text(
                            text = estR?.let { String.format(java.util.Locale.US, "%+.2fR", it) } ?: "N/A",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = pnlColor
                        )
                    }
                }
                OutlinedTextField(value = exitReason, onValueChange = { exitReason = it }, label = { Text("Exit Reason") })
                OutlinedTextField(value = lessons, onValueChange = { lessons = it }, label = { Text("Lessons Learned") })
            }
        },
        confirmButton = {
            Button(
                enabled = parsedExit != null && parsedExit > 0.0,
                onClick = {
                    val px = parsedExit ?: return@Button
                    onConfirmClose(px, parsedFee, exitReason, lessons)
                }
            ) { Text("Close Trade") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditOpenTradeDialog(
    trade: JournalTrade,
    onDismiss: () -> Unit,
    onSaveEdit: (sl: Double, tp: Double, size: Double) -> Unit
) {
    var slText by remember { mutableStateOf(FormatUtils.formatPrice(trade.stopLoss, trade.symbol)) }
    var tpText by remember { mutableStateOf(FormatUtils.formatPrice(trade.takeProfit, trade.symbol)) }
    var sizeText by remember { mutableStateOf(trade.positionSize.toString()) }

    val slVal = slText.replace(",", "").toDoubleOrNull()
    val tpVal = tpText.replace(",", "").toDoubleOrNull()
    val sizeVal = sizeText.replace(",", "").toDoubleOrNull()
    val isLong = trade.direction.equals("LONG", ignoreCase = true)

    val validationError = when {
        slVal == null || slVal <= 0.0 -> "Enter a valid positive Stop Loss."
        tpVal == null || tpVal <= 0.0 -> "Enter a valid positive Take Profit."
        sizeVal == null || sizeVal <= 0.0 -> "Position size must be greater than zero."
        isLong && tpVal <= trade.entryPrice -> "LONG Take Profit must be above Entry."
        isLong && slVal >= tpVal -> "LONG Stop Loss must remain below Take Profit."
        !isLong && tpVal >= trade.entryPrice -> "SHORT Take Profit must be below Entry."
        !isLong && slVal <= tpVal -> "SHORT Stop Loss must remain above Take Profit."
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit ${trade.symbol} ${trade.direction}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = slText,
                    onValueChange = { slText = it },
                    label = { Text("Stop Loss (SL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = tpText,
                    onValueChange = { tpText = it },
                    label = { Text("Take Profit (TP)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = sizeText,
                    onValueChange = { sizeText = it },
                    label = { Text("Lots / Units Size") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                if (validationError != null) {
                    Text(validationError, style = MaterialTheme.typography.labelSmall, color = BearishRed)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = validationError == null,
                onClick = {
                    if (validationError != null) return@Button
                    onSaveEdit(slVal!!, tpVal!!, sizeVal!!)
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
