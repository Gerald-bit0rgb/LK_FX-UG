package com.example.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.PreferencesStore
import com.example.data.model.MtfConfig
import com.example.data.model.ProviderType
import com.example.data.model.SetupStatus
import com.example.data.model.SupportedInstruments
import com.example.data.network.MarketDataService
import com.example.domain.engine.MtfEngine
import com.example.domain.engine.SmcEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Periodic Android WorkManager task that monitors the user's Signal Watchlist in the background
 * (every 15 minutes with network connectivity) and fires BUY/SELL + Entry/SL/TP1/TP2 notifications
 * even when LK_FX is closed.
 */
class WatchlistSignalWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefsStore = PreferencesStore(applicationContext)
        val prefs = prefsStore.preferencesFlow.first()
        if (!prefs.notificationsEnabled || prefs.watchlistSymbols.isEmpty()) {
            return Result.success()
        }
        if (!SignalNotificationHelper.hasNotificationPermission(applicationContext)) {
            return Result.success()
        }

        val service = MarketDataService()
        val cfg = MtfConfig(minRiskReward = prefs.minRiskReward)
        val smcCfg = prefs.smcConfig
        val dedupPrefs = applicationContext.getSharedPreferences(PREF_DEDUP, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val quotes = runCatching { service.fetchAllQuotes() }.getOrDefault(emptyMap())

        for (sym in prefs.watchlistSymbols) {
            val inst = SupportedInstruments.bySymbol(sym)
            if (inst.provider != ProviderType.BINANCE_PUBLIC &&
                inst.provider != ProviderType.DERIV_PUBLIC &&
                inst.provider != ProviderType.TWELVE_DATA
            ) continue

            val d = service.fetchCandles(inst, cfg.directionTf, 120).getOrNull() ?: continue
            val m = service.fetchCandles(inst, cfg.middleTf, 120).getOrNull() ?: continue
            val e = service.fetchCandles(inst, cfg.entryTf, 120).getOrNull() ?: continue

            val res = MtfEngine.analyze(
                symbol = inst.symbol,
                config = cfg,
                dtf = SmcEngine.analyze(inst.symbol, cfg.directionTf.code, d, smcCfg),
                mtf = SmcEngine.analyze(inst.symbol, cfg.middleTf.code, m, smcCfg),
                etf = SmcEngine.analyze(inst.symbol, cfg.entryTf.code, e, smcCfg),
                quote = quotes[inst.symbol]
            )

            val plan = res.tradePlan ?: continue
            if (res.status != SetupStatus.CONFIRMED && res.status != SetupStatus.DEVELOPING) continue

            val fingerprint = "${plan.direction.name}_${FormatUtils.formatPrice(plan.entryMid, sym)}_${FormatUtils.formatPrice(plan.stopLoss, sym)}_${FormatUtils.formatPrice(plan.takeProfit1, sym)}"
            val lastFp = dedupPrefs.getString("fp_$sym", null)
            val lastAt = dedupPrefs.getLong("ts_$sym", 0L)
            if (lastFp == fingerprint || (now - lastAt) < 30 * 60_000L) {
                continue
            }
            dedupPrefs.edit()
                .putString("fp_$sym", fingerprint)
                .putLong("ts_$sym", now)
                .apply()

            val statusLabel = when (res.status) {
                SetupStatus.CONFIRMED -> "Confirmed ${plan.direction.label} Signal"
                SetupStatus.DEVELOPING -> "Developing ${plan.direction.label} Setup"
                else -> res.status.label
            }

            SignalNotificationHelper.notifyTradeSignal(
                context = applicationContext,
                symbol = sym,
                statusLabel = statusLabel,
                plan = plan
            )
            delay(200L)
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "lkfx_watchlist_background_monitor"
        private const val PREF_DEDUP = "lkfx_worker_signal_dedup"

        fun syncSchedule(context: Context, enabled: Boolean, hasWatchlist: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled || !hasWatchlist) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<WatchlistSignalWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
