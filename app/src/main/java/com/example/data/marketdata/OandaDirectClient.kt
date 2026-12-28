package com.example.data.marketdata

import com.example.data.model.Candle
import com.example.data.model.Instrument
import com.example.data.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Direct-from-device OANDA v20 HTTPS client using the user's own credentials stored
 * locally in Android Keystore-encrypted storage ($0, zero servers required).
 * Never logs API tokens, Account IDs, or Authorization headers.
 */
class OandaDirectClient(
    private val client: OkHttpClient,
    private val credentialStore: OandaCredentialStore? = null
) {
    private val streamClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(0, TimeUnit.SECONDS) // persistent NDJSON pricing stream
            .build()
    }

    fun isConfigured(): Boolean = currentCredentials() != null

    fun currentCredentials(): OandaDirectCredentials? {
        credentialStore?.load()?.let { return it }
        val tok = com.example.BuildConfig.OANDA_API_TOKEN.trim()
        val acct = com.example.BuildConfig.OANDA_ACCOUNT_ID.trim()
        if (tok.isEmpty() || acct.isEmpty()) return null
        val env = com.example.BuildConfig.OANDA_ENVIRONMENT.trim().ifEmpty { "practice" }
        return OandaDirectCredentials(
            apiToken = tok,
            accountId = acct,
            environment = if (env.equals("live", ignoreCase = true)) "live" else "practice"
        )
    }

    fun credentialSource(): String = when {
        credentialStore?.hasCredentials() == true -> "Device Keystore"
        com.example.BuildConfig.OANDA_API_TOKEN.isNotBlank() &&
            com.example.BuildConfig.OANDA_ACCOUNT_ID.isNotBlank() -> "GitHub Secret"
        else -> "Not Set"
    }

    /**
     * Validates user-entered OANDA credentials directly against OANDA's /instruments endpoint.
     * Returns the count of supported instruments on success without leaking secrets in errors.
     */
    suspend fun testConnection(
        apiToken: String,
        accountId: String,
        environment: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        val creds = OandaDirectCredentials(
            apiToken = apiToken.trim(),
            accountId = accountId.trim(),
            environment = if (environment.equals("live", ignoreCase = true)) "live" else "practice"
        )
        if (creds.apiToken.isEmpty() || creds.accountId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter both OANDA Account ID and API Token."))
        }
        try {
            val encodedAcct = URLEncoder.encode(creds.accountId, "UTF-8")
            val req = Request.Builder()
                .url("${creds.restBaseUrl}/v3/accounts/$encodedAcct/instruments")
                .header("Authorization", "Bearer ${creds.apiToken}")
                .header("Accept", "application/json")
                .header("Accept-Datetime-Format", "RFC3339")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            when (resp.code) {
                                401 -> "OANDA rejected the API token (HTTP 401). Check token & Practice/Live selection."
                                403 -> "OANDA denied access to this Account ID (HTTP 403)."
                                404 -> "OANDA Account ID not found on ${creds.environment} (HTTP 404)."
                                else -> "OANDA returned HTTP ${resp.code}."
                            }
                        )
                    )
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val count = root.optJSONArray("instruments")?.length() ?: 0
                Result.success(count)
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not reach OANDA (${e.javaClass.simpleName})."))
        }
    }

    suspend fun fetchQuotes(instruments: List<Instrument>): Result<Map<String, NormalizedQuote>> =
        withContext(Dispatchers.IO) {
            val creds = currentCredentials()
                ?: return@withContext Result.failure(IllegalStateException("OANDA credentials not set in Settings"))
            val mapped = instruments.mapNotNull { inst ->
                val sym = SymbolMapping.providerSymbol(inst.symbol, ProviderId.OANDA) ?: return@mapNotNull null
                sym to inst
            }.toMap()
            if (mapped.isEmpty()) return@withContext Result.success(emptyMap())

            try {
                val encodedAcct = URLEncoder.encode(creds.accountId, "UTF-8")
                val encodedSyms = URLEncoder.encode(mapped.keys.joinToString(","), "UTF-8")
                val req = Request.Builder()
                    .url("${creds.restBaseUrl}/v3/accounts/$encodedAcct/pricing?instruments=$encodedSyms")
                    .header("Authorization", "Bearer ${creds.apiToken}")
                    .header("Accept", "application/json")
                    .header("Accept-Datetime-Format", "RFC3339")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext Result.failure(IllegalStateException("OANDA pricing HTTP ${resp.code}"))
                    }
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val prices = root.optJSONArray("prices") ?: return@withContext Result.success(emptyMap())
                    val now = System.currentTimeMillis()
                    val out = mutableMapOf<String, NormalizedQuote>()
                    for (i in 0 until prices.length()) {
                        val obj = prices.getJSONObject(i)
                        val oandaSym = obj.optString("instrument", "")
                        val inst = mapped[oandaSym] ?: continue
                        val bid = obj.optJSONArray("bids")?.optJSONObject(0)?.optString("price")?.toDoubleOrNull()
                        val ask = obj.optJSONArray("asks")?.optJSONObject(0)?.optString("price")?.toDoubleOrNull()
                        val ts = parseRfc3339Millis(obj.optString("time", "")) ?: now
                        val tradeable = obj.optBoolean("tradeable", true)
                        out[inst.symbol] = PriceNormalizer.fromBidAskMid(
                            standardSymbol = inst.symbol,
                            providerSymbol = oandaSym,
                            category = inst.assetClass,
                            provider = ProviderId.OANDA,
                            bid = bid,
                            ask = ask,
                            timestampMs = ts,
                            isBackup = false,
                            requestedStatus = if (tradeable) ConnectionStatus.LIVE else ConnectionStatus.DELAYED,
                            statusDetail = if (tradeable) "OANDA Direct (${creds.environment})" else "OANDA market closed",
                            nowMs = now
                        )
                    }
                    Result.success(out)
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException("OANDA direct error: ${e.javaClass.simpleName}"))
            }
        }

    suspend fun fetchCandles(
        instrument: Instrument,
        timeframe: Timeframe,
        limit: Int = 180
    ): Result<HistoricalCandleSeries> = withContext(Dispatchers.IO) {
        val creds = currentCredentials()
            ?: return@withContext Result.failure(IllegalStateException("OANDA credentials not set in Settings"))
        val oandaSym = SymbolMapping.providerSymbol(instrument.symbol, ProviderId.OANDA)
            ?: return@withContext Result.failure(IllegalStateException("Instrument ${instrument.symbol} is not on OANDA"))
        val safeCount = limit.coerceIn(10, 500)
        val granularity = CandleEngine.oandaGranularity(timeframe)

        try {
            val encodedSym = URLEncoder.encode(oandaSym, "UTF-8")
            val url = "${creds.restBaseUrl}/v3/instruments/$encodedSym/candles?granularity=$granularity&count=$safeCount&price=M"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${creds.apiToken}")
                .header("Accept", "application/json")
                .header("Accept-Datetime-Format", "RFC3339")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("OANDA candles HTTP ${resp.code}"))
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val arr = root.optJSONArray("candles")
                    ?: return@withContext Result.failure(IllegalStateException("Empty candle array from OANDA"))
                val stepMs = timeframe.minutes.toLong() * 60_000L
                val parsed = ArrayList<Candle>(arr.length())
                for (i in 0 until arr.length()) {
                    val row = arr.getJSONObject(i)
                    val mid = row.optJSONObject("mid") ?: continue
                    val openMs = parseRfc3339Millis(row.optString("time", "")) ?: continue
                    val o = mid.optString("o").toDoubleOrNull() ?: continue
                    val h = mid.optString("h").toDoubleOrNull() ?: continue
                    val l = mid.optString("l").toDoubleOrNull() ?: continue
                    val c = mid.optString("c").toDoubleOrNull() ?: continue
                    val v = row.optDouble("volume", 0.0)
                    val complete = row.optBoolean("complete", true)
                    if (h >= l && o > 0.0 && c > 0.0) {
                        parsed += Candle(
                            openTimeMs = openMs,
                            closeTimeMs = openMs + stepMs - 1L,
                            open = o,
                            high = h,
                            low = l,
                            close = c,
                            volume = if (v.isNaN()) 0.0 else v,
                            closed = complete
                        )
                    }
                }
                val clean = CandleEngine.normalizeAndValidate(parsed)
                if (clean.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("No valid candles parsed from OANDA"))
                }
                Result.success(
                    HistoricalCandleSeries(
                        standardSymbol = instrument.symbol,
                        providerSymbol = oandaSym,
                        timeframe = timeframe,
                        provider = ProviderId.OANDA,
                        isBackup = false,
                        fetchedAtMs = System.currentTimeMillis(),
                        candles = clean
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException("OANDA candles error: ${e.javaClass.simpleName}"))
        }
    }

    /**
     * Opens a direct NDJSON HTTP pricing stream for a single chart instrument and emits
     * normalized live ticks on Dispatchers.IO. Cancelling the flow aborts the HTTP call cleanly.
     */
    fun streamLivePrice(instrument: Instrument): Flow<NormalizedQuote> = callbackFlow {
        val creds = currentCredentials()
        val oandaSym = SymbolMapping.providerSymbol(instrument.symbol, ProviderId.OANDA)
        if (creds == null || oandaSym == null) {
            close()
            return@callbackFlow
        }
        val encodedAcct = URLEncoder.encode(creds.accountId, "UTF-8")
        val encodedSym = URLEncoder.encode(oandaSym, "UTF-8")
        val req = Request.Builder()
            .url("${creds.streamBaseUrl}/v3/accounts/$encodedAcct/pricing/stream?instruments=$encodedSym")
            .header("Authorization", "Bearer ${creds.apiToken}")
            .header("Accept-Datetime-Format", "RFC3339")
            .build()

        var call: Call? = null
        val worker = Thread {
            try {
                call = streamClient.newCall(req)
                call?.execute()?.use { resp ->
                    if (!resp.isSuccessful) {
                        close(IllegalStateException("OANDA stream HTTP ${resp.code}"))
                        return@Thread
                    }
                    val bodyStream = resp.body?.byteStream() ?: run {
                        close(IllegalStateException("OANDA empty stream"))
                        return@Thread
                    }
                    BufferedReader(InputStreamReader(bodyStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val trimmed = line?.trim().orEmpty()
                            if (trimmed.isEmpty()) continue
                            val msg = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
                            if (msg.optString("type") == "PRICE") {
                                val bid = msg.optJSONArray("bids")?.optJSONObject(0)?.optString("price")?.toDoubleOrNull()
                                val ask = msg.optJSONArray("asks")?.optJSONObject(0)?.optString("price")?.toDoubleOrNull()
                                val ts = parseRfc3339Millis(msg.optString("time", "")) ?: System.currentTimeMillis()
                                val tradeable = msg.optBoolean("tradeable", true)
                                trySend(
                                    PriceNormalizer.fromBidAskMid(
                                        standardSymbol = instrument.symbol,
                                        providerSymbol = oandaSym,
                                        category = instrument.assetClass,
                                        provider = ProviderId.OANDA,
                                        bid = bid,
                                        ask = ask,
                                        timestampMs = ts,
                                        isBackup = false,
                                        requestedStatus = if (tradeable) ConnectionStatus.LIVE else ConnectionStatus.DELAYED,
                                        statusDetail = if (tradeable) "OANDA Direct Stream" else "OANDA market closed"
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Closing stream cleanly on cancel or network drop
            } finally {
                close()
            }
        }
        worker.isDaemon = true
        worker.name = "oanda-stream-${instrument.symbol}"
        worker.start()

        awaitClose {
            runCatching { call?.cancel() }
        }
    }

    private fun parseRfc3339Millis(raw: String): Long? {
        if (raw.isBlank()) return null
        // Trim nanoseconds to milliseconds for SimpleDateFormat compatibility (API 24+)
        val trimmed = raw.replace(Regex("(\\.\\d{3})\\d+"), "$1")
        return runCatching {
            val sdf = if (trimmed.contains('.')) {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.US)
            } else {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssX", Locale.US)
            }
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            sdf.parse(trimmed)?.time
        }.getOrNull()
    }
}
