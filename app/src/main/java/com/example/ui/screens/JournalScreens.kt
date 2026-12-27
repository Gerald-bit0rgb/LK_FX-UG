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
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
                    prefill = riskPrefill,
                    onSaveRiskDefaults = onSaveRiskDefaults
                )
            }
        }
    }

    if (showAddDialog) {
        AddTradeDialog(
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
            onDismiss = { closingTrade = null },
            onConfirmClose = { exitPx, reason, lessons ->
                val inst = SupportedInstruments.bySymbol(trade.symbol)
                val contract = inst.contractSize ?: 1.0
                val rate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes) ?: 1.0
                val pnl = JournalAnalytics.calculatePnl(trade.direction, trade.entryPrice, exitPx, trade.positionSize, contract, rate)
                val rMult = JournalAnalytics.calculateRMultiple(trade.direction, trade.entryPrice, trade.stopLoss, exitPx)
                val status = when {
                    pnl == null -> "BREAKEVEN"
                    pnl > 0 -> "WIN"
                    pnl < 0 -> "LOSS"
                    else -> "BREAKEVEN"
                }
                onUpdateTrade(
                    trade.id,
                    mapOf(
                        "exitPrice" to exitPx,
                        "actualPnl" to pnl,
                        "rMultiple" to rMult,
                        "status" to status,
                        "exitReason" to reason,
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
            items(perf.strategyStats, key = { it.strategy }) { st ->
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
                        MetricCell("PF", st.profitFactor?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "N/A", Modifier.weight(1f))
                        MetricCell("Max DD", FormatUtils.formatCurrency(-st.maxDrawdown), BearishRed, Modifier.weight(1f))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun RiskCalculatorTab(
    defaultBalance: Double,
    defaultRiskPct: Double,
    defaultMinRr: Double,
    quotes: Map<String, MarketQuote> = emptyMap(),
    prefill: RiskCalcPrefill? = null,
    onSaveRiskDefaults: (Double, Double, Double) -> Unit = { _, _, _ -> }
) {
    var symbol by remember(prefill) { mutableStateOf(prefill?.symbol ?: "BTCUSDT") }
    var direction by remember(prefill) { mutableStateOf(prefill?.direction ?: MarketBias.BULLISH) }
    var balance by remember(defaultBalance) { mutableStateOf(defaultBalance.toInt().toString()) }
    var riskPct by remember(defaultRiskPct) { mutableStateOf(defaultRiskPct.toString()) }
    var savedDefaults by remember(defaultBalance, defaultRiskPct) { mutableStateOf(false) }
    var entry by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.entry, it.symbol) } ?: "") }
    var sl by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.stopLoss, it.symbol) } ?: "") }
    var tp by remember(prefill) { mutableStateOf(prefill?.let { FormatUtils.formatPrice(it.takeProfit, it.symbol) } ?: "") }

    val inst = SupportedInstruments.bySymbol(symbol)
    val quoteIsUsd = inst.quoteCurrency in setOf("USD", "USDT")
    val convRate = JournalAnalytics.convertQuoteToUsdRate(inst.quoteCurrency, quotes)
    val result = JournalAnalytics.calculatePositionSize(
        config = RiskConfig(
            accountBalance = balance.toDoubleOrNull() ?: 0.0,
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
        TerminalCard {
            Text("Position Size & R:R Calculator", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = direction == MarketBias.BULLISH, onClick = { direction = MarketBias.BULLISH }, label = { Text("LONG") }, modifier = Modifier.height(48.dp))
                FilterChip(selected = direction == MarketBias.BEARISH, onClick = { direction = MarketBias.BEARISH }, label = { Text("SHORT") }, modifier = Modifier.height(48.dp))
            }
            OutlinedTextField(value = symbol, onValueChange = { symbol = it.uppercase() }, label = { Text("Symbol (e.g. BTCUSDT, EURUSD, GBPJPY)") }, modifier = Modifier.fillMaxWidth())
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
private fun AddTradeDialog(onDismiss: () -> Unit, onSave: (JournalTrade) -> Unit) {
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

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        screenshotUri = uri?.toString()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Trade") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = symbol, onValueChange = { symbol = it.uppercase() }, label = { Text("Symbol") }, modifier = Modifier.fillMaxWidth())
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
    onDismiss: () -> Unit,
    onConfirmClose: (Double, String, String) -> Unit
) {
    var exitPrice by remember { mutableStateOf(trade.takeProfit.toString()) }
    var exitReason by remember { mutableStateOf("") }
    var lessons by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Close ${trade.symbol} ${trade.direction}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = exitPrice, onValueChange = { exitPrice = it }, label = { Text("Exit Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = exitReason, onValueChange = { exitReason = it }, label = { Text("Exit Reason") })
                OutlinedTextField(value = lessons, onValueChange = { lessons = it }, label = { Text("Lessons Learned") })
            }
        },
        confirmButton = {
            Button(onClick = {
                val px = exitPrice.toDoubleOrNull() ?: return@Button
                onConfirmClose(px, exitReason, lessons)
            }) { Text("Close Trade") }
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
            }
        },
        confirmButton = {
            Button(onClick = {
                val sl = slText.toDoubleOrNull() ?: trade.stopLoss
                val tp = tpText.toDoubleOrNull() ?: trade.takeProfit
                val sz = sizeText.toDoubleOrNull() ?: trade.positionSize
                onSaveEdit(sl, tp, sz)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
