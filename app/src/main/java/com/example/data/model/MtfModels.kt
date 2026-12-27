package com.example.data.model

enum class SetupStatus(val label: String) {
    WAITING("Waiting"),
    DEVELOPING("Developing"),
    CONFIRMED("Confirmed"),
    INVALIDATED("Invalidated"),
    NO_TRADE("No Trade")
}

data class MtfConfig(
    val directionTf: Timeframe = Timeframe.H4,
    val middleTf: Timeframe = Timeframe.H1,
    val entryTf: Timeframe = Timeframe.M15,
    val requirePdAlignment: Boolean = true,
    val requireMtfSweep: Boolean = false,
    val requireEtfConfirmation: Boolean = true,
    val minRiskReward: Double = 2.0
)

data class TimeframeRoleSummary(
    val roleLabel: String,
    val timeframe: Timeframe,
    val bias: MarketBias,
    val alignedWithDirection: Boolean,
    val keyPoints: List<String>
)

data class ValidationCheck(
    val title: String,
    val passed: Boolean,
    val detail: String,
    val required: Boolean = true
)

data class TradePlan(
    val symbol: String,
    val direction: MarketBias,
    val entryZoneLow: Double,
    val entryZoneHigh: Double,
    val entryMid: Double,
    val stopLoss: Double,
    val takeProfit: Double,
    val takeProfit1: Double = takeProfit,
    val takeProfit2: Double = takeProfit,
    val riskReward: Double,
    val riskRewardTp1: Double = riskReward,
    val riskRewardTp2: Double = riskReward,
    val invalidationLevel: Double,
    val timeframe: String,
    val evidence: List<String>,
    val invalidationReason: String,
    val atrBuffer: Double = 0.0,
    val spreadWarning: String? = null
)

data class MtfAnalysisResult(
    val symbol: String,
    val config: MtfConfig,
    val directionAnalysis: SmcAnalysisResult,
    val middleAnalysis: SmcAnalysisResult,
    val entryAnalysis: SmcAnalysisResult,
    val roleSummaries: List<TimeframeRoleSummary>,
    val validationChecks: List<ValidationCheck>,
    val status: SetupStatus,
    val tradePlan: TradePlan?,
    val bullishScenario: String,
    val bearishScenario: String,
    val missingConditions: List<String>,
    val generatedAtMs: Long
)

data class RiskConfig(
    val accountBalance: Double = 10_000.0,
    val riskPercent: Double = 1.0,
    val useFixedRisk: Boolean = false,
    val fixedRiskAmount: Double = 100.0,
    val minRiskReward: Double = 2.0,
    val maxDailyRiskPercent: Double = 3.0,
    val maxSimultaneousSetups: Int = 3
)

data class PositionSizeResult(
    val valid: Boolean,
    val riskAmount: Double,
    val stopDistance: Double,
    val units: Double?,
    val lots: Double?,
    val potentialReward: Double?,
    val riskReward: Double?,
    val warnings: List<String>
)
