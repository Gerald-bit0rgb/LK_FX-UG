package com.example.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.data.model.MarketBias
import com.example.data.model.TradePlan

object TradeCopyHelper {
    private const val MT5_PACKAGE = "net.metaquotes.metatrader5"

    fun copyPrice(context: Context, label: String, priceText: String) {
        copyText(context, label, priceText, "$label copied: $priceText")
    }

    fun copyFullSignal(context: Context, symbol: String, plan: TradePlan) {
        val text = formatFullSignal(symbol, plan)
        copyText(context, "$symbol Signal", text, "$symbol signal copied to clipboard")
    }

    fun formatFullSignal(symbol: String, plan: TradePlan): String {
        val side = if (plan.direction == MarketBias.BULLISH) "BUY" else "SELL"
        val entry = FormatUtils.formatPrice(plan.entryMid, symbol)
        val sl = FormatUtils.formatPrice(plan.stopLoss, symbol)
        val tp1 = FormatUtils.formatPrice(plan.takeProfit1, symbol)
        val tp2 = FormatUtils.formatPrice(plan.takeProfit2, symbol)
        val rr = FormatUtils.formatRatio(plan.riskRewardTp2)
        return "$symbol $side (${plan.timeframe})\nEntry: $entry\nSL: $sl\nTP1: $tp1\nTP2: $tp2\nR:R $rr"
    }

    fun copyText(context: Context, label: String, text: String, toastMessage: String? = null) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (!toastMessage.isNullOrBlank()) {
            Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
        }
    }

    fun openMetaTrader5(context: Context) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(MT5_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        } else {
            Toast.makeText(
                context,
                "MetaTrader 5 app not found — levels remain copied in clipboard.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
