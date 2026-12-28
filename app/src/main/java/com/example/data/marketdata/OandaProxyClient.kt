package com.example.data.marketdata

import android.util.Log
import com.example.BuildConfig
import com.example.data.model.Candle
import com.example.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

private const val TAG = "OandaProxyClient"

/**
 * Connects strictly to the user's server-side market-data backend proxy.
 * ZERO OANDA API tokens or account IDs are ever stored in or read by the Android APK.
 */
class OandaProxyClient(
    private val client: OkHttpClient,
    private val baseUrlOverride: String? = null
) {
    fun resolvedBaseUrl(): String? {
        val raw = (baseUrlOverride ?: BuildConfig.MARKET_DATA_BACKEND_URL).trim().trimEnd('/')
        if (raw.isEmpty()) return null
        if (!raw.startsWith("https://") && !raw.startsWith("http://10.0.2.2") && !raw.startsWith("http://localhost")) {
            Log.w(TAG, "Ignoring insecure non-HTTPS backend URL")
            return null
        }
        return raw
    }

    fun isConfigured(): Boolean = resolvedBaseUrl() != null

    fun resolvedWsUrl(): String? {
        val explicit = BuildConfig.MARKET_DATA_WS_URL.trim()
        if (explicit.startsWith("wss://") || explicit.startsWith("ws://10.0.2.2") || explicit.startsWith("ws://localhost")) {
            return explicit
        }
        val http = resolvedBaseUrl() ?: return null
        return when {
            http.startsWith("https://") -> "wss://${http.removePrefix("https://")}/ws"
            http.startsWith("http://") -> "ws://${http.removePrefix("http://")}/ws"
            else -> null
        }
    }

    suspend fun fetchQuotes(symbols: List<String>): Result<Map<String, NormalizedQuote>> = withContext(Dispatchers.IO) {
        val base = resolvedBaseUrl()
            ?: return@withContext Result.failure(
                IllegalStateException("Backend proxy not configured (OANDA token stays server-side)")
            )
        try {
            val query = if (symbols.isNotEmpty()) {
                "?symbols=" + URLEncoder.encode(symbols.joinToString(","), "UTF-8")
            } else ""
            val req = Request.Builder()
                .url("$base/api/quotes$query")
                .header("Accept", "application/json")
                .header("User-Agent", "LK_FX-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Backend proxy HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                val quotesObj = root.optJSONObject("quotes") ?: return@withContext Result.success(emptyMap())
                val now = System.currentTimeMillis()
                val out = mutableMapOf<String, NormalizedQuote>()
                quotesObj.keys().forEach { key ->
                    val obj = quotesObj.optJSONObject(key) ?: return@forEach
                    val q = parseNormalizedQuote(obj, now) ?: return@forEach
                    out[q.standardSymbol] = q
                }
                Result.success(out)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Backend proxy unreachable: ${e.javaClass.simpleName}"))
        }
    }

    suspend fun fetchCandles(
        symbol: String,
        timeframe: Timeframe,
        limit: Int = 180
    ): Result<HistoricalCandleSeries> = withContext(Dispatchers.IO) {
        val base = resolvedBaseUrl()
            ?: return@withContext Result.failure(
                IllegalStateException("Backend proxy not configured (OANDA token stays server-side)")
            )
        val route = InstrumentRegistry.routeFor(symbol)
            ?: return@withContext Result.failure(IllegalStateException("Unknown instrument: $symbol"))
        try {
            val encodedSym = URLEncoder.encode(route.standardSymbol, "UTF-8")
            val url = "$base/api/candles?symbol=$encodedSym&timeframe=${timeframe.code}&count=${limit.coerceIn(10, 500)}"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "LK_FX-Android/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Backend candles HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                val provider = runCatching { ProviderId.valueOf(root.optString("provider", "NONE")) }
                    .getOrDefault(ProviderId.NONE)
                val providerSym = root.optString("providerSymbol", route.standardSymbol)
                val isBackup = root.optBoolean("isBackup", false)
                val arr = root.optJSONArray("candles")
                    ?: return@withContext Result.failure(IllegalStateException("Empty candle array from backend"))
                val stepMs = timeframe.minutes.toLong() * 60_000L
                val parsed = ArrayList<Candle>(arr.length())
                for (i in 0 until arr.length()) {
                    val row = arr.getJSONObject(i)
                    val openMs = row.optLong("openTimeMs", 0L)
                    val o = row.optDouble("open")
                    val h = row.optDouble("high")
                    val l = row.optDouble("low")
                    val c = row.optDouble("close")
                    val v = row.optDouble("volume", 0.0)
                    val closed = row.optBoolean("closed", true)
                    if (openMs > 0L && !o.isNaN() && !h.isNaN() && !l.isNaN() && !c.isNaN() && h >= l) {
                        parsed += Candle(
                            openTimeMs = openMs,
                            closeTimeMs = openMs + stepMs - 1L,
                            open = o,
                            high = h,
                            low = l,
                            close = c,
                            volume = if (v.isNaN()) 0.0 else v,
                            closed = closed
                        )
                    }
                }
                val clean = CandleEngine.normalizeAndValidate(parsed)
                if (clean.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("No valid candles parsed from backend"))
                }
                val transitions = mutableListOf<ProviderTransition>()
                root.optJSONArray("transitions")?.let { tArr ->
                    for (i in 0 until tArr.length()) {
                        val t = tArr.optJSONObject(i) ?: continue
                        transitions += ProviderTransition(
                            timestampMs = t.optLong("timestampMs", 0L),
                            symbol = t.optString("symbol", route.standardSymbol),
                            fromProvider = runCatching { ProviderId.valueOf(t.optString("fromProvider")) }.getOrDefault(ProviderId.NONE),
                            toProvider = runCatching { ProviderId.valueOf(t.optString("toProvider")) }.getOrDefault(ProviderId.NONE),
                            reason = t.optString("reason", "")
                        )
                    }
                }
                Result.success(
                    HistoricalCandleSeries(
                        standardSymbol = route.standardSymbol,
                        providerSymbol = providerSym,
                        timeframe = timeframe,
                        provider = provider,
                        isBackup = isBackup,
                        fetchedAtMs = System.currentTimeMillis(),
                        candles = clean,
                        transitions = transitions
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Backend candles request failed: ${e.javaClass.simpleName}"))
        }
    }

    internal fun parseNormalizedQuote(obj: JSONObject, nowMs: Long): NormalizedQuote? {
        val sym = SymbolMapping.canonicalSymbol(obj.optString("symbol", ""))
        if (sym.isEmpty()) return null
        val route = InstrumentRegistry.routeFor(sym) ?: return null
        val provider = runCatching { ProviderId.valueOf(obj.optString("provider", "NONE")) }
            .getOrDefault(ProviderId.NONE)
        val status = runCatching { ConnectionStatus.valueOf(obj.optString("status", "DISCONNECTED")) }
            .getOrDefault(ConnectionStatus.DISCONNECTED)
        val bid = if (obj.has("bid") && !obj.isNull("bid")) obj.optDouble("bid") else null
        val ask = if (obj.has("ask") && !obj.isNull("ask")) obj.optDouble("ask") else null
        val mid = if (obj.has("mid") && !obj.isNull("mid")) obj.optDouble("mid") else null
        val ts = obj.optLong("timestampMs", nowMs)
        return PriceNormalizer.fromBidAskMid(
            standardSymbol = sym,
            providerSymbol = obj.optString("providerSymbol", sym),
            category = route.category,
            provider = provider,
            bid = bid,
            ask = ask,
            midOverride = mid,
            timestampMs = ts,
            isBackup = obj.optBoolean("isBackup", false),
            changePercent24h = if (obj.has("changePercent24h") && !obj.isNull("changePercent24h")) obj.optDouble("changePercent24h") else null,
            high24h = if (obj.has("high24h") && !obj.isNull("high24h")) obj.optDouble("high24h") else null,
            low24h = if (obj.has("low24h") && !obj.isNull("low24h")) obj.optDouble("low24h") else null,
            volume24h = if (obj.has("volume24h") && !obj.isNull("volume24h")) obj.optDouble("volume24h") else null,
            requestedStatus = status,
            statusDetail = obj.optString("statusDetail", "").takeIf { it.isNotBlank() },
            nowMs = nowMs
        )
    }
}
