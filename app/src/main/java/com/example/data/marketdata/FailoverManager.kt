package com.example.data.marketdata

/**
 * Per-instrument automatic failover manager.
 * Rules:
 * 1. Primary healthy -> use primary.
 * 2. Primary unhealthy & verified secondary exists -> switch THAT instrument to secondary (BACKUP_PROVIDER).
 * 3. Primary recovers -> require healthMonitor.recoverySuccessThreshold consecutive healthy checks before switching back.
 * 4. Deriv-specific instruments have secondary = NONE -> never route to OANDA.
 * 5. Both unavailable -> DISCONNECTED (never fabricate prices).
 */
class FailoverManager(
    private val healthMonitor: ProviderHealthMonitor = ProviderHealthMonitor()
) {
    private val activeProviderBySymbol = mutableMapOf<String, ProviderId>()
    private val transitions = mutableListOf<ProviderTransition>()
    private val maxTransitions = 200

    @Synchronized
    fun resolveRoute(
        route: InstrumentRoute,
        nowMs: Long = System.currentTimeMillis()
    ): RoutingDecision {
        val sym = route.standardSymbol
        val primarySnap = healthMonitor.snapshot(route.primaryProvider, sym, nowMs)
        val hasSecondary = route.hasVerifiedSecondary()
        val secondarySnap = if (hasSecondary) {
            healthMonitor.snapshot(route.secondaryProvider, sym, nowMs)
        } else null

        val prev = activeProviderBySymbol[sym]

        val (chosen, isBackup, status, reason) = when {
            primarySnap.healthy -> {
                val r = if (prev != null && prev != route.primaryProvider) {
                    "Primary ${route.primaryProvider.label} recovered & stabilized"
                } else {
                    "Primary ${route.primaryProvider.label} healthy"
                }
                Quad(route.primaryProvider, false, ConnectionStatus.LIVE, r)
            }
            hasSecondary && secondarySnap != null && secondarySnap.healthy -> {
                val r = primarySnap.lastError?.let {
                    "${route.primaryProvider.label} unavailable ($it) — switched to ${route.secondaryProvider.label} backup"
                } ?: "${route.primaryProvider.label} unavailable — using ${route.secondaryProvider.label} backup"
                Quad(route.secondaryProvider, true, ConnectionStatus.BACKUP_PROVIDER, r)
            }
            hasSecondary && secondarySnap != null && secondarySnap.status == ConnectionStatus.RECONNECTING -> {
                Quad(
                    route.secondaryProvider,
                    true,
                    ConnectionStatus.RECONNECTING,
                    "${route.primaryProvider.label} down; ${route.secondaryProvider.label} backup reconnecting"
                )
            }
            primarySnap.status == ConnectionStatus.RECONNECTING -> {
                Quad(
                    route.primaryProvider,
                    false,
                    ConnectionStatus.RECONNECTING,
                    "${route.primaryProvider.label} reconnecting"
                )
            }
            primarySnap.status == ConnectionStatus.DELAYED -> {
                Quad(
                    route.primaryProvider,
                    false,
                    ConnectionStatus.DELAYED,
                    "${route.primaryProvider.label} delayed / stale data"
                )
            }
            hasSecondary -> {
                Quad(
                    ProviderId.NONE,
                    false,
                    ConnectionStatus.DISCONNECTED,
                    "Both ${route.primaryProvider.label} and ${route.secondaryProvider.label} unavailable"
                )
            }
            else -> {
                Quad(
                    ProviderId.NONE,
                    false,
                    ConnectionStatus.DISCONNECTED,
                    "${route.primaryProvider.label} unavailable (no backup configured)"
                )
            }
        }

        if (prev != null && prev != chosen) {
            recordTransition(sym, prev, chosen, reason, nowMs)
        }
        activeProviderBySymbol[sym] = chosen

        val providerSymbol = if (chosen == ProviderId.NONE) null else route.mappingFor(chosen)?.providerSymbol
        return RoutingDecision(
            standardSymbol = sym,
            activeProvider = chosen,
            providerSymbol = providerSymbol,
            isBackup = isBackup,
            connectionStatus = status,
            reason = reason
        )
    }

    @Synchronized
    fun recordTransition(
        symbol: String,
        from: ProviderId,
        to: ProviderId,
        reason: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        if (from == to) return
        transitions += ProviderTransition(timestampMs, symbol, from, to, reason)
        if (transitions.size > maxTransitions) {
            transitions.removeAt(0)
        }
    }

    @Synchronized
    fun transitionsFor(symbol: String): List<ProviderTransition> =
        transitions.filter { it.symbol.equals(symbol, ignoreCase = true) }

    @Synchronized
    fun recentTransitions(limit: Int = 25): List<ProviderTransition> =
        transitions.takeLast(limit)

    @Synchronized
    fun activeProviderFor(symbol: String): ProviderId? =
        activeProviderBySymbol[SymbolMapping.canonicalSymbol(symbol)]

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
