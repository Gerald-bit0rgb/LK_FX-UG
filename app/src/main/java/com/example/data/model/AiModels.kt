package com.example.data.model

enum class AiProviderSlot(val id: String, val displayName: String, val subtitle: String) {
    GEMINI("GEMINI", "Google Gemini", "Firebase AI Logic · gemini-4-hydrogen"),
    TAURIC_1("TAURIC_1", "Tauric AI 1", "Custom OpenAI-compatible endpoint"),
    TAURIC_2("TAURIC_2", "Tauric AI 2", "Custom OpenAI-compatible endpoint"),
    TAURIC_3("TAURIC_3", "Tauric AI 3", "Custom OpenAI-compatible endpoint")
}

enum class AiConnectionStatus(val label: String) {
    READY("Ready"),
    CONNECTED("Verified"),
    CONFIGURED("Configured"),
    NOT_CONFIGURED("Not Configured"),
    ERROR("Error"),
    UNAVAILABLE("Unavailable")
}

data class AiProviderConfig(
    val slot: AiProviderSlot,
    val enabled: Boolean = slot == AiProviderSlot.GEMINI,
    val baseUrl: String = "",
    val modelId: String = "",
    val apiKey: String = "", // Never displayed unmasked or logged
    val lastStatus: AiConnectionStatus = if (slot == AiProviderSlot.GEMINI) AiConnectionStatus.READY else AiConnectionStatus.NOT_CONFIGURED,
    val lastLatencyMs: Long = 0L,
    val lastError: String? = null
)

data class AiAnalysisReport(
    val providerName: String,
    val modelName: String,
    val marketDirection: String,
    val htfContext: String,
    val mtfContext: String,
    val etfContext: String,
    val keyLiquidity: String,
    val relevantPois: String,
    val tradeDirection: String,
    val entryRegion: String,
    val stopLoss: String,
    val takeProfit: String,
    val takeProfit1: String = "N/A",
    val takeProfit2: String = takeProfit,
    val riskReward: String,
    val supportingEvidence: List<String>,
    val conflictingEvidence: List<String>,
    val missingConfirmations: List<String>,
    val invalidatingConditions: List<String>,
    val confidenceAssessment: String,
    val explanation: String,
    val executionTimeMs: Long,
    val disagreesWithEngine: Boolean = false,
    val engineComparisonNote: String = ""
)

data class AiProviderRunResult(
    val slot: AiProviderSlot,
    val success: Boolean,
    val report: AiAnalysisReport? = null,
    val error: String? = null,
    val latencyMs: Long = 0L
)

data class AiChatMessage(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val timestampMs: Long,
    val providerLabel: String = "Gemini"
)
