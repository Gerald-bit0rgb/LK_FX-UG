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
import com.example.domain.engine.JournalAnalytics
import com.example.domain.engine.PerformanceSummary
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

    // Track already-triggered alert IDs in memory to prevent duplicate notifications
    private val triggeredGuard = mutableSetOf<String>()

    fun evaluateAlerts(quotes: Map<String, MarketQuote>) {
        val alerts = (alertsState.value as? DataUiState.Success)?.data ?: return
        val now = System.currentTimeMillis()
        alerts.filter { it.status == "ACTIVE" && it.id !in triggeredGuard }.forEach { alert ->
            val px = quotes[alert.symbol]?.price ?: return@forEach
            val hit = when (alert.condition) {
                "CROSS_ABOVE" -> px >= alert.targetValue && alert.targetValue > 0
                "CROSS_BELOW" -> px <= alert.targetValue && alert.targetValue > 0
                else -> false
            }
            if (hit) {
                triggeredGuard.add(alert.id)
                viewModelScope.launch {
                    repository.updateAlert(
                        alert.id,
                        mapOf(
                            "status" to "TRIGGERED",
                            "lastTriggeredAtMs" to now,
                            "triggerPrice" to px
                        )
                    )
                    repository.addNotification(
                        category = "ALERT",
                        title = "${alert.symbol} Alert Triggered",
                        message = "${alert.condition.replace("_", " ")} ${alert.targetValue} hit at $px",
                        symbol = alert.symbol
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

    fun markNotificationRead(id: String) {
        viewModelScope.launch { repository.markNotificationRead(id) }
    }

    fun deleteNotification(id: String) {
        viewModelScope.launch { repository.deleteNotification(id) }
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
