package com.example.data.marketdata

import com.example.data.model.AssetClass
import com.example.data.model.Timeframe

/**
 * Canonical market-data provider identifiers used across routing, normalization,
 * health monitoring, failover, and UI badges.
 */
enum class ProviderId(val label: String) {
    OANDA("OANDA"),
    DERIV("DERIV"),
    BINANCE("BINANCE"),
    FRANKFURTER_ECB("ECB REF"),
    NONE("NONE")
}

/**
 * Explicit connection health states surfaced to traders in the UI.
 * Never labels stale or fallback quotes as primary LIVE.
 */
enum class ConnectionStatus(val badgeLabel: String) {
    LIVE("LIVE"),
    RECONNECTING("RECONNECTING"),
    BACKUP_PROVIDER("BACKUP PROVIDER"),
    DELAYED("DELAYED"),
    DISCONNECTED("DISCONNECTED")
}

enum class DataFreshness(val label: String) {
    REALTIME("Realtime"),
    RECENT("Recent"),
    STALE("Stale"),
    UNAVAILABLE("Unavailable")
}

/**
 * Verified per-provider symbol mapping for a single standard instrument.
 * Preserves the exact original provider symbol for diagnostics/debugging.
 */
data class ProviderSymbolMapping(
    val provider: ProviderId,
    val providerSymbol: String,
    val verifiedEquivalent: Boolean,
    val pricingNote: String? = null
)

/**
 * Configurable routing entry defining primary and optional secondary providers
 * individually per instrument.
 */
data class InstrumentRoute(
    val standardSymbol: String,
    val displayName: String,
    val category: AssetClass,
    val primaryProvider: ProviderId,
    val secondaryProvider: ProviderId = ProviderId.NONE,
    val mappings: Map<ProviderId, ProviderSymbolMapping> = emptyMap()
) {
    fun mappingFor(provider: ProviderId): ProviderSymbolMapping? = mappings[provider]

    fun hasVerifiedSecondary(): Boolean {
        if (secondaryProvider == ProviderId.NONE) return false
        return mappings[secondaryProvider]?.verifiedEquivalent == true
    }
}

/**
 * Normalized quote format across OANDA, Deriv, Binance, and ECB reference feeds.
 * Guarantees a common shape regardless of provider payload quirks.
 */
data class NormalizedQuote(
    val standardSymbol: String,
    val providerSymbol: String,
    val bid: Double? = null,
    val ask: Double? = null,
    val mid: Double? = null,
    val spread: Double? = null,
    val timestampMs: Long = 0L,
    val provider: ProviderId,
    val category: AssetClass,
    val freshness: DataFreshness,
    val connectionStatus: ConnectionStatus,
    val isBackup: Boolean = false,
    val changePercent24h: Double? = null,
    val high24h: Double? = null,
    val low24h: Double? = null,
    val volume24h: Double? = null,
    val statusDetail: String? = null
) {
    val providerBadgeText: String
        get() = when {
            provider == ProviderId.NONE -> "DISCONNECTED"
            (provider == ProviderId.DERIV || provider == ProviderId.BINANCE) &&
                (connectionStatus == ConnectionStatus.LIVE || connectionStatus == ConnectionStatus.BACKUP_PROVIDER) ->
                "${provider.label} LIVE"
            isBackup && connectionStatus == ConnectionStatus.BACKUP_PROVIDER -> "${provider.label} LIVE"
            else -> provider.label
        }

    val headerLabel: String
        get() = "$standardSymbol — $providerBadgeText"
}

/**
 * Records a provider transition when historical candles or live quotes switch source
 * so candles from different providers are never silently merged.
 */
data class ProviderTransition(
    val timestampMs: Long,
    val symbol: String,
    val fromProvider: ProviderId,
    val toProvider: ProviderId,
    val reason: String
)

/**
 * Single-provider OHLC candle series with explicit source metadata.
 */
data class HistoricalCandleSeries(
    val standardSymbol: String,
    val providerSymbol: String,
    val timeframe: Timeframe,
    val provider: ProviderId,
    val isBackup: Boolean,
    val fetchedAtMs: Long,
    val candles: List<com.example.data.model.Candle>,
    val transitions: List<ProviderTransition> = emptyList()
)

data class ProviderHealthSnapshot(
    val provider: ProviderId,
    val symbol: String,
    val healthy: Boolean,
    val status: ConnectionStatus,
    val consecutiveFailures: Int,
    val consecutiveHealthy: Int,
    val lastSuccessMs: Long,
    val lastFailureMs: Long,
    val nextRetryAtMs: Long,
    val lastError: String?
)

data class RoutingDecision(
    val standardSymbol: String,
    val activeProvider: ProviderId,
    val providerSymbol: String?,
    val isBackup: Boolean,
    val connectionStatus: ConnectionStatus,
    val reason: String
)
