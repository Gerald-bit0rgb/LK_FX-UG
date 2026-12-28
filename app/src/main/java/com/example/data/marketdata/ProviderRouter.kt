package com.example.data.marketdata

import com.example.data.model.Candle
import com.example.data.model.FeedStatus
import com.example.data.model.Instrument
import com.example.data.model.MarketQuote
import com.example.data.model.SupportedInstruments
import com.example.data.model.Timeframe
import com.example.data.network.DerivMarketClient
import kotlinx.coroutines.flow.Flow

/**
 * Coordinates per-instrument routing, health monitoring, automatic failover,
 * historical candle provenance, and live quote normalization.
 *
 * Priority rules:
 * - Forex, Metals (XAUUSD/XAGUSD), Indices (NAS100/US30):
 *     Primary = OANDA (via server proxy) | Secondary = DERIV (verified equivalent)
 * - Deriv Synthetic Indices:
 *     Primary = DERIV | Secondary = NONE (never routed to OANDA)
 * - Crypto / PAXGUSDT:
 *     Handled directly by Binance Public Spot in MarketDataService
 */
class ProviderRouter(
    val proxyClient: OandaProxyClient,
    val derivClient: DerivMarketClient,
    val directClient: OandaDirectClient? = null,
    val healthMonitor: ProviderHealthMonitor = ProviderHealthMonitor(),
    val failoverManager: FailoverManager = FailoverManager(healthMonitor),
    val historicalManager: HistoricalDataManager = HistoricalDataManager()
) {
    fun isOandaConfigured(): Boolean =
        directClient?.isConfigured() == true || proxyClient.isConfigured()

    /**
     * Fetches quotes for all OANDA-primary and Deriv-primary instruments,
     * applying independent per-instrument failover and honest connection badges.
     */
    suspend fun fetchRoutedQuotes(
        instruments: List<Instrument>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, MarketQuote> {
        val result = mutableMapOf<String, MarketQuote>()
        val oandaEligible = instruments.filter {
            InstrumentRegistry.routeFor(it.symbol)?.primaryProvider == ProviderId.OANDA
        }
        val derivOnly = instruments.filter {
            InstrumentRegistry.routeFor(it.symbol)?.primaryProvider == ProviderId.DERIV
        }

        // 1. Try OANDA Direct (on-device encrypted token, $0 no server) first, else optional backend proxy
        val useDirect = oandaEligible.isNotEmpty() && directClient?.isConfigured() == true
        val oandaSourceLabel = if (useDirect) "OANDA Direct" else "OANDA backend"
        val proxyQuotes: Map<String, NormalizedQuote> = when {
            useDirect -> {
                val res = directClient!!.fetchQuotes(oandaEligible)
                res.getOrElse { err ->
                    val msg = err.localizedMessage ?: "OANDA direct unreachable"
                    oandaEligible.forEach { inst ->
                        healthMonitor.recordFailure(ProviderId.OANDA, inst.symbol, msg, nowMs)
                    }
                    emptyMap()
                }
            }
            oandaEligible.isNotEmpty() && proxyClient.isConfigured() -> {
                val res = proxyClient.fetchQuotes(oandaEligible.map { it.symbol })
                res.getOrElse { err ->
                    val msg = err.localizedMessage ?: "OANDA backend unreachable"
                    oandaEligible.forEach { inst ->
                        healthMonitor.recordFailure(ProviderId.OANDA, inst.symbol, msg, nowMs)
                    }
                    emptyMap()
                }
            }
            else -> {
                val msg = "Add OANDA token in Settings (no server needed)"
                oandaEligible.forEach { inst ->
                    healthMonitor.recordFailure(ProviderId.OANDA, inst.symbol, msg, nowMs)
                }
                emptyMap()
            }
        }

        // Process healthy OANDA quotes returned by direct client or backend (backend may also report DERIV backup!)
        val needDirectDerivBackup = mutableListOf<Instrument>()
        for (inst in oandaEligible) {
            val route = InstrumentRegistry.routeFor(inst.symbol) ?: continue
            val pq = proxyQuotes[inst.symbol]
            if (pq != null && pq.mid != null) {
                healthMonitor.recordSuccess(pq.provider, inst.symbol, nowMs)
                if (pq.provider == ProviderId.OANDA && !pq.isBackup) {
                    val prev = failoverManager.activeProviderFor(inst.symbol)
                    if (prev != null && prev != ProviderId.OANDA) {
                        failoverManager.recordTransition(
                            inst.symbol, prev, ProviderId.OANDA,
                            "OANDA primary recovered via $oandaSourceLabel", nowMs
                        )
                    }
                    result[inst.symbol] = PriceNormalizer.toMarketQuote(pq)
                } else {
                    healthMonitor.recordFailure(ProviderId.OANDA, inst.symbol, pq.statusDetail ?: "OANDA unavailable", nowMs)
                    val decision = failoverManager.resolveRoute(route, nowMs)
                    val corrected = pq.copy(
                        isBackup = true,
                        connectionStatus = if (pq.freshness == DataFreshness.STALE) ConnectionStatus.DELAYED else ConnectionStatus.BACKUP_PROVIDER,
                        statusDetail = pq.statusDetail ?: decision.reason
                    )
                    result[inst.symbol] = PriceNormalizer.toMarketQuote(corrected)
                }
            } else {
                healthMonitor.recordFailure(
                    ProviderId.OANDA,
                    inst.symbol,
                    if (isOandaConfigured()) "No quote from $oandaSourceLabel" else "OANDA key not set",
                    nowMs
                )
                if (route.hasVerifiedSecondary() && route.secondaryProvider == ProviderId.DERIV) {
                    needDirectDerivBackup += inst
                } else {
                    result[inst.symbol] = PriceNormalizer.toMarketQuote(
                        PriceNormalizer.disconnectedQuote(route, "OANDA unavailable (no backup)")
                    )
                }
            }
        }

        // 2. Fetch Deriv primary synthetics + any OANDA-eligible instruments needing Deriv backup
        val derivBatch = (derivOnly + needDirectDerivBackup).distinctBy { it.symbol }
        if (derivBatch.isNotEmpty()) {
            val backupSymbols = needDirectDerivBackup.map { it.symbol }.toSet()
            val mappedForDeriv = derivBatch.mapNotNull { inst ->
                val derivSym = SymbolMapping.providerSymbol(inst.symbol, ProviderId.DERIV) ?: return@mapNotNull null
                inst.copy(providerSymbol = derivSym)
            }
            val derivRaw = derivClient.fetchQuotes(mappedForDeriv)

            for (inst in derivBatch) {
                val route = InstrumentRegistry.routeFor(inst.symbol) ?: continue
                val isBackup = inst.symbol in backupSymbols
                val derivSym = SymbolMapping.providerSymbol(inst.symbol, ProviderId.DERIV) ?: inst.providerSymbol
                val q = derivRaw[inst.symbol]

                if (q?.price != null && q.feedStatus != FeedStatus.ERROR) {
                    healthMonitor.recordSuccess(ProviderId.DERIV, inst.symbol, nowMs)
                    val decision = failoverManager.resolveRoute(route, nowMs)
                    val detail = if (isBackup) {
                        val baseNote = if (isOandaConfigured()) {
                            "OANDA unavailable — DERIV BACKUP ($derivSym)"
                        } else {
                            "DERIV BACKUP ($derivSym) · Add OANDA token in Settings"
                        }
                        if (q.feedStatus == FeedStatus.DELAYED) "$baseNote · Last close" else baseNote
                    } else {
                        q.statusDetail ?: "Deriv synthetic ($derivSym)"
                    }
                    val connStatus = when {
                        q.feedStatus == FeedStatus.DELAYED -> ConnectionStatus.DELAYED
                        isBackup -> ConnectionStatus.BACKUP_PROVIDER
                        else -> if (decision.connectionStatus == ConnectionStatus.LIVE) ConnectionStatus.LIVE else ConnectionStatus.LIVE
                    }
                    val normalized = PriceNormalizer.fromBidAskMid(
                        standardSymbol = inst.symbol,
                        providerSymbol = derivSym,
                        category = inst.assetClass,
                        provider = ProviderId.DERIV,
                        bid = q.bid,
                        ask = q.ask,
                        midOverride = q.price,
                        timestampMs = if (q.updatedAtMs > 0L) q.updatedAtMs else nowMs,
                        isBackup = isBackup,
                        changePercent24h = q.changePercent24h,
                        high24h = q.high24h,
                        low24h = q.low24h,
                        volume24h = q.volume24h,
                        requestedStatus = connStatus,
                        statusDetail = detail,
                        nowMs = nowMs
                    )
                    result[inst.symbol] = PriceNormalizer.toMarketQuote(normalized)
                } else {
                    val errText = q?.statusDetail ?: "Deriv WebSocket unavailable"
                    healthMonitor.recordFailure(ProviderId.DERIV, inst.symbol, errText, nowMs)
                    val decision = failoverManager.resolveRoute(route, nowMs)
                    val reason = if (isBackup) {
                        "OANDA & DERIV unavailable ($errText)"
                    } else {
                        "DERIV unavailable ($errText)"
                    }
                    result[inst.symbol] = PriceNormalizer.toMarketQuote(
                        PriceNormalizer.disconnectedQuote(
                            route = route,
                            reason = reason,
                            provider = if (isBackup) ProviderId.NONE else ProviderId.DERIV,
                            status = decision.connectionStatus
                        )
                    )
                }
            }
        }

        return result
    }

    /**
     * Fetches historical OHLC candles strictly from a single provider with explicit
     * provenance metadata. Never silently splices candles across providers.
     */
    suspend fun fetchRoutedCandles(
        instrument: Instrument,
        timeframe: Timeframe,
        limit: Int = 180,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Result<HistoricalCandleSeries> {
        val route = InstrumentRegistry.routeFor(instrument.symbol)
            ?: return Result.failure(IllegalStateException("Unregistered symbol: ${instrument.symbol}"))

        // Try OANDA primary via on-device direct credentials first (no server needed), then optional backend proxy
        if (route.primaryProvider == ProviderId.OANDA && isOandaConfigured()) {
            if (!forceRefresh) {
                historicalManager.getIfFresh(route.standardSymbol, timeframe, ProviderId.OANDA, nowMs)?.let {
                    return Result.success(it)
                }
            }
            val oandaRes = if (directClient?.isConfigured() == true) {
                directClient.fetchCandles(instrument, timeframe, limit)
            } else {
                proxyClient.fetchCandles(route.standardSymbol, timeframe, limit)
            }
            if (oandaRes.isSuccess) {
                val series = oandaRes.getOrThrow()
                healthMonitor.recordSuccess(series.provider, route.standardSymbol, nowMs)
                val stored = historicalManager.put(
                    symbol = route.standardSymbol,
                    timeframe = timeframe,
                    provider = series.provider,
                    providerSymbol = series.providerSymbol,
                    isBackup = series.isBackup,
                    candles = series.candles,
                    nowMs = nowMs
                )
                return Result.success(stored)
            } else {
                healthMonitor.recordFailure(
                    ProviderId.OANDA,
                    route.standardSymbol,
                    oandaRes.exceptionOrNull()?.message ?: "OANDA candle fetch failed",
                    nowMs
                )
            }
        }

        // Deriv direct path: primary for Deriv synthetics, verified backup for OANDA instruments
        val isDerivPrimary = route.primaryProvider == ProviderId.DERIV
        val canUseDeriv = isDerivPrimary || (route.hasVerifiedSecondary() && route.secondaryProvider == ProviderId.DERIV)
        if (!canUseDeriv) {
            return Result.failure(
                IllegalStateException("OANDA backend proxy required for ${route.standardSymbol} ${timeframe.code} (no backup provider).")
            )
        }

        if (!CandleEngine.supports(ProviderId.DERIV, timeframe)) {
            return Result.failure(
                IllegalStateException(
                    "${timeframe.code} candles require OANDA backend proxy (Deriv WS supports M1–D1)."
                )
            )
        }

        val derivSym = SymbolMapping.providerSymbol(route.standardSymbol, ProviderId.DERIV)
            ?: return Result.failure(IllegalStateException("No verified Deriv mapping for ${route.standardSymbol}."))

        if (!forceRefresh) {
            historicalManager.getIfFresh(route.standardSymbol, timeframe, ProviderId.DERIV, nowMs)?.let {
                return Result.success(it)
            }
        }

        val derivInst = instrument.copy(providerSymbol = derivSym)
        val res = derivClient.fetchCandles(derivInst, timeframe, limit)
        return if (res.isSuccess) {
            healthMonitor.recordSuccess(ProviderId.DERIV, route.standardSymbol, nowMs)
            val stored = historicalManager.put(
                symbol = route.standardSymbol,
                timeframe = timeframe,
                provider = ProviderId.DERIV,
                providerSymbol = derivSym,
                isBackup = !isDerivPrimary,
                candles = res.getOrThrow(),
                nowMs = nowMs
            )
            Result.success(stored)
        } else {
            val err = res.exceptionOrNull()?.message ?: "Deriv candle stream unavailable"
            healthMonitor.recordFailure(ProviderId.DERIV, route.standardSymbol, err, nowMs)
            val stale = historicalManager.getLastKnown(route.standardSymbol, timeframe, ProviderId.DERIV)
            if (stale != null) {
                Result.success(stale)
            } else {
                Result.failure(
                    IllegalStateException(
                        if (isDerivPrimary) err else "OANDA unavailable & Deriv backup failed for ${route.standardSymbol}: $err"
                    )
                )
            }
        }
    }

    /**
     * Streams live candles from Deriv WS using the verified Deriv providerSymbol.
     * For OANDA-primary instruments when backend proxy WS is active, ClientWsManager
     * delivers live ticks while Deriv WS acts as backup candle stream.
     */
    fun streamBackupOrPrimaryDerivCandle(instrument: Instrument, timeframe: Timeframe): Flow<Candle> {
        val derivSym = SymbolMapping.providerSymbol(instrument.symbol, ProviderId.DERIV) ?: instrument.providerSymbol
        return derivClient.streamLiveCandle(instrument.copy(providerSymbol = derivSym), timeframe)
    }

    fun providerSummary(): List<Pair<ProviderId, ConnectionStatus>> {
        val oandaSnaps = healthMonitor.snapshotAll().filter { it.provider == ProviderId.OANDA }
        val derivSnaps = healthMonitor.snapshotAll().filter { it.provider == ProviderId.DERIV }

        val oandaStatus = when {
            !isOandaConfigured() -> ConnectionStatus.DISCONNECTED
            oandaSnaps.any { it.healthy } -> ConnectionStatus.LIVE
            oandaSnaps.any { it.status == ConnectionStatus.RECONNECTING } -> ConnectionStatus.RECONNECTING
            oandaSnaps.any { it.status == ConnectionStatus.DELAYED } -> ConnectionStatus.DELAYED
            else -> ConnectionStatus.DISCONNECTED
        }
        val derivStatus = when {
            derivSnaps.any { it.healthy } -> ConnectionStatus.LIVE
            derivSnaps.any { it.status == ConnectionStatus.RECONNECTING } -> ConnectionStatus.RECONNECTING
            derivSnaps.any { it.status == ConnectionStatus.DELAYED } -> ConnectionStatus.DELAYED
            else -> ConnectionStatus.DISCONNECTED
        }
        return listOf(ProviderId.OANDA to oandaStatus, ProviderId.DERIV to derivStatus)
    }

    fun routeForSymbol(symbol: String): InstrumentRoute? = InstrumentRegistry.routeFor(symbol)
    fun allInstruments(): List<Instrument> = SupportedInstruments.list
}
