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
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val candleCache = ConcurrentHashMap<String, Pair<Long, List<Candle>>>()
    private val cacheTtlMs = 20_000L

    suspend fun fetchAllQuotes(): Map<String, MarketQuote> = withContext(Dispatchers.IO) {
        val result = mutableMapOf<String, MarketQuote>()
        val now = System.currentTimeMillis()

        // 1. Binance Public 24hr tickers (crypto + PAXGUSDT)
        try {
            val cryptoSymbols = SupportedInstruments.list.filter { it.provider == ProviderType.BINANCE_PUBLIC }
            val symbolsJson = cryptoSymbols.joinToString(",", "[", "]") { "\"${it.providerSymbol}\"" }
            val encoded = java.net.URLEncoder.encode(symbolsJson, "UTF-8")
            val req = Request.Builder()
                .url("https://api.binance.com/api/v3/ticker/24hr?symbols=$encoded")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val sym = obj.getString("symbol")
                        result[sym] = MarketQuote(
                            symbol = sym,
                            price = obj.optString("lastPrice").toDoubleOrNull(),
                            bid = obj.optString("bidPrice").toDoubleOrNull(),
                            ask = obj.optString("askPrice").toDoubleOrNull(),
                            spread = run {
                                val b = obj.optString("bidPrice").toDoubleOrNull()
                                val a = obj.optString("askPrice").toDoubleOrNull()
                                if (b != null && a != null && a >= b) a - b else null
                            },
                            changePercent24h = obj.optString("priceChangePercent").toDoubleOrNull(),
                            high24h = obj.optString("highPrice").toDoubleOrNull(),
                            low24h = obj.optString("lowPrice").toDoubleOrNull(),
                            volume24h = obj.optString("quoteVolume").toDoubleOrNull(),
                            providerName = ProviderType.BINANCE_PUBLIC.displayName,
                            feedStatus = FeedStatus.LIVE,
                            updatedAtMs = now
                        )
                    }
                } else {
                    Log.w(TAG, "Binance ticker HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Binance ticker fetch failed", e)
            SupportedInstruments.liveSymbols.forEach { inst ->
                result[inst.symbol] = MarketQuote(
                    symbol = inst.symbol,
                    providerName = ProviderType.BINANCE_PUBLIC.displayName,
                    feedStatus = FeedStatus.ERROR,
                    statusDetail = "Network error: ${e.localizedMessage ?: "unreachable"}"
                )
            }
        }

        // 2. Frankfurter ECB Daily FX reference rates
        try {
            val req = Request.Builder()
                .url("https://api.frankfurter.dev/v1/latest?base=USD&symbols=EUR,GBP,JPY,CHF,AUD,CAD,NZD")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val rates = obj.getJSONObject("rates")
                    val dateStr = obj.optString("date", "")
                    val fxPairs = mapOf(
                        "EURUSD" to rates.optDouble("EUR").let { if (it > 0) 1.0 / it else null },
                        "GBPUSD" to rates.optDouble("GBP").let { if (it > 0) 1.0 / it else null },
                        "AUDUSD" to rates.optDouble("AUD").let { if (it > 0) 1.0 / it else null },
                        "NZDUSD" to rates.optDouble("NZD").let { if (it > 0) 1.0 / it else null },
                        "USDJPY" to rates.optDouble("JPY").takeIf { !it.isNaN() && it > 0 },
                        "USDCHF" to rates.optDouble("CHF").takeIf { !it.isNaN() && it > 0 },
                        "USDCAD" to rates.optDouble("CAD").takeIf { !it.isNaN() && it > 0 }
                    )
                    fxPairs.forEach { (sym, px) ->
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
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frankfurter FX fetch failed: ${e.message}")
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
                try {
                    val url = "https://api.binance.com/api/v3/klines?symbol=${instrument.providerSymbol}&interval=${timeframe.binanceInterval}&limit=$limit"
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            return@withContext Result.failure(IllegalStateException("Binance HTTP ${resp.code}"))
                        }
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
                        candleCache[cacheKey] = now to clean
                        Result.success(clean)
                    }
                } catch (e: Exception) {
                    if (cached != null) return@withContext Result.success(cached.second)
                    Result.failure(e)
                }
            }

            ProviderType.FRANKFURTER_ECB -> {
                if (timeframe !in instrument.supportedTimeframes) {
                    return@withContext Result.failure(
                        IllegalStateException("${instrument.symbol} via Frankfurter ECB provides daily reference closes only (D1/W1).")
                    )
                }
                try {
                    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    val startDate = fmt.format(Date(now - 180L * 86_400_000L))
                    val base = instrument.symbol.take(3)
                    val quote = instrument.symbol.drop(3)
                    val url = "https://api.frankfurter.dev/v1/$startDate..?base=$base&symbols=$quote"
                    val req = Request.Builder().url(url).build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            return@withContext Result.failure(IllegalStateException("Frankfurter HTTP ${resp.code}"))
                        }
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
                        candleCache[cacheKey] = now to clean
                        Result.success(clean)
                    }
                } catch (e: Exception) {
                    if (cached != null) return@withContext Result.success(cached.second)
                    Result.failure(e)
                }
            }

            ProviderType.UNAVAILABLE -> {
                Result.failure(IllegalStateException(instrument.note ?: "No free public intraday provider configured for ${instrument.symbol}."))
            }
        }
    }

    /**
     * Real Binance public WebSocket stream for live candle updates.
     */
    fun streamLiveCandle(instrument: Instrument, timeframe: Timeframe): Flow<Candle> = callbackFlow {
        if (instrument.provider != ProviderType.BINANCE_PUBLIC) {
            close()
            return@callbackFlow
        }
        val streamName = "${instrument.providerSymbol.lowercase(Locale.US)}@kline_${timeframe.binanceInterval}"
        val req = Request.Builder().url("wss://stream.binance.com:9443/ws/$streamName").build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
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
                Log.w(TAG, "WS stream error for ${instrument.symbol}: ${t.message}")
            }
        })
        awaitClose { ws.close(1000, "Screen closed") }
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
