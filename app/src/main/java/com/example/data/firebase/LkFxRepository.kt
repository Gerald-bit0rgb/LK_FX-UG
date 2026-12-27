package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.model.AppNotification
import com.example.data.model.JournalTrade
import com.example.data.model.PriceAlert
import com.example.data.model.SavedAnalysis
import com.example.data.model.SavedDrawing
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class LkFxRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun <T> observeUserCollection(
        collectionName: String,
        clazz: Class<T>,
        orderByField: String = "createdAt",
        descending: Boolean = true
    ): Flow<List<T>> = flow {
        val uid = requireUserId()
        val path = "users/$uid/$collectionName"
        val query = db.collection("users")
            .document(uid)
            .collection(collectionName)
            .orderBy(orderByField, if (descending) Query.Direction.DESCENDING else Query.Direction.ASCENDING)
        emitAll(
            query.snapshots()
                .map { snap ->
                    snap.toObjects(clazz, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeTrades(): Flow<List<JournalTrade>> =
        observeUserCollection("trades", JournalTrade::class.java)

    fun observeAlerts(): Flow<List<PriceAlert>> =
        observeUserCollection("alerts", PriceAlert::class.java)

    fun observeDrawings(): Flow<List<SavedDrawing>> =
        observeUserCollection("drawings", SavedDrawing::class.java)

    fun observeAnalyses(): Flow<List<SavedAnalysis>> =
        observeUserCollection("analyses", SavedAnalysis::class.java)

    fun observeNotifications(): Flow<List<AppNotification>> =
        observeUserCollection("notifications", AppNotification::class.java)

    // --- JOURNAL TRADES ---

    suspend fun addTrade(trade: JournalTrade): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/trades"
        return try {
            val uid = requireUserId()
            require(trade.symbol.isNotBlank() && trade.symbol.length <= 24) { "Invalid symbol" }
            require(trade.entryPrice >= 0.0 && trade.stopLoss >= 0.0 && trade.takeProfit >= 0.0) { "Prices must be non-negative" }
            val ref = db.collection("users").document(uid).collection("trades").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "symbol" to trade.symbol.uppercase().take(24),
                "direction" to if (trade.direction.equals("SHORT", true)) "SHORT" else "LONG",
                "status" to trade.status.takeIf { it in setOf("OPEN", "WIN", "LOSS", "BREAKEVEN") }.orEmpty().ifBlank { "OPEN" },
                "entryPrice" to trade.entryPrice,
                "stopLoss" to trade.stopLoss,
                "takeProfit" to trade.takeProfit,
                "exitPrice" to trade.exitPrice,
                "positionSize" to trade.positionSize.coerceAtLeast(0.0),
                "riskPercent" to trade.riskPercent.coerceIn(0.0, 100.0),
                "plannedRr" to trade.plannedRr.coerceAtLeast(0.0),
                "actualPnl" to trade.actualPnl,
                "rMultiple" to trade.rMultiple,
                "sessionName" to trade.sessionName.take(40),
                "timeframe" to trade.timeframe.take(10),
                "strategy" to trade.strategy.take(80),
                "setupNotes" to trade.setupNotes.take(1000),
                "entryReason" to trade.entryReason.take(1000),
                "exitReason" to trade.exitReason.take(1000),
                "lessonsLearned" to trade.lessonsLearned.take(1000),
                "emotionNotes" to trade.emotionNotes.take(500),
                "followedRules" to trade.followedRules,
                "followedRisk" to trade.followedRisk,
                "screenshotUri" to trade.screenshotUri?.take(1000),
                "signalId" to trade.signalId?.take(128),
                "entryTimeMs" to (if (trade.entryTimeMs > 0L) trade.entryTimeMs else System.currentTimeMillis()),
                "exitTimeMs" to trade.exitTimeMs,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTrade(tradeId: String, updates: Map<String, Any?>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/trades/$tradeId"
        return try {
            val uid = requireUserId()
            require(tradeId.isNotBlank()) { "Trade ID required" }
            val ref = db.collection("users").document(uid).collection("trades").document(tradeId)
            docPath = ref.path
            val safe = updates.toMutableMap().apply {
                remove("id")
                remove("userId")
                remove("createdAt")
                remove("signalId")
                this["updatedAt"] = FieldValue.serverTimestamp()
            }.filterValues { it != null }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTrade(tradeId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/trades/$tradeId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("trades").document(tradeId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- PRICE ALERTS ---

    suspend fun addAlert(alert: PriceAlert): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/alerts"
        return try {
            val uid = requireUserId()
            require(alert.symbol.isNotBlank()) { "Symbol required" }
            val ref = db.collection("users").document(uid).collection("alerts").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "symbol" to alert.symbol.uppercase().take(24),
                "condition" to alert.condition,
                "targetValue" to alert.targetValue.coerceAtLeast(0.0),
                "timeframe" to alert.timeframe.take(10),
                "status" to alert.status,
                "note" to alert.note.take(300),
                "lastTriggeredAtMs" to alert.lastTriggeredAtMs,
                "triggerPrice" to alert.triggerPrice,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateAlert(alertId: String, updates: Map<String, Any?>): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/alerts/$alertId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("alerts").document(alertId)
            docPath = ref.path
            val safe = updates.toMutableMap().apply {
                remove("id"); remove("userId"); remove("symbol"); remove("createdAt")
                this["updatedAt"] = FieldValue.serverTimestamp()
            }.filterValues { it != null }
            ref.update(safe).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteAlert(alertId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/alerts/$alertId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("alerts").document(alertId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- DRAWINGS ---

    suspend fun addDrawing(drawing: SavedDrawing): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/drawings"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("drawings").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "symbol" to drawing.symbol.uppercase().take(24),
                "timeframe" to drawing.timeframe.take(10),
                "drawingType" to drawing.drawingType,
                "price1" to drawing.price1.coerceAtLeast(0.0),
                "time1Ms" to drawing.time1Ms.coerceAtLeast(0L),
                "price2" to drawing.price2,
                "time2Ms" to drawing.time2Ms,
                "colorHex" to drawing.colorHex,
                "label" to drawing.label.take(120),
                "reversed" to drawing.reversed,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteDrawing(drawingId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/drawings/$drawingId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("drawings").document(drawingId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- ANALYSES ---

    suspend fun saveAnalysis(analysis: SavedAnalysis): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/analyses"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("analyses").document()
            docPath = ref.path
            val payload = mapOf<String, Any?>(
                "userId" to uid,
                "symbol" to analysis.symbol.uppercase().take(24),
                "directionTf" to analysis.directionTf.take(10),
                "middleTf" to analysis.middleTf.take(10),
                "entryTf" to analysis.entryTf.take(10),
                "bias" to analysis.bias.take(24),
                "setupStatus" to analysis.setupStatus.take(24),
                "provider" to analysis.provider.take(40),
                "entryPrice" to analysis.entryPrice,
                "stopLoss" to analysis.stopLoss,
                "takeProfit" to analysis.takeProfit,
                "riskReward" to analysis.riskReward,
                "summary" to analysis.summary.take(4000),
                "invalidation" to analysis.invalidation.take(1000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            ref.set(payload).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteAnalysis(analysisId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/analyses/$analysisId"
        return try {
            val uid = requireUserId()
            require(analysisId.isNotBlank()) { "Analysis ID required" }
            val ref = db.collection("users").document(uid).collection("analyses").document(analysisId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- NOTIFICATIONS ---

    suspend fun addNotification(category: String, title: String, message: String, symbol: String): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/notifications"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("notifications").document()
            docPath = ref.path
            val payload = mapOf(
                "userId" to uid,
                "category" to if (category in setOf("ALERT", "SIGNAL", "AI", "NEWS", "SYSTEM")) category else "SYSTEM",
                "title" to title.take(120).ifBlank { "LK_FX Notification" },
                "message" to message.take(800),
                "symbol" to symbol.take(24),
                "unread" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            ref.set(payload).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markNotificationRead(notificationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/notifications/$notificationId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("notifications").document(notificationId)
            docPath = ref.path
            ref.update(mapOf("unread" to false, "updatedAt" to FieldValue.serverTimestamp())).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markAllNotificationsRead(notificationIds: List<String>): Result<Unit> {
        if (notificationIds.isEmpty()) return Result.success(Unit)
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/notifications"
        return try {
            val uid = requireUserId()
            val col = db.collection("users").document(uid).collection("notifications")
            docPath = col.path
            notificationIds.filter { it.isNotBlank() }.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id ->
                    batch.update(col.document(id), mapOf("unread" to false, "updatedAt" to FieldValue.serverTimestamp()))
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteNotification(notificationId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/notifications/$notificationId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("notifications").document(notificationId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearNotifications(notificationIds: List<String>): Result<Unit> {
        if (notificationIds.isEmpty()) return Result.success(Unit)
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/notifications"
        return try {
            val uid = requireUserId()
            val col = db.collection("users").document(uid).collection("notifications")
            docPath = col.path
            notificationIds.filter { it.isNotBlank() }.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { id -> batch.delete(col.document(id)) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}
