package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiOrchestrator
import com.example.data.local.AppPreferences
import com.example.data.local.ChartOverlaySettings
import com.example.data.local.PreferencesStore
import com.example.data.model.AiChatMessage
import com.example.data.model.AiProviderConfig
import com.example.data.model.AiProviderRunResult
import com.example.data.model.AiProviderSlot
import com.example.data.model.BreakMethod
import com.example.data.model.Candle
import com.example.data.model.FeedStatus
import com.example.data.model.Instrument
import com.example.data.model.MarketQuote
import com.example.data.model.MtfAnalysisResult
import com.example.data.model.MtfConfig
import com.example.data.model.ProviderType
import com.example.data.model.SavedDrawing
import com.example.data.model.SessionLevelSet
import com.example.core.FormatUtils
import com.example.data.model.SetupStatus
import com.example.data.model.SmcAnalysisResult
import com.example.data.model.SmcConfig
import com.example.data.model.SupportedInstruments
import com.example.data.model.Timeframe
import com.example.data.model.TradePlan
import com.example.data.network.EconomicEvent
import com.example.data.network.MarketDataService
import com.example.data.network.NewsArticle
import com.example.domain.engine.KillzoneStatus
import com.example.domain.engine.LifecycleNotificationEvent
import com.example.domain.engine.MtfEngine
import com.example.domain.engine.SessionEngine
import com.example.domain.engine.SmcEngine
import com.example.domain.engine.TradeLifecycleEngine
import com.example.domain.engine.TradingSessionStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ScannerRow(
    val instrument: Instrument,
    val quote: MarketQuote?,
    val mtf: MtfAnalysisResult
)

data class SignalAlertEvent(
    val symbol: String,
    val status: SetupStatus,
    val plan: TradePlan
)

data class MarketUiState(
    val selectedSymbol: String = "BTCUSDT",
    val selectedTimeframe: Timeframe = Timeframe.H1,
    val quotes: Map<String, MarketQuote> = emptyMap(),
    val quotesLoading: Boolean = true,
    val quotesError: String? = null,
    val candles: List<Candle> = emptyList(),
    val candlesLoading: Boolean = false,
    val candlesError: String? = null,
    val smcResult: SmcAnalysisResult? = null,
    val chartSignalPlan: TradePlan? = null,
    val sessionLevels: SessionLevelSet = SessionLevelSet(),
    val sessions: List<TradingSessionStatus> = SessionEngine.evaluateSessions(),
    val killzones: List<KillzoneStatus> = SessionEngine.evaluateKillzones(),
    val fxWeekendClosed: Boolean = SessionEngine.isFxWeekendClosed(),
    val mtfConfig: MtfConfig = MtfConfig(),
    val mtfResult: MtfAnalysisResult? = null,
    val mtfLoading: Boolean = false,
    val mtfError: String? = null,
    val scannerRows: List<ScannerRow> = emptyList(),
    val scannerLoading: Boolean = false,
    val watchlistSignals: Map<String, MtfAnalysisResult> = emptyMap(),
    val watchlistChecking: Boolean = false,
    val aiRunning: Boolean = false,
    val aiResults: List<AiProviderRunResult> = emptyList(),
    val aiError: String? = null,
    val chatMessages: List<AiChatMessage> = emptyList(),
    val chatStreaming: Boolean = false,
    val news: List<NewsArticle> = emptyList(),
    val newsLoading: Boolean = false,
    val newsError: String? = null,
    val calendarEvents: List<EconomicEvent> = emptyList(),
    val calendarLoading: Boolean = false,
    val calendarError: String? = null,
    val lastQuoteRefreshMs: Long = 0L,
    val wsConnected: Boolean = false,
    val backendConfigured: Boolean = false,
    val oandaDirectConfigured: Boolean = false,
    val oandaEnvironment: String = "practice",
    val oandaMaskedAccount: String = "",
    val oandaMaskedToken: String = "",
    val oandaTesting: Boolean = false,
    val oandaStatusMessage: String? = null,
    val oandaError: String? = null,
    val providerStatuses: List<Pair<com.example.data.marketdata.ProviderId, com.example.data.marketdata.ConnectionStatus>> = emptyList(),
    val sessionApiKeys: Map<AiProviderSlot, String> = emptyMap()
) {
    val selectedInstrument: Instrument get() = SupportedInstruments.bySymbol(selectedSymbol)
    val selectedQuote: MarketQuote? get() = quotes[selectedSymbol]
}

class TradingViewModel(
    private val preferencesStore: PreferencesStore,
    appContext: android.content.Context? = null
) : ViewModel() {

    private val marketService = MarketDataService(appContext)
    private val aiOrchestrator = AiOrchestrator()

    private val _state = MutableStateFlow(MarketUiState())
    val state: StateFlow<MarketUiState> = _state.asStateFlow()

    val preferences: StateFlow<AppPreferences> = preferencesStore.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AppPreferences())

    val aiConfigs: StateFlow<List<AiProviderConfig>> = preferencesStore.aiConfigsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val guestDrawings: StateFlow<List<SavedDrawing>> = preferencesStore.guestDrawingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _signalEvents = MutableSharedFlow<SignalAlertEvent>(extraBufferCapacity = 16)
    val signalEvents: SharedFlow<SignalAlertEvent> = _signalEvents.asSharedFlow()

    private val _lifecycleEvents = MutableSharedFlow<LifecycleNotificationEvent>(extraBufferCapacity = 16)
    val lifecycleEvents: SharedFlow<LifecycleNotificationEvent> = _lifecycleEvents.asSharedFlow()

    // Key -> (fingerprint, lastNotifiedMs) to prevent duplicate alerts for the same setup
    private val notifiedSignals = mutableMapOf<String, Pair<String, Long>>()
    private val notifiedMilestones = mutableSetOf<String>()
    private var watchlistJob: Job? = null

    private var wsJob: Job? = null
    private var lastSmcConfig: SmcConfig = SmcConfig()

    init {
        viewModelScope.launch {
            val savedPrefs = runCatching { preferencesStore.preferencesFlow.first() }.getOrNull()
            if (savedPrefs != null) {
                lastSmcConfig = savedPrefs.smcConfig
                val restoredInst = SupportedInstruments.bySymbol(savedPrefs.defaultSymbol)
                _state.update { st ->
                    val tf = if (st.selectedTimeframe in restoredInst.supportedTimeframes) {
                        st.selectedTimeframe
                    } else {
                        restoredInst.supportedTimeframes.firstOrNull() ?: Timeframe.H1
                    }
                    st.copy(
                        selectedSymbol = restoredInst.symbol,
                        selectedTimeframe = tf,
                        mtfConfig = savedPrefs.mtfConfig
                    )
                }
            }
            syncOandaCredentialState()
            if (marketService.oandaProxyClient.isConfigured()) {
                marketService.clientWsManager.start(listOf(_state.value.selectedSymbol))
                viewModelScope.launch {
                    marketService.clientWsManager.quoteUpdates.collect { nq ->
                        val mq = com.example.data.marketdata.PriceNormalizer.toMarketQuote(nq)
                        _state.update { st ->
                            st.copy(
                                quotes = st.quotes + (mq.symbol to mq),
                                providerStatuses = marketService.providerRouter.providerSummary()
                            )
                        }
                    }
                }
            }
            refreshQuotes()
            loadSelectedChart()
            runMtfAnalysis()
            startTickerAndSessionLoop()
            fetchNews()
            fetchEconomicCalendar()
        }
    }

    private fun startTickerAndSessionLoop() {
        viewModelScope.launch {
            refreshQuotes(silent = false)
            delay(2_000L)
            checkWatchlistSignals(silent = true)
            var tick = 0
            while (isActive) {
                delay(10_000L)
                tick++
                _state.update {
                    it.copy(
                        sessions = SessionEngine.evaluateSessions(),
                        killzones = SessionEngine.evaluateKillzones(),
                        fxWeekendClosed = SessionEngine.isFxWeekendClosed()
                    )
                }
                refreshQuotes(silent = true)
                if (tick % 3 == 0) {
                    checkWatchlistSignals(silent = true)
                }
            }
        }
    }

    fun refreshQuotes(silent: Boolean = false) {
        viewModelScope.launch {
            if (!silent) _state.update { it.copy(quotesLoading = true, quotesError = null) }
            try {
                val quotes = marketService.fetchAllQuotes()
                _state.update {
                    it.copy(
                        quotes = quotes,
                        quotesLoading = false,
                        quotesError = null,
                        lastQuoteRefreshMs = System.currentTimeMillis(),
                        backendConfigured = marketService.providerRouter.isOandaConfigured(),
                        providerStatuses = marketService.providerRouter.providerSummary()
                    )
                }
                evaluateLifecycles(quotes)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        quotesLoading = false,
                        quotesError = e.localizedMessage ?: "Failed to refresh market quotes."
                    )
                }
            }
        }
    }

    fun selectInstrument(symbol: String) {
        val inst = SupportedInstruments.bySymbol(symbol)
        val validTf = if (_state.value.selectedTimeframe in inst.supportedTimeframes) {
            _state.value.selectedTimeframe
        } else {
            inst.supportedTimeframes.firstOrNull() ?: Timeframe.H1
        }
        _state.update {
            it.copy(
                selectedSymbol = inst.symbol,
                selectedTimeframe = validTf,
                aiResults = emptyList(),
                aiError = null
            )
        }
        viewModelScope.launch { preferencesStore.setDefaultSymbol(inst.symbol) }
        if (marketService.oandaProxyClient.isConfigured()) {
            marketService.clientWsManager.subscribe(inst.symbol)
        }
        loadSelectedChart(force = true)
        runMtfAnalysis()
    }

    fun selectTimeframe(timeframe: Timeframe) {
        _state.update { it.copy(selectedTimeframe = timeframe) }
        loadSelectedChart(force = true)
    }

    fun loadSelectedChart(force: Boolean = false) {
        val inst = _state.value.selectedInstrument
        val tf = _state.value.selectedTimeframe
        wsJob?.cancel()
        _state.update { it.copy(candlesLoading = true, candlesError = null, wsConnected = false) }

        viewModelScope.launch {
            val res = marketService.fetchCandles(inst, tf, limit = 180, forceRefresh = force)
            res.onSuccess { candles ->
                val smc = SmcEngine.analyze(inst.symbol, tf.code, candles, lastSmcConfig)
                val chartPlan = MtfEngine.buildChartTradePlan(inst.symbol, smc, _state.value.quotes[inst.symbol])
                val sessLevels = SessionEngine.computeSessionLevels(candles)
                _state.update {
                    it.copy(
                        candles = candles,
                        candlesLoading = false,
                        candlesError = null,
                        smcResult = smc,
                        chartSignalPlan = chartPlan,
                        sessionLevels = sessLevels
                    )
                }
                startLiveWebSocket(inst, tf)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        candles = emptyList(),
                        candlesLoading = false,
                        candlesError = err.localizedMessage ?: "Unable to load candles for ${inst.symbol}.",
                        smcResult = null,
                        chartSignalPlan = null
                    )
                }
            }
        }
    }

    private fun startLiveWebSocket(inst: Instrument, tf: Timeframe) {
        if (inst.provider != ProviderType.BINANCE_PUBLIC &&
            inst.provider != ProviderType.DERIV_PUBLIC &&
            inst.provider != ProviderType.OANDA_PROXY
        ) return
        wsJob?.cancel()
        if (inst.provider == ProviderType.OANDA_PROXY && marketService.oandaDirectClient.isConfigured()) {
            wsJob = viewModelScope.launch {
                val stepMs = tf.minutes.toLong() * 60_000L
                marketService.oandaDirectClient.streamLivePrice(inst).collect { nq ->
                    val px = nq.mid ?: return@collect
                    val mq = com.example.data.marketdata.PriceNormalizer.toMarketQuote(nq)
                    _state.update { st ->
                        if (st.selectedSymbol != inst.symbol || st.selectedTimeframe != tf) return@update st
                        val updated = st.candles.toMutableList()
                        val last = updated.lastOrNull()
                        if (last != null) {
                            val bucketStart = (nq.timestampMs / stepMs) * stepMs
                            if (bucketStart <= last.openTimeMs) {
                                updated[updated.lastIndex] = last.copy(
                                    high = maxOf(last.high, px),
                                    low = minOf(last.low, px),
                                    close = px
                                )
                            } else {
                                updated += Candle(
                                    openTimeMs = bucketStart,
                                    closeTimeMs = bucketStart + stepMs - 1L,
                                    open = px,
                                    high = px,
                                    low = px,
                                    close = px,
                                    volume = 0.0,
                                    closed = false
                                )
                            }
                        }
                        st.copy(
                            candles = updated.takeLast(200),
                            quotes = st.quotes + (inst.symbol to mq),
                            wsConnected = true
                        )
                    }
                    evaluateLifecycles(_state.value.quotes)
                }
            }
            return
        }
        wsJob = viewModelScope.launch {
            marketService.streamLiveCandle(inst, tf).collect { live ->
                _state.update { st ->
                    if (st.selectedSymbol != inst.symbol || st.selectedTimeframe != tf) return@update st
                    val updated = st.candles.toMutableList()
                    val idx = updated.indexOfLast { it.openTimeMs == live.openTimeMs }
                    if (idx >= 0) updated[idx] = live else updated.add(live)
                    val trimmed = updated.takeLast(200)
                    val existing = st.quotes[inst.symbol]
                    val liveQuote = existing?.copy(
                        price = live.close,
                        feedStatus = FeedStatus.LIVE,
                        updatedAtMs = System.currentTimeMillis(),
                        connectionStatus = if (existing.isBackupProvider) {
                            com.example.data.marketdata.ConnectionStatus.BACKUP_PROVIDER
                        } else {
                            com.example.data.marketdata.ConnectionStatus.LIVE
                        },
                        freshness = com.example.data.marketdata.DataFreshness.REALTIME
                    )
                    val quotes = if (liveQuote != null) st.quotes + (inst.symbol to liveQuote) else st.quotes
                    val newSmc = if (live.closed || st.smcResult == null) {
                        SmcEngine.analyze(inst.symbol, tf.code, trimmed, lastSmcConfig)
                    } else st.smcResult
                    val newChartPlan = if (newSmc != null && (live.closed || st.chartSignalPlan == null)) {
                        MtfEngine.buildChartTradePlan(inst.symbol, newSmc, liveQuote ?: st.quotes[inst.symbol])
                    } else st.chartSignalPlan
                    st.copy(
                        candles = trimmed,
                        quotes = quotes,
                        smcResult = newSmc,
                        chartSignalPlan = newChartPlan,
                        wsConnected = true
                    )
                }
                evaluateLifecycles(_state.value.quotes)
            }
        }
    }

    fun updateMtfConfig(config: MtfConfig) {
        _state.update {
            it.copy(
                mtfConfig = config,
                mtfError = if (MtfEngine.isValidHierarchy(config)) null else "Timeframes must be ordered strictly: DTF > ETF > CETF."
            )
        }
        if (MtfEngine.isValidHierarchy(config)) {
            viewModelScope.launch { preferencesStore.updateMtfConfig(config) }
            runMtfAnalysis()
            if (preferences.value.watchlistSymbols.isNotEmpty()) {
                checkWatchlistSignals(silent = true)
            }
        }
    }

    fun runMtfAnalysis() {
        val inst = _state.value.selectedInstrument
        val cfg = _state.value.mtfConfig
        if (inst.provider != ProviderType.BINANCE_PUBLIC &&
            inst.provider != ProviderType.OANDA_PROXY &&
            inst.provider != ProviderType.DERIV_PUBLIC
        ) {
            _state.update {
                it.copy(
                    mtfLoading = false,
                    mtfResult = null,
                    mtfError = "${inst.symbol} uses ${inst.provider.displayName} (intraday candles required for multi-timeframe SMC analysis)."
                )
            }
            return
        }
        if (!MtfEngine.isValidHierarchy(cfg)) {
            _state.update { it.copy(mtfError = "Select DTF > ETF > CETF in descending order.") }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(mtfLoading = true, mtfError = null) }
            val dtfRes = marketService.fetchCandles(inst, cfg.directionTf, limit = 160)
            val mtfRes = marketService.fetchCandles(inst, cfg.middleTf, limit = 160)
            val etfRes = marketService.fetchCandles(inst, cfg.entryTf, limit = 160)

            val err = dtfRes.exceptionOrNull() ?: mtfRes.exceptionOrNull() ?: etfRes.exceptionOrNull()
            if (err != null) {
                _state.update { it.copy(mtfLoading = false, mtfError = err.localizedMessage ?: "Failed to load multi-timeframe candles.") }
                return@launch
            }
            val dtfSmc = SmcEngine.analyze(inst.symbol, cfg.directionTf.code, dtfRes.getOrThrow(), lastSmcConfig)
            val mtfSmc = SmcEngine.analyze(inst.symbol, cfg.middleTf.code, mtfRes.getOrThrow(), lastSmcConfig)
            val etfSmc = SmcEngine.analyze(inst.symbol, cfg.entryTf.code, etfRes.getOrThrow(), lastSmcConfig)
            val result = MtfEngine.analyze(inst.symbol, cfg, dtfSmc, mtfSmc, etfSmc, quote = _state.value.quotes[inst.symbol])
            _state.update {
                val updatedWatch = if (inst.symbol in preferences.value.watchlistSymbols) {
                    it.watchlistSignals + (inst.symbol to result)
                } else it.watchlistSignals
                it.copy(mtfLoading = false, mtfResult = result, mtfError = null, watchlistSignals = updatedWatch)
            }
            maybeNotifyIfWatched(result)
        }
    }

    fun toggleWatchlist(symbol: String) {
        viewModelScope.launch {
            val clean = symbol.trim().uppercase()
            val added = preferencesStore.toggleWatchlistSymbol(clean)
            if (added) {
                checkWatchlistSignals(silent = false, onlySymbol = clean)
            } else {
                _state.update { it.copy(watchlistSignals = it.watchlistSignals - clean) }
                notifiedSignals.remove(clean)
            }
        }
    }

    fun checkWatchlistSignals(silent: Boolean = false, onlySymbol: String? = null) {
        val watched = preferences.value.watchlistSymbols
        if (watched.isEmpty()) {
            _state.update { it.copy(watchlistSignals = emptyMap(), watchlistChecking = false) }
            return
        }
        val targets = if (onlySymbol != null) listOf(onlySymbol) else watched.toList()
        if (onlySymbol == null && watchlistJob?.isActive == true) return
        val job = viewModelScope.launch {
            if (!silent) _state.update { it.copy(watchlistChecking = true) }
            val cfg = _state.value.mtfConfig
            val updatedMap = _state.value.watchlistSignals.filterKeys { it in watched }.toMutableMap()
            for (sym in targets) {
                val inst = SupportedInstruments.bySymbol(sym)
                if (inst.provider != ProviderType.BINANCE_PUBLIC &&
                    inst.provider != ProviderType.DERIV_PUBLIC &&
                    inst.provider != ProviderType.OANDA_PROXY
                ) continue
                val d = marketService.fetchCandles(inst, cfg.directionTf, 120).getOrNull() ?: continue
                val m = marketService.fetchCandles(inst, cfg.middleTf, 120).getOrNull() ?: continue
                val e = marketService.fetchCandles(inst, cfg.entryTf, 120).getOrNull() ?: continue
                val res = MtfEngine.analyze(
                    inst.symbol,
                    cfg,
                    SmcEngine.analyze(inst.symbol, cfg.directionTf.code, d, lastSmcConfig),
                    SmcEngine.analyze(inst.symbol, cfg.middleTf.code, m, lastSmcConfig),
                    SmcEngine.analyze(inst.symbol, cfg.entryTf.code, e, lastSmcConfig),
                    quote = _state.value.quotes[inst.symbol]
                )
                updatedMap[inst.symbol] = res
                maybeNotifyIfWatched(res)
                delay(150L)
            }
            _state.update { it.copy(watchlistSignals = updatedMap, watchlistChecking = false) }
        }
        if (onlySymbol == null) watchlistJob = job
    }

    private fun maybeNotifyIfWatched(result: MtfAnalysisResult) {
        if (result.symbol !in preferences.value.watchlistSymbols) return
        if (!preferences.value.notificationsEnabled) return
        val plan = result.tradePlan ?: return
        if (result.status != SetupStatus.CONFIRMED && result.status != SetupStatus.DEVELOPING) return

        val fingerprint = "${plan.direction.name}_${FormatUtils.formatPrice(plan.entryMid, result.symbol)}_${FormatUtils.formatPrice(plan.stopLoss, result.symbol)}_${FormatUtils.formatPrice(plan.takeProfit1, result.symbol)}"
        val now = System.currentTimeMillis()
        val prev = notifiedSignals[result.symbol]
        if (prev != null && (prev.first == fingerprint || now - prev.second < 30 * 60_000L)) {
            return
        }
        notifiedSignals[result.symbol] = fingerprint to now
        _signalEvents.tryEmit(SignalAlertEvent(result.symbol, result.status, plan))
    }

    fun runMarketScanner() {
        viewModelScope.launch {
            _state.update { it.copy(scannerLoading = true) }
            val cfg = _state.value.mtfConfig
            val watched = preferences.value.watchlistSymbols
            val watchMap = _state.value.watchlistSignals.toMutableMap()
            val rows = mutableListOf<ScannerRow>()
            for (inst in SupportedInstruments.scannerSymbols) {
                val d = marketService.fetchCandles(inst, cfg.directionTf, 120).getOrNull() ?: continue
                val m = marketService.fetchCandles(inst, cfg.middleTf, 120).getOrNull() ?: continue
                val e = marketService.fetchCandles(inst, cfg.entryTf, 120).getOrNull() ?: continue
                val res = MtfEngine.analyze(
                    inst.symbol,
                    cfg,
                    SmcEngine.analyze(inst.symbol, cfg.directionTf.code, d, lastSmcConfig),
                    SmcEngine.analyze(inst.symbol, cfg.middleTf.code, m, lastSmcConfig),
                    SmcEngine.analyze(inst.symbol, cfg.entryTf.code, e, lastSmcConfig),
                    quote = _state.value.quotes[inst.symbol]
                )
                rows += ScannerRow(inst, _state.value.quotes[inst.symbol], res)
                if (inst.symbol in watched) {
                    watchMap[inst.symbol] = res
                    maybeNotifyIfWatched(res)
                }
            }
            val sorted = rows.sortedWith(
                compareBy<ScannerRow>(
                    { it.mtf.tradePlan == null },
                    {
                        when (it.mtf.status) {
                            SetupStatus.CONFIRMED -> 0
                            SetupStatus.DEVELOPING -> 1
                            SetupStatus.WAITING -> 2
                            SetupStatus.INVALIDATED -> 3
                            SetupStatus.NO_TRADE -> 4
                        }
                    }
                )
            )
            _state.update { it.copy(scannerRows = sorted, watchlistSignals = watchMap, scannerLoading = false) }
        }
    }

    fun runAiAnalysis(compareAll: Boolean = false) {
        val mtf = _state.value.mtfResult
        if (mtf == null) {
            _state.update { it.copy(aiError = "Run Multi-Timeframe analysis on a live instrument first.") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(aiRunning = true, aiError = null, aiResults = emptyList()) }
            val results = mutableListOf<AiProviderRunResult>()
            val liveQuote = _state.value.quotes[_state.value.selectedSymbol]
            val newsEvents = _state.value.calendarEvents
            val gemini = aiOrchestrator.analyzeWithGemini(mtf, quote = liveQuote, calendarEvents = newsEvents)
            results += gemini

            if (compareAll) {
                val configs = aiConfigs.value.filter { it.slot != AiProviderSlot.GEMINI && it.enabled }
                val keys = _state.value.sessionApiKeys
                configs.forEach { cfg ->
                    val key = keys[cfg.slot].orEmpty()
                    if (key.isNotBlank()) {
                        results += aiOrchestrator.analyzeWithTauric(cfg, key, mtf, quote = liveQuote, calendarEvents = newsEvents)
                    } else {
                        results += AiProviderRunResult(
                            slot = cfg.slot,
                            success = false,
                            error = "Session API key not entered for ${cfg.slot.displayName}."
                        )
                    }
                }
            }

            _state.update {
                it.copy(
                    aiRunning = false,
                    aiResults = results,
                    aiError = if (results.none { r -> r.success }) results.firstOrNull()?.error else null
                )
            }
        }
    }

    fun sendChatMessage(question: String) {
        val smc = _state.value.smcResult ?: return
        val trimmed = question.trim()
        if (trimmed.isEmpty() || _state.value.chatStreaming) return
        val now = System.currentTimeMillis()
        val userMsg = AiChatMessage("u_$now", fromUser = true, text = trimmed, timestampMs = now)
        val placeholderId = "m_$now"
        val modelMsg = AiChatMessage(placeholderId, fromUser = false, text = "Analyzing chart evidence...", timestampMs = now)
        val priorHistory = _state.value.chatMessages.map { it.fromUser to it.text }

        _state.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + modelMsg,
                chatStreaming = true
            )
        }

        viewModelScope.launch {
            val res = aiOrchestrator.askChartQuestion(
                question = trimmed,
                smcContext = smc,
                mtfContext = _state.value.mtfResult,
                history = priorHistory,
                quote = _state.value.quotes[_state.value.selectedSymbol],
                calendarEvents = _state.value.calendarEvents,
                onStreamChunk = { partial ->
                    _state.update { st ->
                        st.copy(chatMessages = st.chatMessages.map {
                            if (it.id == placeholderId) it.copy(text = partial) else it
                        })
                    }
                }
            )
            res.onFailure { err ->
                _state.update { st ->
                    st.copy(
                        chatMessages = st.chatMessages.map {
                            if (it.id == placeholderId) it.copy(text = "Error: ${err.localizedMessage ?: "Failed to query Gemini"}") else it
                        },
                        chatStreaming = false
                    )
                }
            }.onSuccess { finalText ->
                _state.update { st ->
                    st.copy(
                        chatMessages = st.chatMessages.map {
                            if (it.id == placeholderId) it.copy(text = finalText) else it
                        },
                        chatStreaming = false
                    )
                }
            }
        }
    }

    private fun evaluateLifecycles(quotes: Map<String, MarketQuote>) {
        if (!preferences.value.notificationsEnabled) return
        val watched = preferences.value.watchlistSymbols
        if (watched.isEmpty()) return

        _state.value.watchlistSignals.forEach { (sym, mtf) ->
            if (sym !in watched) return@forEach
            val plan = mtf.tradePlan ?: return@forEach
            val live = quotes[sym]?.price ?: return@forEach
            val milestone = TradeLifecycleEngine.evaluatePlanMilestone(plan, live) ?: return@forEach
            val fp = "${sym}_${plan.direction.name}_${FormatUtils.formatPrice(plan.entryMid, sym)}_${milestone.name}"
            if (notifiedMilestones.add(fp)) {
                if (notifiedMilestones.size > 200) notifiedMilestones.clear()
                _lifecycleEvents.tryEmit(LifecycleNotificationEvent(sym, milestone, live, plan))
            }
        }
    }

    fun fetchNews(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(newsLoading = true, newsError = null) }
            val res = marketService.fetchPublicMacroNews(forceRefresh)
            res.onSuccess { articles ->
                _state.update { it.copy(news = articles, newsLoading = false) }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        newsLoading = false,
                        newsError = "Public macro feed unreachable: ${err.localizedMessage ?: "offline"}"
                    )
                }
            }
        }
    }

    fun fetchEconomicCalendar(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(calendarLoading = true, calendarError = null) }
            val res = marketService.fetchEconomicCalendar(forceRefresh)
            res.onSuccess { events ->
                _state.update { it.copy(calendarEvents = events, calendarLoading = false) }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        calendarLoading = false,
                        calendarError = "Economic calendar unreachable: ${err.localizedMessage ?: "offline"}"
                    )
                }
            }
        }
    }

    fun updateOverlays(overlays: ChartOverlaySettings) {
        viewModelScope.launch { preferencesStore.updateOverlays(overlays) }
    }

    fun updateSmcConfig(extBars: Int, intBars: Int, method: BreakMethod) {
        lastSmcConfig = SmcConfig(
            externalLeftBars = extBars,
            externalRightBars = extBars,
            internalLeftBars = intBars,
            internalRightBars = intBars,
            breakMethod = method
        )
        viewModelScope.launch { preferencesStore.updateSmcConfig(extBars, intBars, method) }
        val candles = _state.value.candles
        if (candles.isNotEmpty()) {
            val smc = SmcEngine.analyze(_state.value.selectedSymbol, _state.value.selectedTimeframe.code, candles, lastSmcConfig)
            val chartPlan = MtfEngine.buildChartTradePlan(_state.value.selectedSymbol, smc, _state.value.quotes[_state.value.selectedSymbol])
            _state.update { it.copy(smcResult = smc, chartSignalPlan = chartPlan) }
        }
    }

    fun updateTimezone(tzId: String) {
        viewModelScope.launch { preferencesStore.setTimezone(tzId) }
    }

    fun updateRiskDefaults(balance: Double, riskPct: Double, minRr: Double) {
        viewModelScope.launch { preferencesStore.setRiskDefaults(balance, riskPct, minRr) }
        _state.update {
            it.copy(mtfConfig = it.mtfConfig.copy(minRiskReward = minRr.coerceIn(0.5, 20.0)))
        }
    }

    fun updateNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setNotificationsEnabled(enabled) }
    }

    fun saveTauricProvider(slot: AiProviderSlot, baseUrl: String, modelId: String, sessionKey: String, enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.saveTauricEndpoint(slot, baseUrl, modelId, enabled)
        }
        _state.update {
            it.copy(sessionApiKeys = it.sessionApiKeys + (slot to sessionKey.trim()))
        }
    }

    fun saveGuestDrawing(drawing: SavedDrawing) {
        viewModelScope.launch { preferencesStore.saveGuestDrawing(drawing) }
    }

    fun deleteGuestDrawing(drawingId: String) {
        viewModelScope.launch { preferencesStore.deleteGuestDrawing(drawingId) }
    }

    private fun syncOandaCredentialState() {
        val creds = marketService.oandaDirectClient.currentCredentials()
        val maskedAcct = creds?.accountId?.let { id ->
            if (id.length > 6) "••••${id.takeLast(4)}" else "••••"
        }.orEmpty()
        val maskedTok = creds?.apiToken?.let { FormatUtils.maskApiKey(it) }.orEmpty()
        _state.update {
            it.copy(
                oandaDirectConfigured = creds != null,
                oandaEnvironment = creds?.environment ?: "practice",
                oandaMaskedAccount = maskedAcct,
                oandaMaskedToken = maskedTok,
                backendConfigured = marketService.providerRouter.isOandaConfigured()
            )
        }
    }

    fun saveAndTestOandaCredentials(apiToken: String, accountId: String, environment: String) {
        val cleanTok = apiToken.trim()
        val cleanAcct = accountId.trim()
        val env = if (environment.equals("live", ignoreCase = true)) "live" else "practice"
        if (cleanTok.isEmpty() || cleanAcct.isEmpty()) {
            _state.update { it.copy(oandaError = "Enter both OANDA Account ID and API Token.", oandaStatusMessage = null) }
            return
        }
        val store = marketService.oandaCredentialStore
        if (store == null) {
            _state.update { it.copy(oandaError = "Secure device storage unavailable.", oandaStatusMessage = null) }
            return
        }
        _state.update { it.copy(oandaTesting = true, oandaError = null, oandaStatusMessage = "Testing OANDA connection…") }
        viewModelScope.launch {
            val testRes = marketService.oandaDirectClient.testConnection(cleanTok, cleanAcct, env)
            testRes.onSuccess { count ->
                val saved = store.save(cleanTok, cleanAcct, env)
                if (saved) {
                    syncOandaCredentialState()
                    _state.update {
                        it.copy(
                            oandaTesting = false,
                            oandaError = null,
                            oandaStatusMessage = "Connected to OANDA ($env) · $count instruments verified. Saved encrypted on this device."
                        )
                    }
                    refreshQuotes()
                    loadSelectedChart(force = true)
                } else {
                    _state.update {
                        it.copy(
                            oandaTesting = false,
                            oandaError = "Connected, but Android Keystore could not save encrypted credentials.",
                            oandaStatusMessage = null
                        )
                    }
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        oandaTesting = false,
                        oandaError = err.localizedMessage ?: "OANDA connection test failed.",
                        oandaStatusMessage = null
                    )
                }
            }
        }
    }

    fun clearOandaCredentials() {
        marketService.oandaCredentialStore?.clear()
        syncOandaCredentialState()
        _state.update {
            it.copy(
                oandaError = null,
                oandaStatusMessage = "OANDA credentials removed from this device. Using Deriv backup."
            )
        }
        refreshQuotes()
        loadSelectedChart(force = true)
    }

    override fun onCleared() {
        marketService.clientWsManager.dispose()
        super.onCleared()
    }
}
