package com.example

import com.example.data.marketdata.CandleEngine
import com.example.data.marketdata.ConnectionStatus
import com.example.data.marketdata.DataFreshness
import com.example.data.marketdata.FailoverManager
import com.example.data.marketdata.HealthConfig
import com.example.data.marketdata.HistoricalDataManager
import com.example.data.marketdata.InstrumentRegistry
import com.example.data.marketdata.PriceNormalizer
import com.example.data.marketdata.ProviderHealthMonitor
import com.example.data.marketdata.ProviderId
import com.example.data.marketdata.SymbolMapping
import com.example.data.model.AssetClass
import com.example.data.model.Candle
import com.example.data.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiProviderRoutingTest {

    @Test
    fun instrumentRegistryEnforcesPriorityRules() {
        val eur = InstrumentRegistry.routeFor("EUR/USD")!!
        assertEquals("EURUSD", eur.standardSymbol)
        assertEquals(ProviderId.OANDA, eur.primaryProvider)
        assertEquals(ProviderId.DERIV, eur.secondaryProvider)
        assertEquals("EUR_USD", eur.mappingFor(ProviderId.OANDA)?.providerSymbol)
        assertEquals("frxEURUSD", eur.mappingFor(ProviderId.DERIV)?.providerSymbol)

        val xau = InstrumentRegistry.routeFor("XAU_USD")!!
        assertEquals(ProviderId.OANDA, xau.primaryProvider)
        assertEquals(ProviderId.DERIV, xau.secondaryProvider)
        assertEquals("XAU_USD", xau.mappingFor(ProviderId.OANDA)?.providerSymbol)

        val nas = InstrumentRegistry.routeFor("QQQ")!!
        assertEquals("NAS100", nas.standardSymbol)
        assertEquals(ProviderId.OANDA, nas.primaryProvider)
        assertEquals(ProviderId.DERIV, nas.secondaryProvider)

        val v75 = InstrumentRegistry.routeFor("V75")!!
        assertEquals(ProviderId.DERIV, v75.primaryProvider)
        assertEquals(ProviderId.NONE, v75.secondaryProvider)
        assertNull(v75.mappingFor(ProviderId.OANDA))

        val v100_1s = InstrumentRegistry.routeFor("V100_1S")!!
        assertEquals("V100_1S", v100_1s.standardSymbol)
        assertEquals(ProviderId.DERIV, v100_1s.primaryProvider)
        assertEquals(ProviderId.NONE, v100_1s.secondaryProvider)
        assertEquals("1HZ100V", v100_1s.mappingFor(ProviderId.DERIV)?.providerSymbol)

        val crash = InstrumentRegistry.routeFor("CRASH1000")!!
        assertEquals(ProviderId.DERIV, crash.primaryProvider)
        assertEquals(ProviderId.NONE, crash.secondaryProvider)
    }

    @Test
    fun symbolMappingResolvesLegacyAliases() {
        assertEquals("XAGUSD", SymbolMapping.canonicalSymbol("SLV"))
        assertEquals("NAS100", SymbolMapping.canonicalSymbol("QQQ"))
        assertEquals("US30", SymbolMapping.canonicalSymbol("DIA"))
        assertEquals("EURUSD", SymbolMapping.canonicalSymbol("EUR_USD"))
        assertEquals("V100_1S", SymbolMapping.canonicalSymbol("V100_1S"))
        assertEquals("V75_1S", SymbolMapping.canonicalSymbol("V75_1S"))
        assertNull(InstrumentRegistry.routeFor("SPX500"))
    }

    @Test
    fun priceNormalizerMarksStaleAsDelayedAndMissingAsDisconnected() {
        val now = 1_700_000_000_000L
        val live = PriceNormalizer.fromBidAskMid(
            standardSymbol = "EURUSD",
            providerSymbol = "EUR_USD",
            category = AssetClass.FOREX,
            provider = ProviderId.OANDA,
            bid = 1.0840,
            ask = 1.0842,
            timestampMs = now - 1_500L,
            nowMs = now
        )
        assertEquals(ConnectionStatus.LIVE, live.connectionStatus)
        assertEquals(DataFreshness.REALTIME, live.freshness)
        assertEquals(1.0841, live.mid!!, 1e-6)
        assertEquals(0.0002, live.spread!!, 1e-6)

        val stale = PriceNormalizer.fromBidAskMid(
            standardSymbol = "EURUSD",
            providerSymbol = "EUR_USD",
            category = AssetClass.FOREX,
            provider = ProviderId.OANDA,
            bid = 1.0840,
            ask = 1.0842,
            timestampMs = now - 10 * 60_000L,
            requestedStatus = ConnectionStatus.LIVE,
            nowMs = now
        )
        assertEquals(DataFreshness.STALE, stale.freshness)
        assertEquals(ConnectionStatus.DELAYED, stale.connectionStatus)

        val empty = PriceNormalizer.fromBidAskMid(
            standardSymbol = "EURUSD",
            providerSymbol = "EUR_USD",
            category = AssetClass.FOREX,
            provider = ProviderId.OANDA,
            bid = null,
            ask = null,
            timestampMs = 0L,
            nowMs = now
        )
        assertNull(empty.mid)
        assertEquals(ConnectionStatus.DISCONNECTED, empty.connectionStatus)
    }

    @Test
    fun failoverSwitchesPerInstrumentAndWaitsForRecoveryStability() {
        val health = ProviderHealthMonitor(
            HealthConfig(
                failureThreshold = 2,
                recoverySuccessThreshold = 3,
                staleThresholdMs = 30_000L,
                baseBackoffMs = 2_000L,
                maxBackoffMs = 60_000L
            )
        )
        val failover = FailoverManager(health)
        val eur = InstrumentRegistry.routeFor("EURUSD")!!
        val gbp = InstrumentRegistry.routeFor("GBPUSD")!!
        val v75 = InstrumentRegistry.routeFor("V75")!!
        val t = 1_000_000L

        health.recordSuccess(ProviderId.OANDA, "EURUSD", t)
        health.recordSuccess(ProviderId.DERIV, "EURUSD", t)
        health.recordSuccess(ProviderId.OANDA, "GBPUSD", t)
        health.recordSuccess(ProviderId.DERIV, "V75", t)

        assertEquals(ProviderId.OANDA, failover.resolveRoute(eur, t).activeProvider)
        assertEquals(ProviderId.OANDA, failover.resolveRoute(gbp, t).activeProvider)
        assertEquals(ProviderId.DERIV, failover.resolveRoute(v75, t).activeProvider)

        // Fail OANDA only for EURUSD; GBPUSD remains on OANDA
        health.recordFailure(ProviderId.OANDA, "EURUSD", "timeout", t + 100L)
        health.recordFailure(ProviderId.OANDA, "EURUSD", "timeout", t + 200L)

        val eurFail = failover.resolveRoute(eur, t + 200L)
        assertEquals(ProviderId.DERIV, eurFail.activeProvider)
        assertTrue(eurFail.isBackup)
        assertEquals(ConnectionStatus.BACKUP_PROVIDER, eurFail.connectionStatus)
        assertEquals(ProviderId.OANDA, failover.resolveRoute(gbp, t + 200L).activeProvider)

        // Exponential backoff prevents immediate retry
        assertFalse(health.isReadyToRetry(ProviderId.OANDA, "EURUSD", t + 1_000L))
        assertTrue(health.isReadyToRetry(ProviderId.OANDA, "EURUSD", t + 5_000L))

        // 2 successes are insufficient to switch back
        health.recordSuccess(ProviderId.OANDA, "EURUSD", t + 6_000L)
        health.recordSuccess(ProviderId.OANDA, "EURUSD", t + 7_000L)
        assertEquals(ProviderId.DERIV, failover.resolveRoute(eur, t + 7_000L).activeProvider)

        // 3rd consecutive success switches back cleanly to OANDA primary
        health.recordSuccess(ProviderId.OANDA, "EURUSD", t + 8_000L)
        val recovered = failover.resolveRoute(eur, t + 8_000L)
        assertEquals(ProviderId.OANDA, recovered.activeProvider)
        assertFalse(recovered.isBackup)
        assertEquals(ConnectionStatus.LIVE, recovered.connectionStatus)
        assertEquals(2, failover.transitionsFor("EURUSD").size)

        // Synthetic V75 outage stays DISCONNECTED, never routes to OANDA
        health.recordFailure(ProviderId.DERIV, "V75", "ws drop", t + 9_000L)
        health.recordFailure(ProviderId.DERIV, "V75", "ws drop", t + 10_000L)
        val v75Out = failover.resolveRoute(v75, t + 10_000L)
        assertEquals(ProviderId.NONE, v75Out.activeProvider)
        assertEquals(ConnectionStatus.DISCONNECTED, v75Out.connectionStatus)
    }

    @Test
    fun candleEngineAndHistoricalManagerPreserveProvenance() {
        assertEquals("D", CandleEngine.oandaGranularity(Timeframe.D1))
        assertEquals("W", CandleEngine.oandaGranularity(Timeframe.W1))
        assertEquals("M", CandleEngine.oandaGranularity(Timeframe.MN1))
        assertTrue(CandleEngine.supports(ProviderId.OANDA, Timeframe.MN1))
        assertTrue(CandleEngine.supports(ProviderId.DERIV, Timeframe.D1))
        assertFalse(CandleEngine.supports(ProviderId.DERIV, Timeframe.W1))
        assertFalse(CandleEngine.supports(ProviderId.DERIV, Timeframe.MN1))

        val history = HistoricalDataManager(defaultTtlMs = 60_000L)
        val oandaBars = listOf(
            Candle(1_000L, 1_999L, 1.08, 1.09, 1.07, 1.085, 10.0, true),
            Candle(2_000L, 2_999L, 1.085, 1.095, 1.08, 1.09, 12.0, true)
        )
        val derivBars = listOf(
            Candle(5_000L, 5_999L, 1.088, 1.092, 1.084, 1.091, 0.0, true)
        )

        val s1 = history.put("EURUSD", Timeframe.H1, ProviderId.OANDA, "EUR_USD", false, oandaBars, 10_000L)
        val s2 = history.put("EURUSD", Timeframe.H1, ProviderId.DERIV, "frxEURUSD", true, derivBars, 11_000L)

        assertEquals(2, s1.candles.size)
        assertEquals(1, s2.candles.size)
        assertNotNull(history.getIfFresh("EURUSD", Timeframe.H1, ProviderId.OANDA, 12_000L))
        assertNotNull(history.getIfFresh("EURUSD", Timeframe.H1, ProviderId.DERIV, 12_000L))
        assertEquals(1, history.transitionsFor("EURUSD", Timeframe.H1).size)
        assertEquals(ProviderId.OANDA, s2.transitions.first().fromProvider)
        assertEquals(ProviderId.DERIV, s2.transitions.first().toProvider)
    }
}
