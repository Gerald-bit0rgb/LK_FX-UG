package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.LkFxRepository
import com.example.data.model.AppNotification
import com.example.data.model.JournalTrade
import com.example.data.model.MarketQuote
import com.example.data.model.PriceAlert
import com.example.data.model.SavedAnalysis
import com.example.data.model.SavedDrawing
import com.example.core.FormatUtils
import com.example.domain.engine.JournalAnalytics
import com.example.domain.engine.PerformanceSummary
import com.example.domain.engine.TradeLifecycleEngine
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PriceAlertTriggerEvent(
    val symbol: String,
    val title: String,
    val message: String
)

data class OpenTradeAlertEvent(
    val tradeId: String,
    val symbol: String,
    val direction: String,
    val milestoneLabel: String,
    val livePrice: Double,
    val entryPrice: Double,
    val stopLoss: Double,
    val takeProfit: Double
)

sealed interface DataUiState<out T> {
    data object Loading : DataUiState<Nothing>
    data class Success<T>(val data: T) : DataUiState<T>
    data class Error(val message: String) : DataUiState<Nothing>
}

class UserDataViewModel(
    private val repository: LkFxRepository
) : ViewModel() {

    private fun <T> observeWrapped(
        source: kotlinx.coroutines.flow.Flow<List<T>>,
        fallbackMsg: String
    ): StateFlow<DataUiState<List<T>>> = source
        .map<List<T>, DataUiState<List<T>>> { DataUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            emit(DataUiState.Error((firestoreError ?: error).message ?: fallbackMsg))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DataUiState.Loading)

    val tradesState: StateFlow<DataUiState<List<JournalTrade>>> =
        observeWrapped(repository.observeTrades(), "Failed to load trading journal")

    val alertsState: StateFlow<DataUiState<List<PriceAlert>>> =
        observeWrapped(repository.observeAlerts(), "Failed to load price alerts")

    val drawingsState: StateFlow<DataUiState<List<SavedDrawing>>> =
        observeWrapped(repository.observeDrawings(), "Failed to load saved drawings")

    val analysesState: StateFlow<DataUiState<List<SavedAnalysis>>> =
        observeWrapped(repository.observeAnalyses(), "Failed to load analysis history")

    val notificationsState: StateFlow<DataUiState<List<AppNotification>>> =
        observeWrapped(repository.observeNotifications(), "Failed to load notifications")

    val performanceSummary: StateFlow<PerformanceSummary> = tradesState
        .map { st ->
            if (st is DataUiState.Success) JournalAnalytics.compute(st.data)
            else JournalAnalytics.compute(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), JournalAnalytics.compute(emptyList()))

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    fun clearActionMessage() { _actionMessage.value = null }

    // Track already-triggered alert IDs & open trade milestones in memory to prevent duplicates
    private val triggeredGuard = mutableSetOf<String>()
    private val openTradeGuard = mutableSetOf<String>()

    private val _priceAlertEvents = MutableSharedFlow<PriceAlertTriggerEvent>(extraBufferCapacity = 16)
    val priceAlertEvents: SharedFlow<PriceAlertTriggerEvent> = _priceAlertEvents.asSharedFlow()

    private val _openTradeEvents = MutableSharedFlow<OpenTradeAlertEvent>(extraBufferCapacity = 16)
    val openTradeEvents: SharedFlow<OpenTradeAlertEvent> = _openTradeEvents.asSharedFlow()

    fun evaluateAlerts(
        quotes: Map<String, MarketQuote>,
        notificationsEnabled: Boolean = true,
        sessionLevelsBySymbol: Map<String, com.example.data.model.SessionLevelSet> = emptyMap()
    ) {
        val alerts = (alertsState.value as? DataUiState.Success)?.data ?: return
        val now = System.currentTimeMillis()
        alerts.filter { it.status == "ACTIVE" && it.id !in triggeredGuard }.forEach { alert ->
            val eval = TradeLifecycleEngine.evaluatePriceAlert(
                alert = alert,
                quote = quotes[alert.symbol],
                sessionLevels = sessionLevelsBySymbol[alert.symbol]
            ) ?: return@forEach
            triggeredGuard.add(alert.id)
            if (notificationsEnabled) {
                _priceAlertEvents.tryEmit(PriceAlertTriggerEvent(alert.symbol, eval.title, eval.message))
            }
            viewModelScope.launch {
                repository.updateAlert(
                    alert.id,
                    mapOf(
                        "status" to "TRIGGERED",
                        "lastTriggeredAtMs" to now,
                        "triggerPrice" to eval.livePrice
                    )
                )
                repository.addNotification(
                    category = "ALERT",
                    title = eval.title,
                    message = eval.message,
                    symbol = alert.symbol
                )
            }
        }
    }

    fun evaluateOpenTrades(quotes: Map<String, MarketQuote>, notificationsEnabled: Boolean = true) {
        if (!notificationsEnabled) return
        val trades = (tradesState.value as? DataUiState.Success)?.data ?: return
        trades.filter { it.status == "OPEN" && it.id.isNotBlank() }.forEach { trade ->
            val liveStatus = TradeLifecycleEngine.evaluateOpenTrade(trade, quotes)
            val livePx = liveStatus.livePrice ?: return@forEach
            val milestone = liveStatus.milestoneLabel ?: return@forEach
            val milestoneKey = when {
                milestone.startsWith("TP") -> "TP"
                milestone.startsWith("SL") -> "SL"
                milestone.contains("BE safe") -> "BE"
                else -> milestone
            }
            val fp = "${trade.id}_${milestoneKey}_${FormatUtils.formatPrice(trade.stopLoss, trade.symbol)}_${FormatUtils.formatPrice(trade.takeProfit, trade.symbol)}"
            if (openTradeGuard.add(fp)) {
                if (openTradeGuard.size > 200) openTradeGuard.clear()
                _openTradeEvents.tryEmit(
                    OpenTradeAlertEvent(
                        tradeId = trade.id,
                        symbol = trade.symbol,
                        direction = trade.direction,
                        milestoneLabel = milestone,
                        livePrice = livePx,
                        entryPrice = trade.entryPrice,
                        stopLoss = trade.stopLoss,
                        takeProfit = trade.takeProfit
                    )
                )
                viewModelScope.launch {
                    repository.addNotification(
                        category = "SIGNAL",
                        title = "Journal ${trade.symbol} ${trade.direction} · $milestone",
                        message = "Live: ${FormatUtils.formatPrice(livePx, trade.symbol)} | Entry: ${FormatUtils.formatPrice(trade.entryPrice, trade.symbol)} | SL: ${FormatUtils.formatPrice(trade.stopLoss, trade.symbol)} | TP: ${FormatUtils.formatPrice(trade.takeProfit, trade.symbol)}",
                        symbol = trade.symbol
                    )
                }
            }
        }
    }

    fun addTrade(trade: JournalTrade) {
        viewModelScope.launch {
            repository.addTrade(trade)
                .onSuccess { _actionMessage.value = "Trade saved to journal." }
                .onFailure { _actionMessage.value = "Failed to save trade: ${it.localizedMessage}" }
        }
    }

    fun updateTrade(tradeId: String, updates: Map<String, Any?>) {
        viewModelScope.launch {
            repository.updateTrade(tradeId, updates)
                .onSuccess { _actionMessage.value = "Trade updated." }
                .onFailure { _actionMessage.value = "Update failed: ${it.localizedMessage}" }
        }
    }

    fun deleteTrade(tradeId: String) {
        viewModelScope.launch {
            repository.deleteTrade(tradeId)
                .onSuccess { _actionMessage.value = "Trade deleted." }
                .onFailure { _actionMessage.value = "Delete failed: ${it.localizedMessage}" }
        }
    }

    fun addAlert(alert: PriceAlert) {
        viewModelScope.launch {
            repository.addAlert(alert)
                .onSuccess { _actionMessage.value = "Alert created." }
                .onFailure { _actionMessage.value = "Alert error: ${it.localizedMessage}" }
        }
    }

    fun toggleAlertStatus(alert: PriceAlert) {
        val next = if (alert.status == "ACTIVE") "PAUSED" else "ACTIVE"
        if (next == "ACTIVE") triggeredGuard.remove(alert.id)
        viewModelScope.launch {
            repository.updateAlert(alert.id, mapOf("status" to next))
        }
    }

    fun deleteAlert(alertId: String) {
        triggeredGuard.remove(alertId)
        viewModelScope.launch { repository.deleteAlert(alertId) }
    }

    fun saveDrawing(drawing: SavedDrawing) {
        viewModelScope.launch {
            repository.addDrawing(drawing)
                .onSuccess { _actionMessage.value = "Drawing saved." }
                .onFailure { _actionMessage.value = "Failed to save drawing: ${it.localizedMessage}" }
        }
    }

    fun deleteDrawing(drawingId: String) {
        viewModelScope.launch { repository.deleteDrawing(drawingId) }
    }

    fun saveAnalysis(analysis: SavedAnalysis) {
        viewModelScope.launch {
            repository.saveAnalysis(analysis)
                .onSuccess {
                    _actionMessage.value = "Analysis archived."
                    repository.addNotification(
                        category = "AI",
                        title = "${analysis.symbol} Analysis Saved",
                        message = "${analysis.directionTf}/${analysis.middleTf}/${analysis.entryTf} · ${analysis.bias} (${analysis.setupStatus})",
                        symbol = analysis.symbol
                    )
                }
                .onFailure { _actionMessage.value = "Archive failed: ${it.localizedMessage}" }
        }
    }

    fun deleteAnalysis(analysisId: String) {
        viewModelScope.launch {
            repository.deleteAnalysis(analysisId)
                .onSuccess { _actionMessage.value = "Analysis deleted." }
                .onFailure { _actionMessage.value = "Delete failed: ${it.localizedMessage}" }
        }
    }

    fun markNotificationRead(id: String) {
        viewModelScope.launch { repository.markNotificationRead(id) }
    }

    fun markAllNotificationsRead() {
        val unreadIds = (notificationsState.value as? DataUiState.Success)?.data
            ?.filter { it.unread && it.id.isNotBlank() }
            ?.map { it.id }
            .orEmpty()
        if (unreadIds.isEmpty()) return
        viewModelScope.launch {
            repository.markAllNotificationsRead(unreadIds)
                .onSuccess { _actionMessage.value = "All notifications marked read." }
                .onFailure { _actionMessage.value = "Update failed: ${it.localizedMessage}" }
        }
    }

    fun deleteNotification(id: String) {
        viewModelScope.launch { repository.deleteNotification(id) }
    }

    fun clearReadNotifications() {
        val readIds = (notificationsState.value as? DataUiState.Success)?.data
            ?.filter { !it.unread && it.id.isNotBlank() }
            ?.map { it.id }
            .orEmpty()
        if (readIds.isEmpty()) return
        viewModelScope.launch {
            repository.clearNotifications(readIds)
                .onSuccess { _actionMessage.value = "Cleared ${readIds.size} read notifications." }
                .onFailure { _actionMessage.value = "Clear failed: ${it.localizedMessage}" }
        }
    }

    private var guestMigrationDone = false

    fun migrateGuestRecords(
        loadSnapshot: suspend () -> GuestMigrationSnapshot,
        onClearMigrated: suspend (Boolean, Boolean, Boolean, Boolean) -> Unit
    ) {
        if (guestMigrationDone) return
        guestMigrationDone = true
        viewModelScope.launch {
            val snap = runCatching { loadSnapshot() }.getOrNull() ?: return@launch
            if (snap.isEmpty) return@launch
            var migratedCount = 0
            var tradesOk = snap.trades.isNotEmpty()
            snap.trades.forEach { t ->
                val res = repository.addTrade(t.copy(id = ""))
                if (res.isSuccess) migratedCount++ else tradesOk = false
            }
            var alertsOk = snap.alerts.isNotEmpty()
            snap.alerts.forEach { a ->
                val res = repository.addAlert(a.copy(id = ""))
                if (res.isSuccess) migratedCount++ else alertsOk = false
            }
            var drawingsOk = snap.drawings.isNotEmpty()
            snap.drawings.forEach { d ->
                val res = repository.addDrawing(d.copy(id = ""))
                if (res.isSuccess) migratedCount++ else drawingsOk = false
            }
            var analysesOk = snap.analyses.isNotEmpty()
            snap.analyses.forEach { an ->
                val res = repository.saveAnalysis(an.copy(id = ""))
                if (res.isSuccess) migratedCount++ else analysesOk = false
            }
            if (tradesOk || alertsOk || drawingsOk || analysesOk) {
                onClearMigrated(tradesOk, alertsOk, drawingsOk, analysesOk)
            }
            if (migratedCount > 0) {
                _actionMessage.value = "Synced $migratedCount local Guest item(s) to your Google cloud account."
            }
        }
    }

    fun logSignalNotification(symbol: String, title: String, message: String) {
        viewModelScope.launch {
            repository.addNotification(
                category = "SIGNAL",
                title = title,
                message = message,
                symbol = symbol
            )
        }
    }
}

data class GuestMigrationSnapshot(
    val trades: List<JournalTrade>,
    val alerts: List<PriceAlert>,
    val drawings: List<SavedDrawing>,
    val analyses: List<SavedAnalysis>
) {
    val isEmpty: Boolean
        get() = trades.isEmpty() && alerts.isEmpty() && drawings.isEmpty() && analyses.isEmpty()
}
