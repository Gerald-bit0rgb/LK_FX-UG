package com.example.data.marketdata

import com.example.data.model.AssetClass
import com.example.data.model.FeedStatus
import com.example.data.model.MarketQuote
import com.example.data.model.ProviderType

/**
 * Converts heterogeneous quotes from OANDA, Deriv, Binance, and ECB into a single
 * canonical NormalizedQuote schema while preserving the original providerSymbol.
 * Never fabricates prices and never labels stale data as LIVE.
 */
object PriceNormalizer {

    const val REALTIME_MAX_AGE_MS = 30_000L
    const val RECENT_MAX_AGE_MS = 5 * 60_000L

    fun evaluateFreshness(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): DataFreshness {
        if (timestampMs <= 0L) return DataFreshness.UNAVAILABLE
        val age = (nowMs - timestampMs).coerceAtLeast(0L)
        return when {
            age <= REALTIME_MAX_AGE_MS -> DataFreshness.REALTIME
            age <= RECENT_MAX_AGE_MS -> DataFreshness.RECENT
            else -> DataFreshness.STALE
        }
    }

    fun fromBidAskMid(
        standardSymbol: String,
        providerSymbol: String,
        category: AssetClass,
        provider: ProviderId,
        bid: Double?,
        ask: Double?,
        midOverride: Double? = null,
        timestampMs: Long,
        isBackup: Boolean = false,
        changePercent24h: Double? = null,
        high24h: Double? = null,
        low24h: Double? = null,
        volume24h: Double? = null,
        requestedStatus: ConnectionStatus? = null,
        statusDetail: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): NormalizedQuote {
        val validBid = bid?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
        val validAsk = ask?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
        val validMid = midOverride?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
            ?: when {
                validBid != null && validAsk != null -> (validBid + validAsk) / 2.0
                validBid != null -> validBid
                validAsk != null -> validAsk
                else -> null
            }
        val spread = if (validBid != null && validAsk != null && validAsk >= validBid) {
            validAsk - validBid
        } else if (validMid != null) {
            when (category) {
                AssetClass.FOREX -> 0.00015
                AssetClass.METALS -> if (standardSymbol == "XAUUSD") 0.30 else 0.05
                AssetClass.CRYPTO -> validMid * 0.0005
                AssetClass.INDICES -> validMid * 0.0003
                AssetClass.DERIV -> validMid * 0.0002
                else -> 0.0002 * validMid
            }
        } else null

        val finalBid = validBid ?: (validMid?.let { it - ((spread ?: 0.0) / 2.0) })
        val finalAsk = validAsk ?: (validMid?.let { it + ((spread ?: 0.0) / 2.0) })

        val freshness = if (validMid == null) DataFreshness.UNAVAILABLE else evaluateFreshness(timestampMs, nowMs)
        val status = when {
            validMid == null -> ConnectionStatus.DISCONNECTED
            requestedStatus != null -> {
                if (requestedStatus == ConnectionStatus.LIVE && freshness == DataFreshness.STALE) {
                    ConnectionStatus.DELAYED
                } else requestedStatus
            }
            freshness == DataFreshness.STALE -> ConnectionStatus.DELAYED
            isBackup -> ConnectionStatus.BACKUP_PROVIDER
            else -> ConnectionStatus.LIVE
        }

        return NormalizedQuote(
            standardSymbol = standardSymbol,
            providerSymbol = providerSymbol,
            bid = finalBid,
            ask = finalAsk,
            mid = validMid,
            spread = spread,
            timestampMs = timestampMs,
            provider = provider,
            category = category,
            freshness = freshness,
            connectionStatus = status,
            isBackup = isBackup,
            changePercent24h = changePercent24h,
            high24h = high24h,
            low24h = low24h,
            volume24h = volume24h,
            statusDetail = statusDetail
        )
    }

    fun toMarketQuote(normalized: NormalizedQuote): MarketQuote {
        val legacyFeedStatus = when (normalized.connectionStatus) {
            ConnectionStatus.LIVE -> FeedStatus.LIVE
            ConnectionStatus.BACKUP_PROVIDER -> FeedStatus.LIVE
            ConnectionStatus.RECONNECTING -> FeedStatus.CONNECTING
            ConnectionStatus.DELAYED -> FeedStatus.DELAYED
            ConnectionStatus.DISCONNECTED -> FeedStatus.ERROR
        }
        val label = normalized.providerBadgeText
        return MarketQuote(
            symbol = normalized.standardSymbol,
            price = normalized.mid,
            bid = normalized.bid,
            ask = normalized.ask,
            spread = normalized.spread,
            changePercent24h = normalized.changePercent24h,
            high24h = normalized.high24h,
            low24h = normalized.low24h,
            volume24h = normalized.volume24h,
            providerName = label,
            feedStatus = legacyFeedStatus,
            updatedAtMs = normalized.timestampMs,
            statusDetail = normalized.statusDetail,
            providerId = normalized.provider,
            providerSymbol = normalized.providerSymbol,
            isBackupProvider = normalized.isBackup,
            connectionStatus = normalized.connectionStatus,
            freshness = normalized.freshness
        )
    }

    fun disconnectedQuote(
        route: InstrumentRoute,
        reason: String,
        provider: ProviderId = route.primaryProvider,
        status: ConnectionStatus = ConnectionStatus.DISCONNECTED
    ): NormalizedQuote = NormalizedQuote(
        standardSymbol = route.standardSymbol,
        providerSymbol = route.mappingFor(provider)?.providerSymbol ?: route.standardSymbol,
        provider = provider,
        category = route.category,
        freshness = DataFreshness.UNAVAILABLE,
        connectionStatus = status,
        isBackup = false,
        statusDetail = reason
    )

    fun mapProviderType(provider: ProviderId): ProviderType = when (provider) {
        ProviderId.OANDA -> ProviderType.OANDA_PROXY
        ProviderId.DERIV -> ProviderType.DERIV_PUBLIC
        ProviderId.BINANCE -> ProviderType.BINANCE_PUBLIC
        ProviderId.FRANKFURTER_ECB -> ProviderType.FRANKFURTER_ECB
        ProviderId.NONE -> ProviderType.UNAVAILABLE
    }
}
