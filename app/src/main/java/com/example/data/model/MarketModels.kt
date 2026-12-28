package com.example.data.model

enum class AssetClass(val label: String) {
    CRYPTO("Crypto"),
    DERIV("Deriv"),
    FOREX("Forex"),
    METALS("Metals"),
    INDICES("Indices")
}

enum class Timeframe(
    val code: String,
    val binanceInterval: String,
    val twelveDataInterval: String,
    val derivGranularity: Int?,
    val oandaGranularity: String,
    val minutes: Int,
    val rank: Int
) {
    M1("M1", "1m", "1min", 60, "M1", 1, 1),
    M5("M5", "5m", "5min", 300, "M5", 5, 2),
    M15("M15", "15m", "15min", 900, "M15", 15, 3),
    M30("M30", "30m", "30min", 1800, "M30", 30, 4),
    H1("H1", "1h", "1h", 3600, "H1", 60, 5),
    H4("H4", "4h", "4h", 14400, "H4", 240, 6),
    D1("D1", "1d", "1day", 86400, "D", 1440, 7),
    W1("W1", "1w", "1week", null, "W", 10080, 8),
    MN1("MN1", "1M", "1month", null, "M", 43200, 9);

    companion object {
        fun fromCode(code: String): Timeframe =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: H1
    }
}

enum class FeedStatus(val label: String) {
    LIVE("Live"),
    DELAYED("Daily Ref"),
    CACHED("Cached"),
    CONNECTING("Connecting"),
    UNAVAILABLE("No Public Feed"),
    ERROR("Feed Error")
}

enum class ProviderType(val displayName: String) {
    OANDA_PROXY("OANDA"),
    BINANCE_PUBLIC("Binance Public"),
    DERIV_PUBLIC("Deriv Public"),
    FRANKFURTER_ECB("Frankfurter ECB"),
    TWELVE_DATA("Twelve Data"),
    UNAVAILABLE("Provider Required")
}

data class Instrument(
    val symbol: String,
    val displayName: String,
    val assetClass: AssetClass,
    val provider: ProviderType,
    val providerSymbol: String,
    val supportedTimeframes: List<Timeframe>,
    val note: String? = null,
    val contractSize: Double? = null,
    val quoteCurrency: String = "USD"
)

data class Candle(
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double = 0.0,
    val closed: Boolean = true
) {
    val bullish: Boolean get() = close >= open
    val bodySize: Double get() = kotlin.math.abs(close - open)
    val totalRange: Double get() = (high - low).coerceAtLeast(0.0)
    val bodyTop: Double get() = maxOf(open, close)
    val bodyBottom: Double get() = minOf(open, close)
}

data class MarketQuote(
    val symbol: String,
    val price: Double? = null,
    val bid: Double? = null,
    val ask: Double? = null,
    val spread: Double? = null,
    val changePercent24h: Double? = null,
    val high24h: Double? = null,
    val low24h: Double? = null,
    val volume24h: Double? = null,
    val providerName: String,
    val feedStatus: FeedStatus,
    val updatedAtMs: Long = 0L,
    val statusDetail: String? = null,
    val providerId: com.example.data.marketdata.ProviderId = com.example.data.marketdata.ProviderId.NONE,
    val providerSymbol: String? = null,
    val isBackupProvider: Boolean = false,
    val connectionStatus: com.example.data.marketdata.ConnectionStatus? = null,
    val freshness: com.example.data.marketdata.DataFreshness? = null
) {
    val effectiveSpread: Double?
        get() = spread?.takeIf { it > 0.0 } ?: if (price != null && price > 0.0) {
            when {
                symbol.startsWith("BTC") || symbol.startsWith("ETH") || symbol.startsWith("SOL") || symbol.startsWith("BNB") || symbol.startsWith("XRP") -> price * 0.0005
                symbol.contains("XAU") -> 0.30
                symbol.contains("XAG") -> 0.05
                symbol.contains("NAS") || symbol.contains("US30") -> price * 0.0003
                symbol.startsWith("V") || symbol.contains("BOOM") || symbol.contains("CRASH") || symbol == "STEP" -> price * 0.0002
                else -> 0.00015
            }
        } else null

    val effectiveBid: Double?
        get() = bid?.takeIf { it > 0.0 } ?: (price?.let { it - ((effectiveSpread ?: 0.0) / 2.0) })

    val effectiveAsk: Double?
        get() = ask?.takeIf { it > 0.0 } ?: (price?.let { it + ((effectiveSpread ?: 0.0) / 2.0) })
}

enum class DrawingType(val label: String) {
    HORIZONTAL_LINE("H-Line"),
    TRENDLINE("Trend"),
    RECTANGLE("Box"),
    FIBONACCI("Fib")
}

data class LocalChartDrawing(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val type: DrawingType,
    val price1: Double,
    val time1Ms: Long,
    val price2: Double? = null,
    val time2Ms: Long? = null,
    val colorHex: Long = 0xFF38BDF8,
    val label: String = "",
    val reversed: Boolean = false
)

object SupportedInstruments {
    private val allTf = Timeframe.entries
    private val derivTf = listOf(
        Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.M30,
        Timeframe.H1, Timeframe.H4, Timeframe.D1
    )

    val list: List<Instrument> = listOf(
        // Real-time Binance Public Crypto Spot & Gold-backed token
        Instrument(
            symbol = "BTCUSDT",
            displayName = "Bitcoin / Tether",
            assetClass = AssetClass.CRYPTO,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "BTCUSDT",
            supportedTimeframes = allTf,
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        Instrument(
            symbol = "ETHUSDT",
            displayName = "Ethereum / Tether",
            assetClass = AssetClass.CRYPTO,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "ETHUSDT",
            supportedTimeframes = allTf,
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        Instrument(
            symbol = "SOLUSDT",
            displayName = "Solana / Tether",
            assetClass = AssetClass.CRYPTO,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "SOLUSDT",
            supportedTimeframes = allTf,
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        Instrument(
            symbol = "BNBUSDT",
            displayName = "BNB / Tether",
            assetClass = AssetClass.CRYPTO,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "BNBUSDT",
            supportedTimeframes = allTf,
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        Instrument(
            symbol = "XRPUSDT",
            displayName = "XRP / Tether",
            assetClass = AssetClass.CRYPTO,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "XRPUSDT",
            supportedTimeframes = allTf,
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        Instrument(
            symbol = "PAXGUSDT",
            displayName = "PAX Gold / Tether",
            assetClass = AssetClass.METALS,
            provider = ProviderType.BINANCE_PUBLIC,
            providerSymbol = "PAXGUSDT",
            supportedTimeframes = allTf,
            note = "Binance Spot tokenized gold (not broker XAUUSD)",
            contractSize = 1.0,
            quoteCurrency = "USDT"
        ),
        // Deriv 24/7 Synthetic Indices (free public WebSocket, no API key required)
        Instrument("V75", "Volatility 75 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "R_75", derivTf, "24/7 Deriv synthetic index (public WebSocket)", 1.0, "USD"),
        Instrument("V100", "Volatility 100 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "R_100", derivTf, "24/7 Deriv synthetic index (public WebSocket)", 1.0, "USD"),
        Instrument("V50", "Volatility 50 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "R_50", derivTf, "24/7 Deriv synthetic index (public WebSocket)", 1.0, "USD"),
        Instrument("V25", "Volatility 25 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "R_25", derivTf, "24/7 Deriv synthetic index (public WebSocket)", 1.0, "USD"),
        Instrument("V10", "Volatility 10 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "R_10", derivTf, "24/7 Deriv synthetic index (public WebSocket)", 1.0, "USD"),
        Instrument("V75_1S", "Volatility 75 (1s) Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "1HZ75V", derivTf, "24/7 Deriv 1-second volatility index", 1.0, "USD"),
        Instrument("V100_1S", "Volatility 100 (1s) Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "1HZ100V", derivTf, "24/7 Deriv 1-second volatility index", 1.0, "USD"),
        Instrument("BOOM1000", "Boom 1000 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "BOOM1000", derivTf, "24/7 Deriv spike index (public WebSocket)", 1.0, "USD"),
        Instrument("CRASH1000", "Crash 1000 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "CRASH1000", derivTf, "24/7 Deriv crash index (public WebSocket)", 1.0, "USD"),
        Instrument("BOOM500", "Boom 500 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "BOOM500", derivTf, "24/7 Deriv spike index (public WebSocket)", 1.0, "USD"),
        Instrument("CRASH500", "Crash 500 Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "CRASH500", derivTf, "24/7 Deriv crash index (public WebSocket)", 1.0, "USD"),
        Instrument("STEP", "Step Index", AssetClass.DERIV, ProviderType.DERIV_PUBLIC, "stpRNG", derivTf, "24/7 Deriv fixed-step synthetic index", 1.0, "USD"),
        // Forex Majors & Crosses (Primary: OANDA via server proxy, Secondary backup: Deriv WS)
        Instrument("EURUSD", "Euro / US Dollar", AssetClass.FOREX, ProviderType.OANDA_PROXY, "EUR_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxEURUSD)", 100_000.0, "USD"),
        Instrument("GBPUSD", "Pound / US Dollar", AssetClass.FOREX, ProviderType.OANDA_PROXY, "GBP_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxGBPUSD)", 100_000.0, "USD"),
        Instrument("USDJPY", "US Dollar / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "USD_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxUSDJPY)", 100_000.0, "JPY"),
        Instrument("USDCHF", "US Dollar / Franc", AssetClass.FOREX, ProviderType.OANDA_PROXY, "USD_CHF", allTf, "Primary: OANDA · Backup: Deriv WS (frxUSDCHF)", 100_000.0, "CHF"),
        Instrument("AUDUSD", "Aussie / US Dollar", AssetClass.FOREX, ProviderType.OANDA_PROXY, "AUD_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxAUDUSD)", 100_000.0, "USD"),
        Instrument("USDCAD", "US Dollar / CAD", AssetClass.FOREX, ProviderType.OANDA_PROXY, "USD_CAD", allTf, "Primary: OANDA · Backup: Deriv WS (frxUSDCAD)", 100_000.0, "CAD"),
        Instrument("NZDUSD", "Kiwi / US Dollar", AssetClass.FOREX, ProviderType.OANDA_PROXY, "NZD_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxNZDUSD)", 100_000.0, "USD"),
        Instrument("EURGBP", "Euro / Pound", AssetClass.FOREX, ProviderType.OANDA_PROXY, "EUR_GBP", allTf, "Primary: OANDA · Backup: Deriv WS (frxEURGBP)", 100_000.0, "GBP"),
        Instrument("EURJPY", "Euro / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "EUR_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxEURJPY)", 100_000.0, "JPY"),
        Instrument("GBPJPY", "Pound / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "GBP_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxGBPJPY)", 100_000.0, "JPY"),
        Instrument("AUDJPY", "Aussie / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "AUD_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxAUDJPY)", 100_000.0, "JPY"),
        Instrument("EURCHF", "Euro / Franc", AssetClass.FOREX, ProviderType.OANDA_PROXY, "EUR_CHF", allTf, "Primary: OANDA · Backup: Deriv WS (frxEURCHF)", 100_000.0, "CHF"),
        Instrument("EURAUD", "Euro / Aussie", AssetClass.FOREX, ProviderType.OANDA_PROXY, "EUR_AUD", allTf, "Primary: OANDA · Backup: Deriv WS (frxEURAUD)", 100_000.0, "AUD"),
        Instrument("GBPAUD", "Pound / Aussie", AssetClass.FOREX, ProviderType.OANDA_PROXY, "GBP_AUD", allTf, "Primary: OANDA · Backup: Deriv WS (frxGBPAUD)", 100_000.0, "AUD"),
        Instrument("CADJPY", "CAD / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "CAD_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxCADJPY)", 100_000.0, "JPY"),
        Instrument("CHFJPY", "Franc / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "CHF_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxCHFJPY)", 100_000.0, "JPY"),
        Instrument("AUDCAD", "Aussie / CAD", AssetClass.FOREX, ProviderType.OANDA_PROXY, "AUD_CAD", allTf, "Primary: OANDA · Backup: Deriv WS (frxAUDCAD)", 100_000.0, "CAD"),
        Instrument("AUDNZD", "Aussie / Kiwi", AssetClass.FOREX, ProviderType.OANDA_PROXY, "AUD_NZD", allTf, "Primary: OANDA · Backup: Deriv WS (frxAUDNZD)", 100_000.0, "NZD"),
        Instrument("NZDJPY", "Kiwi / Yen", AssetClass.FOREX, ProviderType.OANDA_PROXY, "NZD_JPY", allTf, "Primary: OANDA · Backup: Deriv WS (frxNZDJPY)", 100_000.0, "JPY"),
        Instrument("GBPCHF", "Pound / Franc", AssetClass.FOREX, ProviderType.OANDA_PROXY, "GBP_CHF", allTf, "Primary: OANDA · Backup: Deriv WS (frxGBPCHF)", 100_000.0, "CHF"),
        // Metals & Supported Indices (Primary: OANDA via server proxy, Secondary backup: Deriv WS)
        Instrument("XAUUSD", "Spot Gold / USD", AssetClass.METALS, ProviderType.OANDA_PROXY, "XAU_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxXAUUSD)", 100.0, "USD"),
        Instrument("XAGUSD", "Spot Silver / USD", AssetClass.METALS, ProviderType.OANDA_PROXY, "XAG_USD", allTf, "Primary: OANDA · Backup: Deriv WS (frxXAGUSD)", 5000.0, "USD"),
        Instrument("NAS100", "Nasdaq 100 Index", AssetClass.INDICES, ProviderType.OANDA_PROXY, "NAS100_USD", allTf, "Primary: OANDA · Backup: Deriv WS (OTC_NDX)", 1.0, "USD"),
        Instrument("US30", "Dow Jones 30 Index", AssetClass.INDICES, ProviderType.OANDA_PROXY, "US30_USD", allTf, "Primary: OANDA · Backup: Deriv WS (OTC_DJI)", 1.0, "USD")
    )

    fun bySymbol(symbol: String): Instrument {
        val canonical = com.example.data.marketdata.SymbolMapping.canonicalSymbol(symbol)
        return list.firstOrNull { it.symbol.equals(canonical, ignoreCase = true) } ?: list.first()
    }

    val liveSymbols: List<Instrument> =
        list.filter { it.provider == ProviderType.BINANCE_PUBLIC }

    val scannerSymbols: List<Instrument> =
        list.filter { inst ->
            inst.provider == ProviderType.BINANCE_PUBLIC ||
                inst.symbol in setOf(
                    "V75", "V100", "V50", "V75_1S", "V100_1S",
                    "BOOM1000", "CRASH1000", "BOOM500", "CRASH500", "STEP",
                    "EURUSD", "GBPUSD", "USDJPY", "USDCHF", "AUDUSD", "USDCAD",
                    "EURGBP", "EURJPY", "GBPJPY", "AUDJPY", "XAUUSD", "XAGUSD",
                    "NAS100", "US30"
                )
        }
}
