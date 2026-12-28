package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AddAlert
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.core.TimeUtils
import com.example.data.model.AppNotification
import com.example.data.model.PriceAlert
import com.example.domain.engine.SessionEngine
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
import com.example.ui.theme.ObsidianSurfaceVariant
import com.example.ui.theme.TextOnEmerald
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TextTertiary
import com.example.ui.viewmodel.DataUiState
import com.example.ui.viewmodel.MarketUiState

@Composable
fun SessionsScreen(
    state: MarketUiState,
    tzId: String,
    onPlotSessionLevels: () -> Unit = {}
) {
    val overlaps = SessionEngine.activeOverlaps(state.sessions)
    val levels = state.sessionLevels
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                "Global Trading Sessions",
                "Accurate IANA DST timezones displayed in ${TimeUtils.tzShortLabel(tzId)}"
            )
        }
        if (state.fxWeekendClosed) {
            item {
                TerminalCard(borderColor = AmberWarn.copy(alpha = 0.5f)) {
                    StatusPill("FX WEEKEND CLOSED", AmberWarn, AmberContainer)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Forex & Gold markets are closed for the weekend (reopening Sunday 17:00 New York time). Crypto & Deriv Synthetics continue trading 24/7.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }
        if (overlaps.isNotEmpty()) {
            item {
                TerminalCard(borderColor = EmeraldPrimary.copy(alpha = 0.5f)) {
                    Text("Active Overlap", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                    overlaps.forEach {
                        Text(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        items(state.sessions, key = { it.name }) { sess ->
            TerminalCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(sess.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                        Text(sess.sourceTzId, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                    }
                    StatusPill(
                        if (sess.active) "OPEN" else "CLOSED",
                        if (sess.active) BullishGreen else TextSecondary,
                        if (sess.active) BullishGreenMuted else ObsidianSurfaceVariant,
                        showDot = sess.active
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Open (${TimeUtils.tzShortLabel(tzId)})", TimeUtils.formatTimeOnly(sess.openTimeMs, tzId), Modifier.weight(1f))
                    MetricCell("Close (${TimeUtils.tzShortLabel(tzId)})", TimeUtils.formatTimeOnly(sess.closeTimeMs, tzId), Modifier.weight(1f))
                    MetricCell(sess.transitionLabel, TimeUtils.formatDurationMinutes(sess.minutesUntilTransition), CyanInfo, Modifier.weight(1f))
                }
            }
        }
        item {
            SectionHeader("ICT Killzones", "High-probability liquidity & expansion windows in ${TimeUtils.tzShortLabel(tzId)}")
        }
        items(state.killzones, key = { "kz_${it.name}" }) { kz ->
            TerminalCard(borderColor = if (kz.active) CyanInfo.copy(alpha = 0.55f) else ObsidianSurfaceVariant) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(kz.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                        Text(kz.description, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                    }
                    StatusPill(
                        if (kz.active) "IN KILLZONE" else "WAITING",
                        if (kz.active) CyanInfo else TextSecondary,
                        if (kz.active) CyanContainer else ObsidianSurfaceVariant,
                        showDot = kz.active
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Start (${TimeUtils.tzShortLabel(tzId)})", TimeUtils.formatTimeOnly(kz.startTimeMs, tzId), Modifier.weight(1f))
                    MetricCell("End (${TimeUtils.tzShortLabel(tzId)})", TimeUtils.formatTimeOnly(kz.endTimeMs, tzId), Modifier.weight(1f))
                    MetricCell(kz.transitionLabel, TimeUtils.formatDurationMinutes(kz.minutesUntilTransition), if (kz.active) BullishGreen else CyanInfo, Modifier.weight(1f))
                }
            }
        }
        item {
            SectionHeader("Session Levels (${state.selectedSymbol})", "Calculated from actual OHLC candle history")
        }
        item {
            TerminalCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("PDH", FormatUtils.formatPrice(levels.previousDayHigh, state.selectedSymbol), Modifier.weight(1f))
                    MetricCell("PDL", FormatUtils.formatPrice(levels.previousDayLow, state.selectedSymbol), Modifier.weight(1f))
                    MetricCell("PWH", FormatUtils.formatPrice(levels.previousWeekHigh, state.selectedSymbol), Modifier.weight(1f))
                    MetricCell("PWL", FormatUtils.formatPrice(levels.previousWeekLow, state.selectedSymbol), Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCell("Asia H/L", "${FormatUtils.formatPrice(levels.asianHigh, state.selectedSymbol)} / ${FormatUtils.formatPrice(levels.asianLow, state.selectedSymbol)}", Modifier.weight(1f))
                    MetricCell("London H/L", "${FormatUtils.formatPrice(levels.londonHigh, state.selectedSymbol)} / ${FormatUtils.formatPrice(levels.londonLow, state.selectedSymbol)}", Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onPlotSessionLevels,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Outlined.CandlestickChart, contentDescription = null, tint = EmeraldPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text("Plot Session Levels on ${state.selectedSymbol} Chart")
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
fun CalendarAndNewsScreen(
    state: MarketUiState,
    tzId: String = TimeUtils.DEFAULT_TIMEZONE_ID,
    onRefreshNews: () -> Unit,
    onRefreshCalendar: () -> Unit = {}
) {
    val context = LocalContext.current
    var highImpactOnly by remember { mutableStateOf(true) }
    val now = System.currentTimeMillis()
    val filteredCalendar = remember(state.calendarEvents, highImpactOnly) {
        val base = if (highImpactOnly) {
            state.calendarEvents.filter { it.impact.equals("High", ignoreCase = true) }
        } else state.calendarEvents
        base.filter { it.timestampMs >= now - 6 * 3_600_000L }.take(30)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Economic Calendar",
                subtitle = "Weekly macro schedule displayed in ${TimeUtils.tzShortLabel(tzId)}",
                trailing = {
                    IconButton(onClick = onRefreshCalendar) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh calendar", tint = CyanInfo)
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = highImpactOnly,
                    onClick = { highImpactOnly = true },
                    label = { Text("High Impact (Red)") },
                    modifier = Modifier.height(48.dp)
                )
                FilterChip(
                    selected = !highImpactOnly,
                    onClick = { highImpactOnly = false },
                    label = { Text("All Events") },
                    modifier = Modifier.height(48.dp)
                )
            }
        }
        when {
            state.calendarLoading -> item { LoadingStateView("Loading weekly economic calendar...") }
            state.calendarError != null -> item { ErrorStateView(state.calendarError, offline = true, onRetry = onRefreshCalendar) }
            filteredCalendar.isEmpty() -> item {
                EmptyStateView(
                    title = "No upcoming matching events",
                    message = "Switch to All Events or tap refresh to reload this week's macro schedule.",
                    actionLabel = "Refresh",
                    onAction = onRefreshCalendar
                )
            }
            else -> items(filteredCalendar, key = { it.id }) { ev ->
                val isHigh = ev.impact.equals("High", ignoreCase = true)
                val isMed = ev.impact.equals("Medium", ignoreCase = true)
                val impactColor = when {
                    isHigh -> BearishRed
                    isMed -> AmberWarn
                    else -> TextSecondary
                }
                val impactBg = when {
                    isHigh -> BearishRedMuted
                    isMed -> AmberContainer
                    else -> ObsidianSurfaceVariant
                }
                val minsAway = (ev.timestampMs - now) / 60_000L
                val countdown = when {
                    minsAway > 60 -> "In ${minsAway / 60}h ${minsAway % 60}m"
                    minsAway >= 0 -> "In ${minsAway}m"
                    else -> "Released"
                }
                TerminalCard(borderColor = if (isHigh && minsAway in 0..120) BearishRed.copy(alpha = 0.5f) else ObsidianSurfaceVariant) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill("${ev.country} · ${ev.impact.uppercase()}", impactColor, impactBg, showDot = isHigh)
                            Text(TimeUtils.formatDateTime(ev.timestampMs, tzId), style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                        }
                        Text(countdown, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = if (minsAway in 0..90 && isHigh) BearishRed else CyanInfo)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(ev.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    if (ev.forecast.isNotBlank() || ev.previous.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Forecast: ${ev.forecast.ifBlank { "—" }} · Previous: ${ev.previous.ifBlank { "—" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(4.dp))
            SectionHeader(
                title = "Central Bank & Macro News",
                subtitle = "Verified public RSS · Federal Reserve & Central Banks",
                trailing = {
                    IconButton(onClick = onRefreshNews) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh news", tint = CyanInfo)
                    }
                }
            )
        }
        when {
            state.newsLoading -> item { LoadingStateView("Fetching public macro headlines...") }
            state.newsError != null -> item { ErrorStateView(state.newsError, offline = true, onRetry = onRefreshNews) }
            state.news.isEmpty() -> item {
                EmptyStateView(title = "No news items", message = "Tap refresh to fetch the latest central bank announcements.", actionLabel = "Refresh", onAction = onRefreshNews)
            }
            else -> items(state.news, key = { it.id }) { article ->
                TerminalCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPill(article.category, CyanInfo, CyanContainer)
                        Spacer(Modifier.width(8.dp))
                        Text(article.publishedText.take(20), style = MaterialTheme.typography.labelSmall, color = TextTertiary, maxLines = 1)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(article.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    if (article.summary.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(article.summary, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (article.link.startsWith("https://")) {
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(article.link)))
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Read Source (${article.source})", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AlertsAndNotificationsScreen(
    defaultSymbol: String,
    alertsState: DataUiState<List<PriceAlert>>,
    notificationsState: DataUiState<List<AppNotification>>,
    tzId: String,
    onAddAlert: (PriceAlert) -> Unit,
    onToggleAlert: (PriceAlert) -> Unit,
    onDeleteAlert: (String) -> Unit,
    onMarkNotifRead: (String) -> Unit,
    onMarkAllNotifRead: () -> Unit = {},
    onDeleteNotif: (String) -> Unit,
    onClearReadNotifs: () -> Unit = {}
) {
    var showCreate by remember { mutableStateOf(false) }
    val notifsList = (notificationsState as? DataUiState.Success)?.data.orEmpty()
    val hasUnread = notifsList.any { it.unread }
    val hasRead = notifsList.any { !it.unread }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader("Price Alerts", "In-app live monitoring while terminal is active")
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { showCreate = true },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = TextOnEmerald)
            ) {
                Icon(Icons.Outlined.AddAlert, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Create Price Alert")
            }
        }
        when (alertsState) {
            is DataUiState.Loading -> item { LoadingStateView("Loading alerts...") }
            is DataUiState.Error -> item { ErrorStateView(alertsState.message) }
            is DataUiState.Success -> {
                if (alertsState.data.isEmpty()) {
                    item {
                        EmptyStateView(
                            icon = Icons.Outlined.NotificationsActive,
                            title = "No alerts configured",
                            message = "Create crossing above/below alerts synced to your account."
                        )
                    }
                } else {
                    items(alertsState.data, key = { it.id }) { a ->
                        TerminalCard {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${a.symbol} · ${a.condition.replace("_", " ")} ${FormatUtils.formatPrice(a.targetValue, a.symbol)}", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                                    if (a.note.isNotBlank()) Text(a.note, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                                StatusPill(
                                    a.status,
                                    when (a.status) {
                                        "ACTIVE" -> BullishGreen
                                        "TRIGGERED" -> AmberWarn
                                        else -> TextSecondary
                                    },
                                    when (a.status) {
                                        "ACTIVE" -> BullishGreenMuted
                                        "TRIGGERED" -> AmberContainer
                                        else -> ObsidianSurfaceVariant
                                    }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                IconButton(onClick = { onToggleAlert(a) }) {
                                    Icon(if (a.status == "ACTIVE") Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = "Toggle alert", tint = CyanInfo)
                                }
                                IconButton(onClick = { onDeleteAlert(a.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete alert", tint = TextTertiary)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Notification Centre",
                subtitle = "Triggered alerts, trade milestones & archived events",
                trailing = if (hasUnread || hasRead) {
                    {
                        Row {
                            if (hasUnread) {
                                IconButton(onClick = onMarkAllNotifRead) {
                                    Icon(Icons.Outlined.DoneAll, contentDescription = "Mark all notifications read", tint = EmeraldPrimary)
                                }
                            }
                            if (hasRead) {
                                IconButton(onClick = onClearReadNotifs) {
                                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear read notifications", tint = BearishRed)
                                }
                            }
                        }
                    }
                } else null
            )
        }
        when (notificationsState) {
            is DataUiState.Loading -> item { LoadingStateView("Loading notifications...") }
            is DataUiState.Error -> item { ErrorStateView(notificationsState.message) }
            is DataUiState.Success -> {
                if (notificationsState.data.isEmpty()) {
                    item { Text("No notifications yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
                } else {
                    items(notificationsState.data, key = { it.id }) { n ->
                        TerminalCard(borderColor = if (n.unread) EmeraldPrimary.copy(alpha = 0.45f) else com.example.ui.theme.ObsidianBorder) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(n.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                                if (n.unread) {
                                    IconButton(onClick = { onMarkNotifRead(n.id) }) {
                                        Icon(Icons.Outlined.DoneAll, contentDescription = "Mark read", tint = EmeraldPrimary)
                                    }
                                }
                                IconButton(onClick = { onDeleteNotif(n.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete notification", tint = TextTertiary)
                                }
                            }
                            Text(n.message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            n.createdAt?.toDate()?.time?.let {
                                Text("${TimeUtils.formatDateTime(it, tzId)} ${TimeUtils.tzShortLabel(tzId)}", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CreateAlertDialog(defaultSymbol, onDismiss = { showCreate = false }) {
            onAddAlert(it)
            showCreate = false
        }
    }
}

@Composable
private fun CreateAlertDialog(defaultSymbol: String, onDismiss: () -> Unit, onCreate: (PriceAlert) -> Unit) {
    var symbol by remember { mutableStateOf(defaultSymbol) }
    var condition by remember { mutableStateOf("CROSS_ABOVE") }
    var price by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Price Alert") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = symbol, onValueChange = { symbol = it.uppercase() }, label = { Text("Symbol") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = condition == "CROSS_ABOVE", onClick = { condition = "CROSS_ABOVE" }, label = { Text("Above") }, modifier = Modifier.height(48.dp))
                    FilterChip(selected = condition == "CROSS_BELOW", onClick = { condition = "CROSS_BELOW" }, label = { Text("Below") }, modifier = Modifier.height(48.dp))
                }
                OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("Target Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") })
            }
        },
        confirmButton = {
            Button(onClick = {
                val p = price.toDoubleOrNull() ?: return@Button
                onCreate(PriceAlert(symbol = symbol.ifBlank { defaultSymbol }, condition = condition, targetValue = p, note = note))
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
