package com.example.data.model

enum class AssetClass(val label: String) {
    CRYPTO("Crypto"),
    FOREX("Forex"),
    METALS("Metals"),
    INDICES("Indices")
}

enum class Timeframe(
    val code: String,
    val binanceInterval: String,
    val twelveDataInterval: String,
    val minutes: Int,
    val rank: Int
) {
    M1("M1", "1m", "1min", 1, 1),
    M5("M5", "5m", "5min", 5, 2),
    M15("M15", "15m", "15min", 15, 3),
    M30("M30", "30m", "30min", 30, 4),
    H1("H1", "1h", "1h", 60, 5),
    H4("H4", "4h", "4h", 240, 6),
    D1("D1", "1d", "1day", 1440, 7),
    W1("W1", "1w", "1week", 10080, 8);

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
    private val dailyOnly = listOf(Timeframe.D1, Timeframe.W1)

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
        // Public Daily Reference FX (Frankfurter / ECB)
        Instrument("EURUSD", "Euro / US Dollar", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "EUR/USD", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "USD"),
        Instrument("GBPUSD", "Pound / US Dollar", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "GBP/USD", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "USD"),
        Instrument("USDJPY", "US Dollar / Yen", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "USD/JPY", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "JPY"),
        Instrument("USDCHF", "US Dollar / Franc", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "USD/CHF", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "CHF"),
        Instrument("AUDUSD", "Aussie / US Dollar", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "AUD/USD", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "USD"),
        Instrument("USDCAD", "US Dollar / CAD", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "USD/CAD", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "CAD"),
        Instrument("NZDUSD", "Kiwi / US Dollar", AssetClass.FOREX, ProviderType.FRANKFURTER_ECB, "NZD/USD", dailyOnly, "ECB daily reference close (no intraday ticks)", 100_000.0, "USD"),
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
}
