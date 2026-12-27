package com.example.data.network

import android.util.Log
import com.example.data.model.Candle
import com.example.data.model.FeedStatus
import com.example.data.model.Instrument
import com.example.data.model.MarketQuote
import com.example.data.model.ProviderType
import com.example.data.model.SupportedInstruments
import com.example.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "MarketDataService"

data class NewsArticle(
    val id: String,
    val title: String,
    val summary: String,
    val source: String,
    val publishedText: String,
    val link: String,
    val category: String
)

/**
 * Legitimate public market data service:
 * - Binance Public REST & WebSocket for real-time Crypto Spot + PAXGUSDT tokenized gold.
 * - Frankfurter ECB Public API for daily reference FX rates (honestly labeled Daily Ref).
 * - Public ECB/FX macro RSS feed for verified financial news headlines (honest error on failure).
 * - Never fabricates prices or simulates live ticks.
 */
class MarketDataService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val binanceRestHosts = listOf(
        "https://data-api.binance.vision",
        "https://api.binance.com"
    )
    private val binanceWsHosts = listOf(
        "wss://data-stream.binance.vision/ws",
        "wss://stream.binance.com:9443/ws"
    )
    private val frankfurterUrls = listOf(
        "https://api.frankfurter.dev/v1",
        "https://api.frankfurter.app"
    )

    private val candleCache = ConcurrentHashMap<String, Pair<Long, List<Candle>>>()
    private val cacheTtlMs = 20_000L

    private fun parseBinanceTickers(body: String, now: Long): Map<String, MarketQuote> {
        val parsed = mutableMapOf<String, MarketQuote>()
        val arr = JSONArray(body)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val sym = obj.getString("symbol")
            val b = obj.optString("bidPrice").toDoubleOrNull()
            val a = obj.optString("askPrice").toDoubleOrNull()
            parsed[sym] = MarketQuote(
                symbol = sym,
                price = obj.optString("lastPrice").toDoubleOrNull(),
                bid = b,
                ask = a,
                spread = if (b != null && a != null && a >= b) a - b else null,
                changePercent24h = obj.optString("priceChangePercent").toDoubleOrNull(),
                high24h = obj.optString("highPrice").toDoubleOrNull(),
                low24h = obj.optString("lowPrice").toDoubleOrNull(),
                volume24h = obj.optString("quoteVolume").toDoubleOrNull(),
                providerName = ProviderType.BINANCE_PUBLIC.displayName,
                feedStatus = FeedStatus.LIVE,
                updatedAtMs = now
            )
        }
        return parsed
    }

    suspend fun fetchAllQuotes(): Map<String, MarketQuote> = withContext(Dispatchers.IO) {
        val result = mutableMapOf<String, MarketQuote>()
        val now = System.currentTimeMillis()

        // 1. Binance Public 24hr tickers (crypto + PAXGUSDT) with official market-data mirror fallback
        val cryptoSymbols = SupportedInstruments.list.filter { it.provider == ProviderType.BINANCE_PUBLIC }
        val symbolsJson = cryptoSymbols.joinToString(",", "[", "]") { "\"${it.providerSymbol}\"" }
        val encoded = java.net.URLEncoder.encode(symbolsJson, "UTF-8")
        var binanceError: String? = null
        var binanceOk = false

        for (host in binanceRestHosts) {
            try {
                val req = Request.Builder()
                    .url("$host/api/v3/ticker/24hr?symbols=$encoded")
                    .header("Accept", "application/json")
                    .header("User-Agent", "LK_FX-Android/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val parsed = parseBinanceTickers(body, now)
                        if (parsed.isNotEmpty()) {
                            result.putAll(parsed)
                            binanceOk = true
                        } else {
                            binanceError = "Binance returned empty ticker list"
                        }
                    } else {
                        binanceError = "Binance HTTP ${resp.code} (${host.removePrefix("https://")})"
                        Log.w(TAG, binanceError!!)
                    }
                }
            } catch (e: Exception) {
                binanceError = "Binance network error: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Log.w(TAG, binanceError!!, e)
            }
            if (binanceOk) break
        }

        if (!binanceOk) {
            // Fallback: try lightweight ticker/price endpoint for each symbol if batch 24hr was blocked
            val perSymbolErrors = mutableListOf<String>()
            for (host in binanceRestHosts) {
                var anyLoaded = false
                for (inst in cryptoSymbols) {
                    if (result.containsKey(inst.symbol)) continue
                    try {
                        val req = Request.Builder()
                            .url("$host/api/v3/ticker/price?symbol=${inst.providerSymbol}")
                            .header("Accept", "application/json")
                            .header("User-Agent", "LK_FX-Android/1.0")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val obj = JSONObject(resp.body?.string().orEmpty())
                                val px = obj.optString("price").toDoubleOrNull()
                                if (px != null) {
                                    result[inst.symbol] = MarketQuote(
                                        symbol = inst.symbol,
                                        price = px,
                                        providerName = ProviderType.BINANCE_PUBLIC.displayName,
                                        feedStatus = FeedStatus.LIVE,
                                        updatedAtMs = now,
                                        statusDetail = "Spot price via ${host.removePrefix("https://")}"
                                    )
                                    anyLoaded = true
                                }
                            } else {
                                perSymbolErrors += "HTTP ${resp.code}"
                            }
                        }
                    } catch (e: Exception) {
                        perSymbolErrors += e.javaClass.simpleName
                    }
                }
                if (anyLoaded) break
            }
            cryptoSymbols.forEach { inst ->
                if (!result.containsKey(inst.symbol)) {
                    result[inst.symbol] = MarketQuote(
                        symbol = inst.symbol,
                        providerName = ProviderType.BINANCE_PUBLIC.displayName,
                        feedStatus = FeedStatus.ERROR,
                        statusDetail = binanceError ?: perSymbolErrors.firstOrNull() ?: "Binance unreachable"
                    )
                }
            }
        }

        // 2. Frankfurter ECB Daily FX reference rates
        val fxSymbols = listOf("EURUSD", "GBPUSD", "AUDUSD", "NZDUSD", "USDJPY", "USDCHF", "USDCAD")
        var fxError: String? = null
        var fxOk = false
        for (baseUrl in frankfurterUrls) {
            try {
                val queryUrl = if (baseUrl.contains("frankfurter.dev")) {
                    "$baseUrl/latest?base=USD&symbols=EUR,GBP,JPY,CHF,AUD,CAD,NZD"
                } else {
                    "$baseUrl/latest?from=USD&to=EUR,GBP,JPY,CHF,AUD,CAD,NZD"
                }
                val req = Request.Builder()
                    .url(queryUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "LK_FX-Android/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string().orEmpty())
                        val rates = obj.getJSONObject("rates")
                        val dateStr = obj.optString("date", "")
                        val fxPairs = mapOf(
                            "EURUSD" to rates.optDouble("EUR").let { if (!it.isNaN() && it > 0) 1.0 / it else null },
                            "GBPUSD" to rates.optDouble("GBP").let { if (!it.isNaN() && it > 0) 1.0 / it else null },
                            "AUDUSD" to rates.optDouble("AUD").let { if (!it.isNaN() && it > 0) 1.0 / it else null },
                            "NZDUSD" to rates.optDouble("NZD").let { if (!it.isNaN() && it > 0) 1.0 / it else null },
                            "USDJPY" to rates.optDouble("JPY").takeIf { !it.isNaN() && it > 0 },
                            "USDCHF" to rates.optDouble("CHF").takeIf { !it.isNaN() && it > 0 },
                            "USDCAD" to rates.optDouble("CAD").takeIf { !it.isNaN() && it > 0 }
                        )
                        fxPairs.forEach { (sym, px) ->
                            if (px != null) {
                                result[sym] = MarketQuote(
                                    symbol = sym,
                                    price = px,
                                    providerName = ProviderType.FRANKFURTER_ECB.displayName,
                                    feedStatus = FeedStatus.DELAYED,
                                    updatedAtMs = now,
                                    statusDetail = "ECB daily ref $dateStr (no intraday bid/ask)"
                                )
                            }
                        }
                        fxOk = true
                    } else {
                        fxError = "Frankfurter HTTP ${resp.code}"
                        Log.w(TAG, fxError!!)
                    }
                }
            } catch (e: Exception) {
                fxError = "FX network error: ${e.localizedMessage ?: e.javaClass.simpleName}"
                Log.w(TAG, fxError!!)
            }
            if (fxOk) break
        }
        if (!fxOk) {
            fxSymbols.forEach { sym ->
                if (!result.containsKey(sym)) {
                    result[sym] = MarketQuote(
                        symbol = sym,
                        providerName = ProviderType.FRANKFURTER_ECB.displayName,
                        feedStatus = FeedStatus.ERROR,
                        statusDetail = fxError ?: "ECB FX feed unreachable"
                    )
                }
            }
        }

        // 3. Populate honest unavailable statuses for markets without free public feeds
        SupportedInstruments.list.forEach { inst ->
            if (!result.containsKey(inst.symbol)) {
                result[inst.symbol] = MarketQuote(
                    symbol = inst.symbol,
                    providerName = inst.provider.displayName,
                    feedStatus = if (inst.provider == ProviderType.UNAVAILABLE) FeedStatus.UNAVAILABLE else FeedStatus.ERROR,
                    statusDetail = inst.note ?: "No public data feed connected"
                )
            }
        }

        result
    }

    suspend fun fetchCandles(
        instrument: Instrument,
        timeframe: Timeframe,
        limit: Int = 180,
        forceRefresh: Boolean = false
    ): Result<List<Candle>> = withContext(Dispatchers.IO) {
        val cacheKey = "${instrument.symbol}_${timeframe.code}"
        val cached = candleCache[cacheKey]
        val now = System.currentTimeMillis()
        if (!forceRefresh && cached != null && (now - cached.first) < cacheTtlMs) {
            return@withContext Result.success(cached.second)
        }

        when (instrument.provider) {
            ProviderType.BINANCE_PUBLIC -> {
                var lastErr: Exception? = null
                for (host in binanceRestHosts) {
                    try {
                        val url = "$host/api/v3/klines?symbol=${instrument.providerSymbol}&interval=${timeframe.binanceInterval}&limit=$limit"
                        val req = Request.Builder()
                            .url(url)
                            .header("Accept", "application/json")
                            .header("User-Agent", "LK_FX-Android/1.0")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastErr = IllegalStateException("Binance HTTP ${resp.code} (${host.removePrefix("https://")})")
                            } else {
                                val arr = JSONArray(resp.body?.string().orEmpty())
                                val candles = ArrayList<Candle>(arr.length())
                                for (i in 0 until arr.length()) {
                                    val row = arr.getJSONArray(i)
                                    val openTime = row.getLong(0)
                                    val open = row.getString(1).toDouble()
                                    val high = row.getString(2).toDouble()
                                    val low = row.getString(3).toDouble()
                                    val close = row.getString(4).toDouble()
                                    val vol = row.getString(5).toDouble()
                                    val closeTime = row.getLong(6)
                                    if (open > 0 && high >= low && close > 0) {
                                        candles.add(
                                            Candle(
                                                openTimeMs = openTime,
                                                closeTimeMs = closeTime,
                                                open = open,
                                                high = high,
                                                low = low,
                                                close = close,
                                                volume = vol,
                                                closed = closeTime <= now
                                            )
                                        )
                                    }
                                }
                                val clean = candles.distinctBy { it.openTimeMs }.sortedBy { it.openTimeMs }
                                if (clean.isNotEmpty()) {
                                    candleCache[cacheKey] = now to clean
                                    return@withContext Result.success(clean)
                                }
                                lastErr = IllegalStateException("Binance returned no candles for ${instrument.symbol}")
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
                if (cached != null) return@withContext Result.success(cached.second)
                Result.failure(lastErr ?: IllegalStateException("Binance unreachable"))
            }

            ProviderType.FRANKFURTER_ECB -> {
                if (timeframe !in instrument.supportedTimeframes) {
                    return@withContext Result.failure(
                        IllegalStateException("${instrument.symbol} via Frankfurter ECB provides daily reference closes only (D1/W1).")
                    )
                }
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                val startDate = fmt.format(Date(now - 180L * 86_400_000L))
                val base = instrument.symbol.take(3)
                val quote = instrument.symbol.drop(3)
                var lastErr: Exception? = null

                for (baseUrl in frankfurterUrls) {
                    try {
                        val url = if (baseUrl.contains("frankfurter.dev")) {
                            "$baseUrl/$startDate..?base=$base&symbols=$quote"
                        } else {
                            "$baseUrl/$startDate..?from=$base&to=$quote"
                        }
                        val req = Request.Builder()
                            .url(url)
                            .header("Accept", "application/json")
                            .header("User-Agent", "LK_FX-Android/1.0")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastErr = IllegalStateException("Frankfurter HTTP ${resp.code}")
                            } else {
                                val obj = JSONObject(resp.body?.string().orEmpty())
                                val ratesObj = obj.getJSONObject("rates")
                                val dates = ratesObj.keys().asSequence().toList().sorted()
                                val daily = mutableListOf<Candle>()
                                var prevClose: Double? = null
                                for (dateStr in dates) {
                                    val r = ratesObj.getJSONObject(dateStr).optDouble(quote)
                                    if (r.isNaN() || r <= 0.0) continue
                                    val ts = fmt.parse(dateStr)?.time ?: continue
                                    val o = prevClose ?: r
                                    daily.add(
                                        Candle(
                                            openTimeMs = ts,
                                            closeTimeMs = ts + 86_400_000L - 1,
                                            open = o,
                                            high = maxOf(o, r),
                                            low = minOf(o, r),
                                            close = r,
                                            volume = 0.0,
                                            closed = true
                                        )
                                    )
                                    prevClose = r
                                }
                                val clean = daily.sortedBy { it.openTimeMs }
                                if (clean.isNotEmpty()) {
                                    candleCache[cacheKey] = now to clean
                                    return@withContext Result.success(clean)
                                }
                                lastErr = IllegalStateException("Frankfurter returned no historical data for ${instrument.symbol}")
                            }
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
                if (cached != null) return@withContext Result.success(cached.second)
                Result.failure(lastErr ?: IllegalStateException("Frankfurter unreachable"))
            }

            ProviderType.UNAVAILABLE -> {
                Result.failure(IllegalStateException(instrument.note ?: "No free public intraday provider configured for ${instrument.symbol}."))
            }
        }
    }

    /**
     * Real Binance public WebSocket stream for live candle updates (uses official vision stream host first).
     */
    fun streamLiveCandle(instrument: Instrument, timeframe: Timeframe): Flow<Candle> = callbackFlow {
        if (instrument.provider != ProviderType.BINANCE_PUBLIC) {
            close()
            return@callbackFlow
        }
        val streamName = "${instrument.providerSymbol.lowercase(Locale.US)}@kline_${timeframe.binanceInterval}"
        var activeWs: WebSocket? = null
        var closedByCollector = false

        fun connect(hostIndex: Int) {
            if (closedByCollector || hostIndex >= binanceWsHosts.size) return
            val req = Request.Builder().url("${binanceWsHosts[hostIndex]}/$streamName").build()
            activeWs = client.newWebSocket(req, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val json = JSONObject(text)
                        val k = json.optJSONObject("k") ?: return
                        val candle = Candle(
                            openTimeMs = k.getLong("t"),
                            closeTimeMs = k.getLong("T"),
                            open = k.getString("o").toDouble(),
                            high = k.getString("h").toDouble(),
                            low = k.getString("l").toDouble(),
                            close = k.getString("c").toDouble(),
                            volume = k.getString("v").toDouble(),
                            closed = k.getBoolean("x")
                        )
                        trySend(candle)
                    } catch (e: Exception) {
                        Log.w(TAG, "Malformed WS kline frame: ${e.message}")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "WS stream error for ${instrument.symbol} on ${binanceWsHosts[hostIndex]}: ${t.message}")
                    if (!closedByCollector && hostIndex + 1 < binanceWsHosts.size) {
                        connect(hostIndex + 1)
                    }
                }
            })
        }

        connect(0)
        awaitClose {
            closedByCollector = true
            activeWs?.close(1000, "Screen closed")
        }
    }

    /**
     * Fetches real macro/central-bank headlines from ECB public RSS feed.
     * Never fabricates headlines if unreachable.
     */
    suspend fun fetchPublicMacroNews(): Result<List<NewsArticle>> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://www.ecb.europa.eu/rss/press.html")
                .header("User-Agent", "LK_FX-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("ECB RSS HTTP ${resp.code}"))
                }
                val xml = resp.body?.string().orEmpty()
                val items = parseRss(xml, source = "European Central Bank", category = "Central Bank")
                Result.success(items)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseRss(xml: String, source: String, category: String): List<NewsArticle> {
        val articles = mutableListOf<NewsArticle>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))
        var insideItem = false
        var title = ""
        var desc = ""
        var link = ""
        var pubDate = ""
        var tag = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && articles.size < 20) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag.equals("item", ignoreCase = true)) {
                        insideItem = true; title = ""; desc = ""; link = ""; pubDate = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    if (insideItem) {
                        val t = parser.text.trim()
                        when (tag) {
                            "title" -> if (title.isEmpty()) title = t
                            "description" -> if (desc.isEmpty()) desc = t.replace(Regex("<[^>]*>"), "").trim()
                            "link" -> if (link.isEmpty()) link = t
                            "pubDate", "dc:date" -> if (pubDate.isEmpty()) pubDate = t
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                        insideItem = false
                        if (title.isNotBlank()) {
                            articles += NewsArticle(
                                id = "${source}_${link.hashCode()}",
                                title = title,
                                summary = desc.take(260),
                                source = source,
                                publishedText = pubDate.ifBlank { "Recent" },
                                link = link,
                                category = category
                            )
                        }
                    }
                    tag = ""
                }
            }
            event = parser.next()
        }
        return articles
    }
}
