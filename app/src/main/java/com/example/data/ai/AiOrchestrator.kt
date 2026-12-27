package com.example.data.ai

import android.util.Log
import com.example.core.FormatUtils
import com.example.data.model.AiAnalysisReport
import com.example.data.model.AiProviderConfig
import com.example.data.model.AiProviderRunResult
import com.example.data.model.AiProviderSlot
import com.example.data.model.MtfAnalysisResult
import com.example.data.model.SmcAnalysisResult
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "AiOrchestrator"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val SYSTEM_TRADING_RULES = """
You are the LK_FX institutional SMC/ICT analysis interpreter.
The deterministic technical engine is the source of truth for candle prices, swing levels, BOS, CHOCH, MSS, FVGs, Order Blocks, and liquidity sweeps.
Never invent prices, candles, economic news, or unprovided market data.
Never promise profits or describe setups as guaranteed outcomes.
Always compare bullish and bearish evidence, identify missing confirmations, and clearly state invalidation levels.
If the deterministic engine says NO_TRADE or RANGING, explain why patience is warranted.
"""

/**
 * Multi-AI Orchestration Engine:
 * - Primary: Google Gemini via Firebase AI Logic (gemini-4-hydrogen LOW -> gemini-3.5-flash-lite MINIMAL failover).
 * - Optional: 3 configurable Tauric AI OpenAI-compatible slots (API keys held strictly in memory for the session, never logged or hardcoded).
 */
class AiOrchestrator {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "marketDirection" to Schema.enumeration(listOf("BULLISH", "BEARISH", "RANGING", "NO_TRADE"), "Interpreted market direction"),
            "htfContext" to Schema.string("Higher-timeframe structure interpretation"),
            "mtfContext" to Schema.string("Middle-timeframe liquidity and POI interpretation"),
            "etfContext" to Schema.string("Entry-timeframe confirmation assessment"),
            "keyLiquidity" to Schema.string("Important BSL/SSL and sweeps referenced in engine data"),
            "relevantPois" to Schema.string("Relevant FVGs and Order Blocks from engine data"),
            "tradeDirection" to Schema.enumeration(listOf("LONG", "SHORT", "WAIT", "NO_TRADE"), "Suggested directional stance"),
            "entryRegion" to Schema.string("Chart-grounded entry zone or 'N/A'"),
            "stopLoss" to Schema.string("Invalidating stop loss price or 'N/A'"),
            "takeProfit1" to Schema.string("First liquidity take profit target (TP1) price or 'N/A'"),
            "takeProfit2" to Schema.string("Final liquidity take profit target (TP2) price or 'N/A'"),
            "takeProfit" to Schema.string("Primary take profit price (same as takeProfit2) or 'N/A'"),
            "riskReward" to Schema.string("Risk to reward ratio or 'N/A'"),
            "supportingEvidence" to Schema.array(Schema.string(), "Bullet list of supporting facts"),
            "conflictingEvidence" to Schema.array(Schema.string(), "Bullet list of conflicting facts"),
            "missingConfirmations" to Schema.array(Schema.string(), "Confirmations still missing"),
            "invalidatingConditions" to Schema.array(Schema.string(), "Conditions that invalidate the idea"),
            "confidenceAssessment" to Schema.string("Low / Moderate / High with transparent rationale"),
            "explanation" to Schema.string("Concise synthesis explaining the analysis and risks")
        )
    )

    private fun structuredConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun chatConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = structuredConfig(ThinkingLevel.LOW),
            systemInstruction = content { text(SYSTEM_TRADING_RULES) }
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = structuredConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content { text(SYSTEM_TRADING_RULES) }
        )
    }

    private val primaryChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = chatConfig(ThinkingLevel.LOW),
            systemInstruction = content { text(SYSTEM_TRADING_RULES) }
        )
    }

    private val fallbackChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = chatConfig(ThinkingLevel.MINIMAL),
            systemInstruction = content { text(SYSTEM_TRADING_RULES) }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel, String) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, "gemini-4-hydrogen") }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, "gemini-3.5-flash-lite") }
    }

    suspend fun analyzeWithGemini(mtf: MtfAnalysisResult): AiProviderRunResult {
        val start = System.currentTimeMillis()
        val prompt = buildEvidencePrompt(mtf)
        return try {
            val (jsonStr, usedModel) = runWithFallback(primaryAnalysisModel, fallbackAnalysisModel) { model, name ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString() to name
            }
            if (jsonStr.isBlank()) {
                return AiProviderRunResult(AiProviderSlot.GEMINI, false, error = "Gemini returned an empty response.", latencyMs = System.currentTimeMillis() - start)
            }
            val latency = System.currentTimeMillis() - start
            val report = parseReportJson(jsonStr, "Google Gemini", usedModel, latency, mtf.directionAnalysis.bias.name)
            AiProviderRunResult(AiProviderSlot.GEMINI, true, report = report, latencyMs = latency)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini analysis timed out", e)
            AiProviderRunResult(AiProviderSlot.GEMINI, false, error = "Analysis timed out. Please retry.", latencyMs = System.currentTimeMillis() - start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini analysis failed", e)
            AiProviderRunResult(AiProviderSlot.GEMINI, false, error = e.localizedMessage ?: "Gemini analysis failed.", latencyMs = System.currentTimeMillis() - start)
        }
    }

    suspend fun analyzeWithTauric(
        config: AiProviderConfig,
        sessionApiKey: String,
        mtf: MtfAnalysisResult
    ): AiProviderRunResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        if (config.baseUrl.isBlank() || !config.baseUrl.startsWith("https://") || config.modelId.isBlank() || sessionApiKey.isBlank()) {
            return@withContext AiProviderRunResult(
                slot = config.slot,
                success = false,
                error = "${config.slot.displayName} is not configured (requires HTTPS base URL, model ID, and session API key)."
            )
        }
        try {
            val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
            val reqJson = JSONObject().apply {
                put("model", config.modelId)
                put("temperature", 0.2)
                put("response_format", JSONObject().put("type", "json_object"))
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", SYSTEM_TRADING_RULES + " Respond with raw JSON containing keys: marketDirection, htfContext, mtfContext, etfContext, keyLiquidity, relevantPois, tradeDirection, entryRegion, stopLoss, takeProfit1, takeProfit2, takeProfit, riskReward, supportingEvidence, conflictingEvidence, missingConfirmations, invalidatingConditions, confidenceAssessment, explanation."))
                    put(JSONObject().put("role", "user").put("content", buildEvidencePrompt(mtf)))
                })
            }
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $sessionApiKey")
                .header("Content-Type", "application/json")
                .post(reqJson.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                val latency = System.currentTimeMillis() - start
                if (!resp.isSuccessful) {
                    return@withContext AiProviderRunResult(config.slot, false, error = "Provider HTTP ${resp.code}", latencyMs = latency)
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val contentText = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                val report = parseReportJson(contentText, config.slot.displayName, config.modelId, latency, mtf.directionAnalysis.bias.name)
                AiProviderRunResult(config.slot, true, report = report, latencyMs = latency)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Tauric request failed for ${config.slot.displayName}", e)
            AiProviderRunResult(config.slot, false, error = e.localizedMessage ?: "Connection failed", latencyMs = System.currentTimeMillis() - start)
        }
    }

    suspend fun askChartQuestion(
        question: String,
        smcContext: SmcAnalysisResult,
        mtfContext: MtfAnalysisResult?,
        history: List<Pair<Boolean, String>>,
        onStreamChunk: (String) -> Unit
    ): Result<String> {
        return try {
            val ctxHeader = buildString {
                appendLine("Current Chart Context:")
                appendLine("Symbol: ${smcContext.symbol} | Timeframe: ${smcContext.timeframe} | Price: ${FormatUtils.formatPrice(smcContext.currentPrice, smcContext.symbol)}")
                appendLine("Bias: ${smcContext.bias.label} | Consolidation: ${smcContext.consolidation}")
                appendLine("Summary: ${smcContext.summaryExplanation}")
                smcContext.latestBos?.let { appendLine("Latest BOS: ${it.explanation}") }
                smcContext.latestChoch?.let { appendLine("Latest CHOCH: ${it.explanation}") }
                smcContext.premiumDiscount?.let {
                    appendLine("P/D Range: High ${FormatUtils.formatPrice(it.swingHigh, smcContext.symbol)}, Low ${FormatUtils.formatPrice(it.swingLow, smcContext.symbol)}, EQ ${FormatUtils.formatPrice(it.equilibrium, smcContext.symbol)}, Zone ${it.zoneLabel} (${it.rangePercent.toInt()}%)")
                }
                if (mtfContext != null) {
                    appendLine("MTF Status: ${mtfContext.status.label} (${mtfContext.config.directionTf.code}->${mtfContext.config.middleTf.code}->${mtfContext.config.entryTf.code})")
                    if (mtfContext.missingConditions.isNotEmpty()) {
                        appendLine("Missing: ${mtfContext.missingConditions.joinToString("; ")}")
                    }
                }
                appendLine("User question: $question")
            }

            val chatHistory = history.takeLast(6).map { (fromUser, text) ->
                content(if (fromUser) "user" else "model") { text(text) }
            }

            val reply = runWithFallback(primaryChatModel, fallbackChatModel) { model, _ ->
                val chat = model.startChat(history = chatHistory)
                val acc = StringBuilder()
                chat.sendMessageStream(ctxHeader).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        acc.append(delta)
                        onStreamChunk(acc.toString())
                    }
                }
                acc.toString()
            }
            if (reply.isBlank()) Result.failure(IllegalStateException("Empty reply received.")) else Result.success(reply)
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("AI request timed out. Please retry."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Chart Q&A failed", e)
            Result.failure(e)
        }
    }

    private fun buildEvidencePrompt(mtf: MtfAnalysisResult): String = buildString {
        val s = mtf.symbol
        appendLine("Analyze this deterministic SMC/ICT multi-timeframe market snapshot for $s:")
        appendLine("Timeframes: DTF=${mtf.config.directionTf.code}, MTF=${mtf.config.middleTf.code}, ETF=${mtf.config.entryTf.code}")
        appendLine("Current Price: ${FormatUtils.formatPrice(mtf.entryAnalysis.currentPrice, s)}")
        appendLine("Engine Setup Status: ${mtf.status.label}")
        appendLine()
        appendLine("DTF (${mtf.config.directionTf.code}): ${mtf.directionAnalysis.summaryExplanation}")
        mtf.directionAnalysis.structureEvents.takeLast(3).forEach { appendLine("  - ${it.explanation}") }
        appendLine("MTF (${mtf.config.middleTf.code}): ${mtf.middleAnalysis.summaryExplanation}")
        mtf.middleAnalysis.sweeps.takeLast(2).forEach { appendLine("  - ${it.explanation}") }
        appendLine("ETF (${mtf.config.entryTf.code}): ${mtf.entryAnalysis.summaryExplanation}")
        mtf.entryAnalysis.structureEvents.takeLast(3).forEach { appendLine("  - ${it.explanation}") }
        mtf.tradePlan?.let {
            appendLine()
            appendLine("Chart-grounded Trade Plan: ${it.direction.label} Entry ${FormatUtils.formatPrice(it.entryZoneLow, s)}–${FormatUtils.formatPrice(it.entryZoneHigh, s)} (mid ${FormatUtils.formatPrice(it.entryMid, s)}), SL ${FormatUtils.formatPrice(it.stopLoss, s)}, TP1 ${FormatUtils.formatPrice(it.takeProfit1, s)} (${FormatUtils.formatRatio(it.riskRewardTp1)}), TP2 ${FormatUtils.formatPrice(it.takeProfit2, s)} (${FormatUtils.formatRatio(it.riskRewardTp2)})")
        }
        if (mtf.missingConditions.isNotEmpty()) {
            appendLine("Missing Required Conditions: ${mtf.missingConditions.joinToString("; ")}")
        }
    }

    private fun parseReportJson(
        jsonString: String,
        providerName: String,
        modelName: String,
        latencyMs: Long,
        engineBias: String
    ): AiAnalysisReport {
        val json = JSONObject(jsonString)
        fun arrList(key: String): List<String> {
            val a = json.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }
        }
        val aiDir = json.optString("marketDirection", "RANGING").uppercase()
        val disagrees = (engineBias == "BULLISH" && aiDir == "BEARISH") ||
            (engineBias == "BEARISH" && aiDir == "BULLISH")
        val note = if (disagrees) {
            "AI stance ($aiDir) disagrees with deterministic engine bias ($engineBias). Review underlying structure events before acting."
        } else {
            "Aligned or neutral relative to deterministic engine ($engineBias)."
        }

        val tp2Val = json.optString("takeProfit2").takeIf { it.isNotBlank() && it != "N/A" }
            ?: json.optString("takeProfit", "N/A")
        val tp1Val = json.optString("takeProfit1", "N/A")
        return AiAnalysisReport(
            providerName = providerName,
            modelName = modelName,
            marketDirection = aiDir,
            htfContext = json.optString("htfContext"),
            mtfContext = json.optString("mtfContext"),
            etfContext = json.optString("etfContext"),
            keyLiquidity = json.optString("keyLiquidity"),
            relevantPois = json.optString("relevantPois"),
            tradeDirection = json.optString("tradeDirection", "NO_TRADE"),
            entryRegion = json.optString("entryRegion", "N/A"),
            stopLoss = json.optString("stopLoss", "N/A"),
            takeProfit = tp2Val,
            takeProfit1 = tp1Val,
            takeProfit2 = tp2Val,
            riskReward = json.optString("riskReward", "N/A"),
            supportingEvidence = arrList("supportingEvidence"),
            conflictingEvidence = arrList("conflictingEvidence"),
            missingConfirmations = arrList("missingConfirmations"),
            invalidatingConditions = arrList("invalidatingConditions"),
            confidenceAssessment = json.optString("confidenceAssessment"),
            explanation = json.optString("explanation"),
            executionTimeMs = latencyMs,
            disagreesWithEngine = disagrees,
            engineComparisonNote = note
        )
    }
}
