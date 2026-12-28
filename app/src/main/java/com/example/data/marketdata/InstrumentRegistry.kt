package com.example.data.marketdata

import com.example.data.model.AssetClass
import com.example.data.model.Instrument
import com.example.data.model.SupportedInstruments

/**
 * Configurable per-instrument routing table enforcing strict provider priorities:
 * - Forex -> Primary: OANDA, Secondary: DERIV (verified equivalent)
 * - Supported Market Indices -> Primary: OANDA, Secondary: DERIV (verified equivalent)
 * - Spot Metals (XAUUSD, XAGUSD) -> Primary: OANDA, Secondary: DERIV (verified equivalent)
 * - Deriv Synthetic Indices & Deriv-specific instruments -> Primary: DERIV, Secondary: NONE
 * - Crypto Spot / Tokenized Gold (PAXGUSDT) -> Primary: BINANCE, Secondary: NONE
 */
object InstrumentRegistry {

    private val routesBySymbol: Map<String, InstrumentRoute> by lazy {
        SupportedInstruments.list.associate { inst ->
            val route = buildRoute(inst)
            inst.symbol to route
        }
    }

    private fun buildRoute(inst: Instrument): InstrumentRoute {
        val mappings = SymbolMapping.mappingsFor(inst.symbol, inst.assetClass)
        val (primary, secondary) = when (inst.assetClass) {
            AssetClass.FOREX -> ProviderId.OANDA to ProviderId.DERIV
            AssetClass.INDICES -> ProviderId.OANDA to ProviderId.DERIV
            AssetClass.METALS -> {
                if (inst.symbol == "PAXGUSDT") ProviderId.BINANCE to ProviderId.NONE
                else ProviderId.OANDA to ProviderId.DERIV
            }
            AssetClass.DERIV -> ProviderId.DERIV to ProviderId.NONE
            AssetClass.CRYPTO -> ProviderId.BINANCE to ProviderId.NONE
        }
        val verifiedSecondary = if (secondary != ProviderId.NONE && mappings[secondary]?.verifiedEquivalent == true) {
            secondary
        } else {
            ProviderId.NONE
        }
        return InstrumentRoute(
            standardSymbol = inst.symbol,
            displayName = inst.displayName,
            category = inst.assetClass,
            primaryProvider = primary,
            secondaryProvider = verifiedSecondary,
            mappings = mappings
        )
    }

    fun routeFor(rawSymbol: String): InstrumentRoute? {
        val sym = SymbolMapping.canonicalSymbol(rawSymbol)
        return routesBySymbol[sym]
    }

    fun allRoutes(): List<InstrumentRoute> = routesBySymbol.values.toList()

    fun routesForPrimary(provider: ProviderId): List<InstrumentRoute> =
        routesBySymbol.values.filter { it.primaryProvider == provider }
}
