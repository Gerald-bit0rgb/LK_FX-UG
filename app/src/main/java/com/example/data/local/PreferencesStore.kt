package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.TimeUtils
import com.example.data.model.AiConnectionStatus
import com.example.data.model.AiProviderConfig
import com.example.data.model.AiProviderSlot
import com.example.data.model.BreakMethod
import com.example.data.model.MtfConfig
import com.example.data.model.SavedDrawing
import com.example.data.model.SmcConfig
import com.example.data.model.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.lkfxDataStore by preferencesDataStore(name = "lkfx_prefs")

data class ChartOverlaySettings(
    val showVolume: Boolean = true,
    val showSwings: Boolean = false,
    val showStructure: Boolean = true,
    val showFvg: Boolean = true,
    val showOrderBlocks: Boolean = true,
    val showRejectionBlocks: Boolean = true,
    val showBreakerBlocks: Boolean = true,
    val showLiquidity: Boolean = false,
    val showPremiumDiscount: Boolean = true,
    val showSessionLevels: Boolean = false
)

data class AppPreferences(
    val timezoneId: String = TimeUtils.DEFAULT_TIMEZONE_ID,
    val defaultSymbol: String = "BTCUSDT",
    val accountBalance: Double = 10_000.0,
    val riskPercent: Double = 1.0,
    val minRiskReward: Double = 2.0,
    val overlays: ChartOverlaySettings = ChartOverlaySettings(),
    val smcConfig: SmcConfig = SmcConfig(),
    val mtfConfig: MtfConfig = MtfConfig(),
    val notificationsEnabled: Boolean = true,
    val watchlistSymbols: Set<String> = emptySet()
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val TZ = stringPreferencesKey("timezone_id")
        val SYMBOL = stringPreferencesKey("default_symbol")
        val BALANCE = doublePreferencesKey("account_balance")
        val RISK_PCT = doublePreferencesKey("risk_percent")
        val MIN_RR = doublePreferencesKey("min_rr")
        val NOTIFS = booleanPreferencesKey("notifications_enabled")
        val WATCHLIST = stringSetPreferencesKey("signal_watchlist")
        val GUEST_DRAWINGS = stringPreferencesKey("guest_drawings_json")

        val OV_VOL = booleanPreferencesKey("ov_vol")
        val OV_SWINGS = booleanPreferencesKey("ov_swings")
        val OV_STRUCT = booleanPreferencesKey("ov_struct")
        val OV_FVG = booleanPreferencesKey("ov_fvg")
        val OV_OB = booleanPreferencesKey("ov_ob")
        val OV_RB = booleanPreferencesKey("ov_rb")
        val OV_BB = booleanPreferencesKey("ov_bb")
        val OV_LIQ = booleanPreferencesKey("ov_liq")
        val OV_PD = booleanPreferencesKey("ov_pd")
        val OV_SESS = booleanPreferencesKey("ov_sess")

        val EXT_BARS = intPreferencesKey("smc_ext_bars")
        val INT_BARS = intPreferencesKey("smc_int_bars")
        val BREAK_METHOD = stringPreferencesKey("smc_break_method")

        val MTF_DTF = stringPreferencesKey("mtf_dtf")
        val MTF_MTF = stringPreferencesKey("mtf_mtf")
        val MTF_ETF = stringPreferencesKey("mtf_etf")

        fun tauricUrl(slot: AiProviderSlot) = stringPreferencesKey("ai_${slot.id}_url")
        fun tauricModel(slot: AiProviderSlot) = stringPreferencesKey("ai_${slot.id}_model")
        fun tauricEnabled(slot: AiProviderSlot) = booleanPreferencesKey("ai_${slot.id}_enabled")
    }

    val preferencesFlow: Flow<AppPreferences> = context.lkfxDataStore.data.map { p ->
        val ext = (p[Keys.EXT_BARS] ?: 4).coerceIn(2, 10)
        val internal = (p[Keys.INT_BARS] ?: 2).coerceIn(1, 5)
        val bm = if (p[Keys.BREAK_METHOD] == BreakMethod.WICK.name) BreakMethod.WICK else BreakMethod.CANDLE_CLOSE
        val dtf = runCatching { Timeframe.valueOf(p[Keys.MTF_DTF] ?: Timeframe.H4.name) }.getOrDefault(Timeframe.H4)
        val mtf = runCatching { Timeframe.valueOf(p[Keys.MTF_MTF] ?: Timeframe.H1.name) }.getOrDefault(Timeframe.H1)
        val etf = runCatching { Timeframe.valueOf(p[Keys.MTF_ETF] ?: Timeframe.M15.name) }.getOrDefault(Timeframe.M15)
        val minRrVal = p[Keys.MIN_RR] ?: 2.0
        AppPreferences(
            timezoneId = p[Keys.TZ] ?: TimeUtils.DEFAULT_TIMEZONE_ID,
            defaultSymbol = p[Keys.SYMBOL] ?: "BTCUSDT",
            accountBalance = p[Keys.BALANCE] ?: 10_000.0,
            riskPercent = p[Keys.RISK_PCT] ?: 1.0,
            minRiskReward = minRrVal,
            notificationsEnabled = p[Keys.NOTIFS] ?: true,
            watchlistSymbols = p[Keys.WATCHLIST] ?: emptySet(),
            overlays = ChartOverlaySettings(
                showVolume = p[Keys.OV_VOL] ?: true,
                showSwings = false,
                showStructure = p[Keys.OV_STRUCT] ?: true,
                showFvg = p[Keys.OV_FVG] ?: true,
                showOrderBlocks = p[Keys.OV_OB] ?: true,
                showRejectionBlocks = p[Keys.OV_RB] ?: true,
                showBreakerBlocks = p[Keys.OV_BB] ?: true,
                showLiquidity = p[Keys.OV_LIQ] ?: false,
                showPremiumDiscount = p[Keys.OV_PD] ?: true,
                showSessionLevels = p[Keys.OV_SESS] ?: false
            ),
            smcConfig = SmcConfig(
                externalLeftBars = ext,
                externalRightBars = ext,
                internalLeftBars = internal,
                internalRightBars = internal,
                breakMethod = bm
            ),
            mtfConfig = MtfConfig(
                directionTf = dtf,
                middleTf = mtf,
                entryTf = etf,
                minRiskReward = minRrVal
            )
        )
    }

    val aiConfigsFlow: Flow<List<AiProviderConfig>> = context.lkfxDataStore.data.map { p ->
        listOf(
            AiProviderConfig(
                slot = AiProviderSlot.GEMINI,
                enabled = true,
                modelId = "gemini-4-hydrogen",
                lastStatus = AiConnectionStatus.READY
            )
        ) + listOf(AiProviderSlot.TAURIC_1, AiProviderSlot.TAURIC_2, AiProviderSlot.TAURIC_3).map { slot ->
            val url = p[Keys.tauricUrl(slot)].orEmpty()
            val model = p[Keys.tauricModel(slot)].orEmpty()
            val enabled = p[Keys.tauricEnabled(slot)] ?: false
            val configured = url.startsWith("https://") && model.isNotBlank()
            AiProviderConfig(
                slot = slot,
                enabled = enabled && configured,
                baseUrl = url,
                modelId = model,
                lastStatus = if (configured) AiConnectionStatus.CONFIGURED else AiConnectionStatus.NOT_CONFIGURED
            )
        }
    }

    suspend fun setTimezone(tzId: String) {
        context.lkfxDataStore.edit { it[Keys.TZ] = tzId }
    }

    suspend fun setDefaultSymbol(symbol: String) {
        context.lkfxDataStore.edit { it[Keys.SYMBOL] = symbol }
    }

    suspend fun setRiskDefaults(balance: Double, riskPct: Double, minRr: Double) {
        context.lkfxDataStore.edit {
            it[Keys.BALANCE] = balance.coerceAtLeast(10.0)
            it[Keys.RISK_PCT] = riskPct.coerceIn(0.1, 20.0)
            it[Keys.MIN_RR] = minRr.coerceIn(0.5, 20.0)
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.lkfxDataStore.edit { it[Keys.NOTIFS] = enabled }
    }

    suspend fun toggleWatchlistSymbol(symbol: String): Boolean {
        val clean = symbol.trim().uppercase()
        var added = false
        context.lkfxDataStore.edit { prefs ->
            val current = prefs[Keys.WATCHLIST] ?: emptySet()
            if (clean in current) {
                prefs[Keys.WATCHLIST] = current - clean
                added = false
            } else {
                prefs[Keys.WATCHLIST] = current + clean
                added = true
            }
        }
        return added
    }

    suspend fun updateOverlays(overlays: ChartOverlaySettings) {
        context.lkfxDataStore.edit {
            it[Keys.OV_VOL] = overlays.showVolume
            it[Keys.OV_SWINGS] = overlays.showSwings
            it[Keys.OV_STRUCT] = overlays.showStructure
            it[Keys.OV_FVG] = overlays.showFvg
            it[Keys.OV_OB] = overlays.showOrderBlocks
            it[Keys.OV_RB] = overlays.showRejectionBlocks
            it[Keys.OV_BB] = overlays.showBreakerBlocks
            it[Keys.OV_LIQ] = overlays.showLiquidity
            it[Keys.OV_PD] = overlays.showPremiumDiscount
            it[Keys.OV_SESS] = overlays.showSessionLevels
        }
    }

    suspend fun updateSmcConfig(extBars: Int, intBars: Int, method: BreakMethod) {
        context.lkfxDataStore.edit {
            it[Keys.EXT_BARS] = extBars.coerceIn(2, 10)
            it[Keys.INT_BARS] = intBars.coerceIn(1, 5)
            it[Keys.BREAK_METHOD] = method.name
        }
    }

    suspend fun updateMtfConfig(config: MtfConfig) {
        context.lkfxDataStore.edit {
            it[Keys.MTF_DTF] = config.directionTf.name
            it[Keys.MTF_MTF] = config.middleTf.name
            it[Keys.MTF_ETF] = config.entryTf.name
        }
    }

    suspend fun saveTauricEndpoint(slot: AiProviderSlot, baseUrl: String, modelId: String, enabled: Boolean) {
        context.lkfxDataStore.edit {
            it[Keys.tauricUrl(slot)] = baseUrl.trim()
            it[Keys.tauricModel(slot)] = modelId.trim()
            it[Keys.tauricEnabled(slot)] = enabled
        }
    }

    val guestDrawingsFlow: Flow<List<SavedDrawing>> = context.lkfxDataStore.data.map { p ->
        decodeDrawingsJson(p[Keys.GUEST_DRAWINGS])
    }

    suspend fun saveGuestDrawing(drawing: SavedDrawing) {
        val withId = if (drawing.id.isBlank()) drawing.copy(id = "local_${UUID.randomUUID()}") else drawing
        context.lkfxDataStore.edit { p ->
            val list = decodeDrawingsJson(p[Keys.GUEST_DRAWINGS]).toMutableList()
            list.add(0, withId)
            p[Keys.GUEST_DRAWINGS] = encodeDrawingsJson(list.take(100))
        }
    }

    suspend fun deleteGuestDrawing(drawingId: String) {
        context.lkfxDataStore.edit { p ->
            val list = decodeDrawingsJson(p[Keys.GUEST_DRAWINGS]).filterNot { it.id == drawingId }
            p[Keys.GUEST_DRAWINGS] = encodeDrawingsJson(list)
        }
    }

    private fun decodeDrawingsJson(raw: String?): List<SavedDrawing> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        SavedDrawing(
                            id = o.optString("id"),
                            symbol = o.optString("symbol"),
                            timeframe = o.optString("timeframe", "H1"),
                            drawingType = o.optString("drawingType", "HORIZONTAL_LINE"),
                            price1 = o.optDouble("price1", 0.0),
                            time1Ms = o.optLong("time1Ms", 0L),
                            price2 = if (o.has("price2") && !o.isNull("price2")) o.optDouble("price2") else null,
                            time2Ms = if (o.has("time2Ms") && !o.isNull("time2Ms")) o.optLong("time2Ms") else null,
                            colorHex = o.optLong("colorHex", 0xFF38BDF8),
                            label = o.optString("label"),
                            reversed = o.optBoolean("reversed", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeDrawingsJson(list: List<SavedDrawing>): String {
        val arr = JSONArray()
        list.forEach { d ->
            val obj = JSONObject().apply {
                put("id", d.id)
                put("symbol", d.symbol)
                put("timeframe", d.timeframe)
                put("drawingType", d.drawingType)
                put("price1", d.price1)
                put("time1Ms", d.time1Ms)
                d.price2?.let { put("price2", it) }
                d.time2Ms?.let { put("time2Ms", it) }
                put("colorHex", d.colorHex)
                put("label", d.label)
                put("reversed", d.reversed)
            }
            arr.put(obj)
        }
        return arr.toString()
    }
}
