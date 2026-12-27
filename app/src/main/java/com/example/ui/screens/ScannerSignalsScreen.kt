package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.data.model.JournalTrade
import com.example.data.model.SetupStatus
import com.example.ui.components.BiasBadge
import com.example.ui.components.EmptyStateView
import com.example.ui.components.LoadingStateView
import com.example.ui.components.MetricCell
import com.example.ui.components.SectionHeader
import com.example.ui.components.SetupStatusBadge
import com.example.ui.components.TerminalCard
import com.example.ui.theme.BearishRed
import com.example.ui.theme.BullishGreen
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.TextOnEmerald
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.ui.viewmodel.MarketUiState

@Composable
fun ScannerSignalsScreen(
    state: MarketUiState,
    onRunScan: () -> Unit,
    onInspectSymbol: (String) -> Unit,
    onLogSignalToJournal: (JournalTrade) -> Unit
) {
    var statusFilter by remember { mutableStateOf<SetupStatus?>(null) }
    val filtered = state.scannerRows.filter { statusFilter == null || it.mtf.status == statusFilter }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Market Scanner & Signals",
                subtitle = "Live Binance, Deriv & FX scanned with ${state.mtfConfig.directionTf.code}→${state.mtfConfig.middleTf.code}→${state.mtfConfig.entryTf.code}"
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onRunScan,
                enabled = !state.scannerLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("run_scanner_button"),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = TextOnEmerald)
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (state.scannerLoading) "Scanning markets..." else "Scan All Live Markets")
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = statusFilter == null,
                    onClick = { statusFilter = null },
                    label = { Text("All (${state.scannerRows.size})") },
                    modifier = Modifier.height(48.dp)
                )
                SetupStatus.entries.forEach { st ->
                    val count = state.scannerRows.count { it.mtf.status == st }
                    FilterChip(
                        selected = statusFilter == st,
                        onClick = { statusFilter = if (statusFilter == st) null else st },
                        label = { Text("${st.label} ($count)") },
                        modifier = Modifier.height(48.dp)
                    )
                }
            }
        }

        when {
            state.scannerLoading -> item { LoadingStateView("Running deterministic MTF engine across live instruments...") }
            filtered.isEmpty() -> item {
                EmptyStateView(
                    icon = Icons.Outlined.Radar,
                    title = if (state.scannerRows.isEmpty()) "No scan executed yet" else "No matching setups",
                    message = "Tap Scan All Live Markets to evaluate BOS, CHOCH, FVG, liquidity, and R:R across every live pair.",
                    actionLabel = "Run Scan",
                    onAction = onRunScan
                )
            }
            else -> items(filtered, key = { it.instrument.symbol }) { row ->
                val mtf = row.mtf
                val plan = mtf.tradePlan
                TerminalCard(onClick = { onInspectSymbol(row.instrument.symbol) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.instrument.symbol, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Price: ${FormatUtils.formatPrice(row.quote?.price, row.instrument.symbol)} · ${row.instrument.provider.displayName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        SetupStatusBadge(mtf.status)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BiasBadge(mtf.directionAnalysis.bias)
                        Text(
                            "MTF: ${mtf.middleAnalysis.bias.label} · ETF: ${mtf.entryAnalysis.bias.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    if (plan != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricCell("Entry", FormatUtils.formatPrice(plan.entryMid, row.instrument.symbol), Modifier.weight(1f))
                            MetricCell("SL", FormatUtils.formatPrice(plan.stopLoss, row.instrument.symbol), BearishRed, Modifier.weight(1f))
                            MetricCell("TP", FormatUtils.formatPrice(plan.takeProfit, row.instrument.symbol), BullishGreen, Modifier.weight(1f))
                            MetricCell("R:R", FormatUtils.formatRatio(plan.riskReward), EmeraldPrimary, Modifier.weight(0.7f))
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                onLogSignalToJournal(
                                    JournalTrade(
                                        symbol = row.instrument.symbol,
                                        direction = if (plan.direction.name == "BULLISH") "LONG" else "SHORT",
                                        status = "OPEN",
                                        entryPrice = plan.entryMid,
                                        stopLoss = plan.stopLoss,
                                        takeProfit = plan.takeProfit,
                                        positionSize = 0.0,
                                        plannedRr = plan.riskReward,
                                        timeframe = plan.timeframe,
                                        strategy = "LK_FX MTF ${mtf.config.directionTf.code}/${mtf.config.middleTf.code}/${mtf.config.entryTf.code}",
                                        setupNotes = plan.evidence.joinToString("; "),
                                        entryReason = mtf.directionAnalysis.summaryExplanation,
                                        signalId = "${row.instrument.symbol}_${mtf.generatedAtMs}"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Send Setup to Trading Journal", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (mtf.missingConditions.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Missing: ${mtf.missingConditions.first()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
