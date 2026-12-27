package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class JournalTrade(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val direction: String = "LONG", // LONG | SHORT
    val status: String = "OPEN", // OPEN | WIN | LOSS | BREAKEVEN
    val entryPrice: Double = 0.0,
    val stopLoss: Double = 0.0,
    val takeProfit: Double = 0.0,
    val exitPrice: Double? = null,
    val positionSize: Double = 0.0,
    val riskPercent: Double = 1.0,
    val plannedRr: Double = 0.0,
    val actualPnl: Double? = null,
    val rMultiple: Double? = null,
    val sessionName: String = "London",
    val timeframe: String = "M15",
    val strategy: String = "SMC Liquidity Sweep",
    val setupNotes: String = "",
    val entryReason: String = "",
    val exitReason: String = "",
    val lessonsLearned: String = "",
    val emotionNotes: String = "",
    val followedRules: Boolean = true,
    val followedRisk: Boolean = true,
    val screenshotUri: String? = null,
    val signalId: String? = null,
    val entryTimeMs: Long = 0L,
    val exitTimeMs: Long? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PriceAlert(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val condition: String = "CROSS_ABOVE", // CROSS_ABOVE | CROSS_BELOW | PCT_MOVE | SESSION_HIGH | SESSION_LOW | PDH | PDL
    val targetValue: Double = 0.0,
    val timeframe: String = "M15",
    val status: String = "ACTIVE", // ACTIVE | TRIGGERED | PAUSED | EXPIRED
    val note: String = "",
    val lastTriggeredAtMs: Long? = null,
    val triggerPrice: Double? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SavedDrawing(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val timeframe: String = "H1",
    val drawingType: String = "HORIZONTAL_LINE",
    val price1: Double = 0.0,
    val time1Ms: Long = 0L,
    val price2: Double? = null,
    val time2Ms: Long? = null,
    val colorHex: Long = 0xFF38BDF8,
    val label: String = "",
    val reversed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SavedAnalysis(
    @DocumentId val id: String = "",
    val userId: String = "",
    val symbol: String = "",
    val directionTf: String = "H4",
    val middleTf: String = "H1",
    val entryTf: String = "M15",
    val bias: String = "UNCLEAR",
    val setupStatus: String = "NO_TRADE",
    val provider: String = "GEMINI",
    val entryPrice: Double? = null,
    val stopLoss: Double? = null,
    val takeProfit: Double? = null,
    val riskReward: Double? = null,
    val summary: String = "",
    val invalidation: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AppNotification(
    @DocumentId val id: String = "",
    val userId: String = "",
    val category: String = "ALERT", // ALERT | SIGNAL | AI | NEWS | SYSTEM
    val title: String = "",
    val message: String = "",
    val symbol: String = "",
    val unread: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
