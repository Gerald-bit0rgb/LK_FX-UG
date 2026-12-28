package com.example.data.marketdata

import kotlin.math.min
import kotlin.math.pow

/**
 * Independent per-(provider, symbol) health monitor with configurable failure threshold,
 * stability recovery count, and exponential backoff timing.
 */
data class HealthConfig(
    val failureThreshold: Int = 2,
    val recoverySuccessThreshold: Int = 3,
    val staleThresholdMs: Long = 30_000L,
    val baseBackoffMs: Long = 2_000L,
    val maxBackoffMs: Long = 60_000L
)

class ProviderHealthMonitor(
    val config: HealthConfig = HealthConfig()
) {
    private data class MutableHealth(
        var healthy: Boolean = false,
        var hasEverSucceeded: Boolean = false,
        var consecutiveFailures: Int = 0,
        var consecutiveHealthy: Int = 0,
        var lastSuccessMs: Long = 0L,
        var lastFailureMs: Long = 0L,
        var nextRetryAtMs: Long = 0L,
        var lastError: String? = null
    )

    private val entries = mutableMapOf<Pair<ProviderId, String>, MutableHealth>()

    @Synchronized
    fun recordSuccess(provider: ProviderId, symbol: String, nowMs: Long = System.currentTimeMillis()) {
        val key = provider to SymbolMapping.canonicalSymbol(symbol)
        val state = entries.getOrPut(key) { MutableHealth() }
        state.hasEverSucceeded = true
        state.consecutiveFailures = 0
        state.consecutiveHealthy += 1
        state.lastSuccessMs = nowMs
        state.nextRetryAtMs = 0L
        state.lastError = null
        // Become healthy after meeting recovery stability threshold (or first ever success if not previously failed)
        if (!state.healthy) {
            if (state.lastFailureMs == 0L || state.consecutiveHealthy >= config.recoverySuccessThreshold) {
                state.healthy = true
            }
        }
    }

    @Synchronized
    fun recordFailure(
        provider: ProviderId,
        symbol: String,
        error: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val key = provider to SymbolMapping.canonicalSymbol(symbol)
        val state = entries.getOrPut(key) { MutableHealth() }
        state.consecutiveFailures += 1
        state.consecutiveHealthy = 0
        state.lastFailureMs = nowMs
        state.lastError = error.take(140)
        val exp = (state.consecutiveFailures - 1).coerceAtLeast(0).toDouble()
        val backoff = min(config.maxBackoffMs.toDouble(), config.baseBackoffMs * 2.0.pow(exp)).toLong()
        state.nextRetryAtMs = nowMs + backoff
        if (state.consecutiveFailures >= config.failureThreshold) {
            state.healthy = false
        }
    }

    @Synchronized
    fun isReadyToRetry(provider: ProviderId, symbol: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val state = entries[provider to SymbolMapping.canonicalSymbol(symbol)] ?: return true
        return nowMs >= state.nextRetryAtMs
    }

    @Synchronized
    fun snapshot(
        provider: ProviderId,
        symbol: String,
        nowMs: Long = System.currentTimeMillis()
    ): ProviderHealthSnapshot {
        val sym = SymbolMapping.canonicalSymbol(symbol)
        val state = entries[provider to sym]
        if (state == null) {
            return ProviderHealthSnapshot(
                provider = provider,
                symbol = sym,
                healthy = false,
                status = ConnectionStatus.DISCONNECTED,
                consecutiveFailures = 0,
                consecutiveHealthy = 0,
                lastSuccessMs = 0L,
                lastFailureMs = 0L,
                nextRetryAtMs = 0L,
                lastError = null
            )
        }
        val ageMs = if (state.lastSuccessMs > 0L) nowMs - state.lastSuccessMs else Long.MAX_VALUE
        val stale = state.lastSuccessMs > 0L && ageMs > config.staleThresholdMs
        val effectiveHealthy = state.healthy && !stale
        val status = when {
            effectiveHealthy -> ConnectionStatus.LIVE
            state.hasEverSucceeded && state.consecutiveFailures > 0 && state.consecutiveFailures < config.failureThreshold -> ConnectionStatus.RECONNECTING
            state.consecutiveHealthy in 1 until config.recoverySuccessThreshold && state.lastFailureMs > 0L -> ConnectionStatus.RECONNECTING
            stale && state.hasEverSucceeded -> ConnectionStatus.DELAYED
            else -> ConnectionStatus.DISCONNECTED
        }
        return ProviderHealthSnapshot(
            provider = provider,
            symbol = sym,
            healthy = effectiveHealthy,
            status = status,
            consecutiveFailures = state.consecutiveFailures,
            consecutiveHealthy = state.consecutiveHealthy,
            lastSuccessMs = state.lastSuccessMs,
            lastFailureMs = state.lastFailureMs,
            nextRetryAtMs = state.nextRetryAtMs,
            lastError = state.lastError
        )
    }

    @Synchronized
    fun snapshotAll(nowMs: Long = System.currentTimeMillis()): List<ProviderHealthSnapshot> =
        entries.keys.map { (p, s) -> snapshot(p, s, nowMs) }
}
