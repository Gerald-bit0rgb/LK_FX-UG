package com.example.core

import java.util.Locale
import kotlin.math.abs

object FormatUtils {
    fun decimalsForSymbol(symbol: String): Int {
        val upper = symbol.uppercase(Locale.US)
        return when {
            upper.contains("JPY") -> 3
            upper.contains("XAU") || upper.contains("PAXG") -> 2
            upper.contains("XAG") -> 3
            upper in setOf("V75", "V50", "BOOM1000", "CRASH1000", "BOOM500", "CRASH500") -> 4
            upper in setOf("V25", "V10") -> 3
            upper in setOf("V100", "V75_1S", "V100_1S") -> 2
            upper == "STEP" -> 1
            upper in setOf(
                "EURUSD", "GBPUSD", "AUDUSD", "NZDUSD", "USDCAD", "USDCHF",
                "EURGBP", "EURCHF", "EURAUD", "GBPAUD", "AUDCAD", "AUDNZD", "GBPCHF"
            ) -> 5
            upper.endsWith("USDT") -> when {
                upper.startsWith("BTC") || upper.startsWith("ETH") || upper.startsWith("BNB") -> 2
                upper.startsWith("SOL") -> 2
                upper.startsWith("XRP") || upper.startsWith("ADA") || upper.startsWith("DOGE") -> 4
                else -> 4
            }
            else -> 2
        }
    }

    fun formatPrice(price: Double?, symbol: String): String {
        if (price == null || price.isNaN() || price.isInfinite()) return "N/A"
        val decimals = decimalsForSymbol(symbol)
        return String.format(Locale.US, "%.${decimals}f", price)
    }

    fun formatPercent(pct: Double?): String {
        if (pct == null || pct.isNaN() || pct.isInfinite()) return "N/A"
        val sign = if (pct >= 0) "+" else ""
        return String.format(Locale.US, "%s%.2f%%", sign, pct)
    }

    fun formatRatio(rr: Double?): String {
        if (rr == null || rr.isNaN() || rr.isInfinite() || rr <= 0.0) return "N/A"
        return String.format(Locale.US, "1:%.2f", rr)
    }

    fun formatCurrency(amount: Double?, currency: String = "USD"): String {
        if (amount == null || amount.isNaN() || amount.isInfinite()) return "N/A"
        val prefix = if (amount < 0) "-$" else if (amount > 0) "+$" else "$"
        return when (currency.uppercase(Locale.US)) {
            "USD" -> String.format(Locale.US, "%s%.2f", prefix, abs(amount))
            else -> String.format(Locale.US, "%+.2f %s", amount, currency)
        }
    }

    fun formatVolume(vol: Double?): String {
        if (vol == null || vol.isNaN() || vol <= 0.0) return "N/A"
        return when {
            vol >= 1_000_000_000 -> String.format(Locale.US, "%.2fB", vol / 1_000_000_000)
            vol >= 1_000_000 -> String.format(Locale.US, "%.2fM", vol / 1_000_000)
            vol >= 1_000 -> String.format(Locale.US, "%.1fK", vol / 1_000)
            else -> String.format(Locale.US, "%.2f", vol)
        }
    }

    fun maskApiKey(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return "Not configured"
        if (trimmed.length <= 6) return "••••••"
        return "••••••••${trimmed.takeLast(4)}"
    }
}
