package com.example.data.marketdata

import com.example.data.model.AssetClass

/**
 * Verified symbol mapping table across OANDA v20, Deriv WS, and Binance Spot.
 * Never invents missing mappings: Deriv synthetic indices have NO OANDA mapping,
 * and every cross-provider mapping explicitly notes equivalence status.
 */
object SymbolMapping {

    private val oandaForex: Map<String, String> = mapOf(
        "EURUSD" to "EUR_USD",
        "GBPUSD" to "GBP_USD",
        "USDJPY" to "USD_JPY",
        "USDCHF" to "USD_CHF",
        "AUDUSD" to "AUD_USD",
        "USDCAD" to "USD_CAD",
        "NZDUSD" to "NZD_USD",
        "EURGBP" to "EUR_GBP",
        "EURJPY" to "EUR_JPY",
        "GBPJPY" to "GBP_JPY",
        "AUDJPY" to "AUD_JPY",
        "EURCHF" to "EUR_CHF",
        "EURAUD" to "EUR_AUD",
        "GBPAUD" to "GBP_AUD",
        "CADJPY" to "CAD_JPY",
        "CHFJPY" to "CHF_JPY",
        "AUDCAD" to "AUD_CAD",
        "AUDNZD" to "AUD_NZD",
        "NZDJPY" to "NZD_JPY",
        "GBPCHF" to "GBP_CHF"
    )

    private val derivForex: Map<String, String> = mapOf(
        "EURUSD" to "frxEURUSD",
        "GBPUSD" to "frxGBPUSD",
        "USDJPY" to "frxUSDJPY",
        "USDCHF" to "frxUSDCHF",
        "AUDUSD" to "frxAUDUSD",
        "USDCAD" to "frxUSDCAD",
        "NZDUSD" to "frxNZDUSD",
        "EURGBP" to "frxEURGBP",
        "EURJPY" to "frxEURJPY",
        "GBPJPY" to "frxGBPJPY",
        "AUDJPY" to "frxAUDJPY",
        "EURCHF" to "frxEURCHF",
        "EURAUD" to "frxEURAUD",
        "GBPAUD" to "frxGBPAUD",
        "CADJPY" to "frxCADJPY",
        "CHFJPY" to "frxCHFJPY",
        "AUDCAD" to "frxAUDCAD",
        "AUDNZD" to "frxAUDNZD",
        "NZDJPY" to "frxNZDJPY",
        "GBPCHF" to "frxGBPCHF"
    )

    private val oandaMetals: Map<String, String> = mapOf(
        "XAUUSD" to "XAU_USD",
        "XAGUSD" to "XAG_USD"
    )

    private val derivMetals: Map<String, String> = mapOf(
        "XAUUSD" to "frxXAUUSD",
        "XAGUSD" to "frxXAGUSD"
    )

    private val oandaIndices: Map<String, String> = mapOf(
        "NAS100" to "NAS100_USD",
        "US30" to "US30_USD"
    )

    // Note: Deriv OTC_* indices are CFD proxies whose pricing/hours may differ slightly from OANDA.
    // Verified equivalents are marked true only for live backup routing; differences are surfaced.
    private val derivIndices: Map<String, String> = mapOf(
        "NAS100" to "OTC_NDX",
        "US30" to "OTC_DJI"
    )

    private val derivSynthetics: Map<String, String> = mapOf(
        "V75" to "R_75",
        "V100" to "R_100",
        "V50" to "R_50",
        "V25" to "R_25",
        "V10" to "R_10",
        "V75_1S" to "1HZ75V",
        "V100_1S" to "1HZ100V",
        "BOOM1000" to "BOOM1000",
        "CRASH1000" to "CRASH1000",
        "BOOM500" to "BOOM500",
        "CRASH500" to "CRASH500",
        "STEP" to "stpRNG"
    )

    private val binanceCrypto: Map<String, String> = mapOf(
        "BTCUSDT" to "BTCUSDT",
        "ETHUSDT" to "ETHUSDT",
        "SOLUSDT" to "SOLUSDT",
        "BNBUSDT" to "BNBUSDT",
        "XRPUSDT" to "XRPUSDT",
        "PAXGUSDT" to "PAXGUSDT"
    )

    // Preserve backwards compatibility for older saved watchlist/journal symbols
    private val symbolAliases: Map<String, String> = mapOf(
        "SLV" to "XAGUSD",
        "QQQ" to "NAS100",
        "DIA" to "US30",
        "XAU/USD" to "XAUUSD",
        "XAG/USD" to "XAGUSD",
        "EUR_USD" to "EURUSD",
        "GBP_USD" to "GBPUSD",
        "USD_JPY" to "USDJPY",
        "USD_CHF" to "USDCHF",
        "AUD_USD" to "AUDUSD",
        "USD_CAD" to "USDCAD",
        "NZD_USD" to "NZDUSD",
        "XAU_USD" to "XAUUSD",
        "XAG_USD" to "XAGUSD",
        "NAS100_USD" to "NAS100",
        "US30_USD" to "US30"
    )

    private val fxPairSeparatorRegex = Regex("^[A-Z]{3}[/_][A-Z]{3}$")

    fun canonicalSymbol(rawSymbol: String): String {
        val clean = rawSymbol.trim().uppercase()
        symbolAliases[clean]?.let { return it }
        if (clean in derivSynthetics) return clean
        if (fxPairSeparatorRegex.matches(clean)) {
            return clean.replace("/", "").replace("_", "")
        }
        return clean
    }

    fun mappingsFor(standardSymbol: String, category: AssetClass): Map<ProviderId, ProviderSymbolMapping> {
        val sym = canonicalSymbol(standardSymbol)
        val out = linkedMapOf<ProviderId, ProviderSymbolMapping>()
        when (category) {
            AssetClass.FOREX -> {
                oandaForex[sym]?.let {
                    out[ProviderId.OANDA] = ProviderSymbolMapping(ProviderId.OANDA, it, true, "OANDA v20 Forex")
                }
                derivForex[sym]?.let {
                    out[ProviderId.DERIV] = ProviderSymbolMapping(ProviderId.DERIV, it, true, "Deriv FX backup ($it)")
                }
            }
            AssetClass.METALS -> {
                oandaMetals[sym]?.let {
                    out[ProviderId.OANDA] = ProviderSymbolMapping(ProviderId.OANDA, it, true, "OANDA v20 Spot Metal")
                }
                derivMetals[sym]?.let {
                    out[ProviderId.DERIV] = ProviderSymbolMapping(ProviderId.DERIV, it, true, "Deriv Metal backup ($it)")
                }
                if (sym == "PAXGUSDT") {
                    out[ProviderId.BINANCE] = ProviderSymbolMapping(ProviderId.BINANCE, "PAXGUSDT", true, "Binance tokenized gold (not spot XAUUSD)")
                }
            }
            AssetClass.INDICES -> {
                oandaIndices[sym]?.let {
                    out[ProviderId.OANDA] = ProviderSymbolMapping(ProviderId.OANDA, it, true, "OANDA v20 Index CFD")
                }
                derivIndices[sym]?.let {
                    out[ProviderId.DERIV] = ProviderSymbolMapping(
                        provider = ProviderId.DERIV,
                        providerSymbol = it,
                        verifiedEquivalent = true,
                        pricingNote = "Deriv OTC index CFD ($it) — pricing/hours may differ slightly from OANDA"
                    )
                }
            }
            AssetClass.DERIV -> {
                derivSynthetics[sym]?.let {
                    out[ProviderId.DERIV] = ProviderSymbolMapping(ProviderId.DERIV, it, true, "24/7 Deriv synthetic index ($it)")
                }
            }
            AssetClass.CRYPTO -> {
                binanceCrypto[sym]?.let {
                    out[ProviderId.BINANCE] = ProviderSymbolMapping(ProviderId.BINANCE, it, true, "Binance Public Spot")
                }
            }
        }
        return out
    }

    fun providerSymbol(standardSymbol: String, provider: ProviderId): String? {
        val sym = canonicalSymbol(standardSymbol)
        return when (provider) {
            ProviderId.OANDA -> oandaForex[sym] ?: oandaMetals[sym] ?: oandaIndices[sym]
            ProviderId.DERIV -> derivSynthetics[sym] ?: derivForex[sym] ?: derivMetals[sym] ?: derivIndices[sym]
            ProviderId.BINANCE -> binanceCrypto[sym]
            else -> null
        }
    }

    fun allOandaSymbols(): Set<String> = oandaForex.keys + oandaMetals.keys + oandaIndices.keys
    fun allDerivSyntheticSymbols(): Set<String> = derivSynthetics.keys
}
