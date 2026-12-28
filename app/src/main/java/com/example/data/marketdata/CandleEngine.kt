package com.example.data.marketdata

import com.example.data.model.Candle
import com.example.data.model.Timeframe
import java.util.concurrent.ConcurrentHashMap

/**
 * Normalizes OHLC candles across OANDA (M1..MN1 using D/W/M) and Deriv (M1..D1),
 * enforcing strict single-provider continuity and recording provider transitions
 * so candles from different providers are NEVER silently merged.
 */
object CandleEngine {

    fun oandaGranularity(timeframe: Timeframe): String = timeframe.oandaGranularity

    fun derivGranularitySec(timeframe: Timeframe): Int? = timeframe.derivGranularity

    fun supports(provider: ProviderId, timeframe: Timeframe): Boolean = when (provider) {
        ProviderId.OANDA -> true // OANDA v20 supports M1, M5, M15, M30, H1, H4, D, W, M
        ProviderId.DERIV -> timeframe.derivGranularity != null // Deriv supports M1..D1
        ProviderId.BINANCE -> timeframe != Timeframe.MN1 || true // Binance supports 1M too
        ProviderId.FRANKFURTER_ECB -> timeframe in setOf(Timeframe.D1, Timeframe.W1)
        ProviderId.NONE -> false
    }

    fun normalizeAndValidate(candles: List<Candle>): List<Candle> =
        candles
            .filter { it.openTimeMs > 0L && it.open > 0.0 && it.close > 0.0 && it.high >= it.low }
            .distinctBy { it.openTimeMs }
            .sortedBy { it.openTimeMs }
}

/**
 * Bounded in-memory historical candle cache keyed strictly by (symbol, timeframe, provider)
 * to prevent silently splicing candles from different providers and to respect provider
 * licensing (no permanent redistribution storage).
 */
class HistoricalDataManager(
    private val defaultTtlMs: Long = 20_000L,
    private val maxEntries: Int = 120
) {
    private data class CacheKey(val symbol: String, val timeframe: Timeframe, val provider: ProviderId)

    private val cache = ConcurrentHashMap<CacheKey, HistoricalCandleSeries>()
    private val lastProviderBySeries = ConcurrentHashMap<Pair<String, Timeframe>, ProviderId>()
    private val seriesTransitions = ConcurrentHashMap<Pair<String, Timeframe>, MutableList<ProviderTransition>>()

    fun getIfFresh(
        symbol: String,
        timeframe: Timeframe,
        provider: ProviderId,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = defaultTtlMs
    ): HistoricalCandleSeries? {
        val sym = SymbolMapping.canonicalSymbol(symbol)
        val existing = cache[CacheKey(sym, timeframe, provider)] ?: return null
        return if ((nowMs - existing.fetchedAtMs) < ttlMs) existing else null
    }

    fun getLastKnown(
        symbol: String,
        timeframe: Timeframe,
        provider: ProviderId
    ): HistoricalCandleSeries? = cache[CacheKey(SymbolMapping.canonicalSymbol(symbol), timeframe, provider)]

    fun put(
        symbol: String,
        timeframe: Timeframe,
        provider: ProviderId,
        providerSymbol: String,
        isBackup: Boolean,
        candles: List<Candle>,
        nowMs: Long = System.currentTimeMillis()
    ): HistoricalCandleSeries {
        val sym = SymbolMapping.canonicalSymbol(symbol)
        val clean = CandleEngine.normalizeAndValidate(candles)
        val seriesKey = sym to timeframe
        val prevProvider = lastProviderBySeries.put(seriesKey, provider)
        val list = seriesTransitions.getOrPut(seriesKey) { mutableListOf() }
        if (prevProvider != null && prevProvider != provider) {
            list += ProviderTransition(
                timestampMs = nowMs,
                symbol = sym,
                fromProvider = prevProvider,
                toProvider = provider,
                reason = "Historical candle series switched from ${prevProvider.label} to ${provider.label} (not merged)"
            )
            if (list.size > 20) list.removeAt(0)
        }
        val series = HistoricalCandleSeries(
            standardSymbol = sym,
            providerSymbol = providerSymbol,
            timeframe = timeframe,
            provider = provider,
            isBackup = isBackup,
            fetchedAtMs = nowMs,
            candles = clean,
            transitions = list.toList()
        )
        if (cache.size >= maxEntries) {
            val oldest = cache.entries.minByOrNull { it.value.fetchedAtMs }
            if (oldest != null) cache.remove(oldest.key)
        }
        cache[CacheKey(sym, timeframe, provider)] = series
        return series
    }

    fun transitionsFor(symbol: String, timeframe: Timeframe): List<ProviderTransition> =
        seriesTransitions[SymbolMapping.canonicalSymbol(symbol) to timeframe].orEmpty()
}
