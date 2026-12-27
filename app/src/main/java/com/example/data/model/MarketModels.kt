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
    val minutes: Int,
    val rank: Int
) {
    M1("M1", "1m", "1min", 60, 1, 1),
    M5("M5", "5m", "5min", 300, 5, 2),
    M15("M15", "15m", "15min", 900, 15, 3),
    M30("M30", "30m", "30min", 1800, 30, 4),
    H1("H1", "1h", "1h", 3600, 60, 5),
    H4("H4", "4h", "4h", 14400, 240, 6),
    D1("D1", "1d", "1day", 86400, 1440, 7),
    W1("W1", "1w", "1week", null, 10080, 8);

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
    val statusDetail: String? = null
)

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
        // Forex Majors & Crosses (live intraday candles via Deriv Public WS, ECB daily quote fallback)
        Instrument("EURUSD", "Euro / US Dollar", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxEURUSD", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "USD"),
        Instrument("GBPUSD", "Pound / US Dollar", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxGBPUSD", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "USD"),
        Instrument("USDJPY", "US Dollar / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxUSDJPY", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("USDCHF", "US Dollar / Franc", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxUSDCHF", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "CHF"),
        Instrument("AUDUSD", "Aussie / US Dollar", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxAUDUSD", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "USD"),
        Instrument("USDCAD", "US Dollar / CAD", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxUSDCAD", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "CAD"),
        Instrument("NZDUSD", "Kiwi / US Dollar", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxNZDUSD", derivTf, "FX major · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "USD"),
        Instrument("EURGBP", "Euro / Pound", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxEURGBP", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "GBP"),
        Instrument("EURJPY", "Euro / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxEURJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("GBPJPY", "Pound / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxGBPJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("AUDJPY", "Aussie / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxAUDJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("EURCHF", "Euro / Franc", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxEURCHF", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "CHF"),
        Instrument("EURAUD", "Euro / Aussie", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxEURAUD", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "AUD"),
        Instrument("GBPAUD", "Pound / Aussie", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxGBPAUD", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "AUD"),
        Instrument("CADJPY", "CAD / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxCADJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("CHFJPY", "Franc / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxCHFJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("AUDCAD", "Aussie / CAD", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxAUDCAD", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "CAD"),
        Instrument("AUDNZD", "Aussie / Kiwi", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxAUDNZD", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "NZD"),
        Instrument("NZDJPY", "Kiwi / Yen", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxNZDJPY", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "JPY"),
        Instrument("GBPCHF", "Pound / Franc", AssetClass.FOREX, ProviderType.DERIV_PUBLIC, "frxGBPCHF", derivTf, "FX cross · live M1–D1 via Deriv WS (ECB fallback)", 100_000.0, "CHF"),
        // Twelve Data (requires TWELVE_DATA_API_KEY via Secrets panel or GitHub Actions secret)
        Instrument("XAUUSD", "Spot Gold / USD", AssetClass.METALS, ProviderType.TWELVE_DATA, "XAU/USD", allTf, "Spot Gold via Twelve Data (requires TWELVE_DATA_API_KEY)", 100.0, "USD"),
        Instrument("SLV", "Silver ETF (XAGUSD)", AssetClass.METALS, ProviderType.TWELVE_DATA, "SLV", allTf, "Free-tier iShares Silver Trust ETF proxy (not spot XAG/USD oz price)", 1.0, "USD"),
        Instrument("QQQ", "Nasdaq 100 ETF (NAS100)", AssetClass.INDICES, ProviderType.TWELVE_DATA, "QQQ", allTf, "Free-tier ETF proxy for Nasdaq 100 (not futures points)", 1.0, "USD"),
        Instrument("DIA", "Dow 30 ETF (US30)", AssetClass.INDICES, ProviderType.TWELVE_DATA, "DIA", allTf, "Free-tier ETF proxy for Dow Jones 30 (not futures points)", 1.0, "USD"),
        Instrument("SPY", "S&P 500 ETF (SPX500)", AssetClass.INDICES, ProviderType.TWELVE_DATA, "SPY", allTf, "Free-tier ETF proxy for S&P 500 (not futures points)", 1.0, "USD")
    )

    fun bySymbol(symbol: String): Instrument =
        list.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) } ?: list.first()

    val liveSymbols: List<Instrument> =
        list.filter { it.provider == ProviderType.BINANCE_PUBLIC }

    val scannerSymbols: List<Instrument> =
        list.filter { inst ->
            inst.provider == ProviderType.BINANCE_PUBLIC ||
                inst.symbol in setOf(
                    "V75", "V100", "V50", "V75_1S", "V100_1S",
                    "BOOM1000", "CRASH1000", "BOOM500", "CRASH500", "STEP",
                    "EURUSD", "GBPUSD", "USDJPY", "USDCHF", "AUDUSD", "USDCAD",
                    "EURGBP", "EURJPY", "GBPJPY", "AUDJPY", "XAUUSD"
                )
        }
}
