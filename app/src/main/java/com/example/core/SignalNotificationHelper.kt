package com.example.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.MarketBias
import com.example.data.model.TradePlan

/**
 * Dispatches real Android system notifications for Watchlist BUY/SELL trade signals
 * (with Entry, SL, TP1, TP2) and triggered price alerts, respecting Android 13+ POST_NOTIFICATIONS.
 */
object SignalNotificationHelper {

    private const val CHANNEL_ID = "lkfx_trade_signals"
    private const val CHANNEL_NAME = "Trade Signals & Price Alerts"
    private const val CHANNEL_DESC = "Notifications when watchlist pairs trigger BUY/SELL Entry, SL, TP1, TP2 signals or price alerts."

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                    description = CHANNEL_DESC
                    enableVibration(true)
                }
                mgr.createNotificationChannel(channel)
            }
        }
    }

    fun notifyTradeSignal(
        context: Context,
        symbol: String,
        statusLabel: String,
        plan: TradePlan
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val isBuy = plan.direction == MarketBias.BULLISH
        val sideText = if (isBuy) "BUY / LONG" else "SELL / SHORT"
        val entry = FormatUtils.formatPrice(plan.entryMid, symbol)
        val sl = FormatUtils.formatPrice(plan.stopLoss, symbol)
        val tp1 = FormatUtils.formatPrice(plan.takeProfit1, symbol)
        val tp2 = FormatUtils.formatPrice(plan.takeProfit2, symbol)
        val rr2 = FormatUtils.formatRatio(plan.riskRewardTp2)

        val title = "$symbol · $sideText ($statusLabel)"
        val summary = "Entry: $entry | SL: $sl | TP1: $tp1 | TP2: $tp2"
        val expanded = buildString {
            appendLine("$sideText · ${plan.timeframe} · R:R $rr2")
            appendLine("Entry: $entry (${FormatUtils.formatPrice(plan.entryZoneLow, symbol)}–${FormatUtils.formatPrice(plan.entryZoneHigh, symbol)})")
            appendLine("SL: $sl")
            append("TP1: $tp1 (${FormatUtils.formatRatio(plan.riskRewardTp1)}) · TP2: $tp2 ($rr2)")
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            symbol.hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                ("sig_$symbol").hashCode(),
                notification
            )
        }
    }

    fun notifyPriceAlert(
        context: Context,
        symbol: String,
        title: String,
        message: String
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            ("alert_$symbol").hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                ("alert_${symbol}_${title.hashCode()}").hashCode(),
                notification
            )
        }
    }

    fun notifyLifecycleEvent(
        context: Context,
        symbol: String,
        milestoneLabel: String,
        livePrice: Double,
        plan: TradePlan
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val isBuy = plan.direction == MarketBias.BULLISH
        val side = if (isBuy) "BUY" else "SELL"
        val liveStr = FormatUtils.formatPrice(livePrice, symbol)
        val entryStr = FormatUtils.formatPrice(plan.entryMid, symbol)
        val slStr = FormatUtils.formatPrice(plan.stopLoss, symbol)
        val tp1Str = FormatUtils.formatPrice(plan.takeProfit1, symbol)
        val tp2Str = FormatUtils.formatPrice(plan.takeProfit2, symbol)

        val title = "$symbol $side · $milestoneLabel"
        val message = "Live: $liveStr | Entry: $entryStr | SL: $slStr | TP1: $tp1Str | TP2: $tp2Str"

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            ("life_$symbol").hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                ("life_${symbol}_${milestoneLabel.hashCode()}").hashCode(),
                notification
            )
        }
    }

    fun notifyOpenTradeMilestone(
        context: Context,
        tradeId: String,
        symbol: String,
        direction: String,
        milestoneLabel: String,
        livePrice: Double,
        entryPrice: Double,
        stopLoss: Double,
        takeProfit: Double
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannel(context)

        val liveStr = FormatUtils.formatPrice(livePrice, symbol)
        val entryStr = FormatUtils.formatPrice(entryPrice, symbol)
        val slStr = FormatUtils.formatPrice(stopLoss, symbol)
        val tpStr = FormatUtils.formatPrice(takeProfit, symbol)
        val title = "Journal $symbol $direction · $milestoneLabel"
        val message = "Live: $liveStr | Entry: $entryStr | SL: $slStr | TP: $tpStr"

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            ("trade_$tradeId").hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                ("trade_${tradeId}_${milestoneLabel.hashCode()}").hashCode(),
                notification
            )
        }
    }
}
