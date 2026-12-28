import test from "node:test";
import assert from "node:assert/strict";
import { InstrumentRegistry } from "../src/instrumentRegistry.js";
import { canonicalSymbol } from "../src/symbolMapping.js";
import { normalizeQuote } from "../src/priceNormalizer.js";
import { ProviderHealthMonitor } from "../src/healthMonitor.js";
import { FailoverManager } from "../src/failoverManager.js";
import { TIMEFRAMES, parseTimeframe, supportsTimeframe, normalizeCandles } from "../src/candleEngine.js";
import { HistoricalDataManager } from "../src/historicalDataManager.js";
import { OandaProvider } from "../src/oandaProvider.js";
import { createMarketDataServer } from "../src/server.js";

test("InstrumentRegistry enforces OANDA primary for FX/Metals/Indices and DERIV-only for synthetics", () => {
  const registry = new InstrumentRegistry();
  const eur = registry.getRoute("EUR/USD");
  assert.equal(eur.symbol, "EURUSD");
  assert.equal(eur.primaryProvider, "OANDA");
  assert.equal(eur.secondaryProvider, "DERIV");
  assert.equal(eur.mappings.OANDA.providerSymbol, "EUR_USD");
  assert.equal(eur.mappings.DERIV.providerSymbol, "frxEURUSD");

  const xau = registry.getRoute("XAU_USD");
  assert.equal(xau.primaryProvider, "OANDA");
  assert.equal(xau.secondaryProvider, "DERIV");
  assert.equal(xau.mappings.OANDA.providerSymbol, "XAU_USD");

  const nas = registry.getRoute("QQQ");
  assert.equal(nas.symbol, "NAS100");
  assert.equal(nas.primaryProvider, "OANDA");
  assert.equal(nas.secondaryProvider, "DERIV");

  const v75 = registry.getRoute("V75");
  assert.equal(v75.primaryProvider, "DERIV");
  assert.equal(v75.secondaryProvider, "NONE");
  assert.equal(v75.mappings.OANDA, undefined);

  const v100_1s = registry.getRoute("V100_1S");
  assert.equal(v100_1s.symbol, "V100_1S");
  assert.equal(v100_1s.primaryProvider, "DERIV");
  assert.equal(v100_1s.secondaryProvider, "NONE");
  assert.equal(v100_1s.mappings.DERIV.providerSymbol, "1HZ100V");

  const boom = registry.getRoute("BOOM1000");
  assert.equal(boom.primaryProvider, "DERIV");
  assert.equal(boom.secondaryProvider, "NONE");
});

test("SymbolMapping resolves legacy aliases cleanly", () => {
  assert.equal(canonicalSymbol("SLV"), "XAGUSD");
  assert.equal(canonicalSymbol("QQQ"), "NAS100");
  assert.equal(canonicalSymbol("DIA"), "US30");
  assert.equal(canonicalSymbol("EUR_USD"), "EURUSD");
  assert.equal(canonicalSymbol("V100_1S"), "V100_1S");
  assert.equal(canonicalSymbol("V75_1S"), "V75_1S");
  assert.equal(new InstrumentRegistry().getRoute("SPX500"), null);
});

test("PriceNormalizer computes bid/ask/mid/spread and never marks stale prices as LIVE", () => {
  const now = 1_700_000_000_000;
  const live = normalizeQuote({
    symbol: "EURUSD",
    providerSymbol: "EUR_USD",
    category: "FOREX",
    provider: "OANDA",
    bid: 1.084,
    ask: 1.0842,
    timestampMs: now - 2_000,
    nowMs: now,
  });
  assert.equal(live.status, "LIVE");
  assert.equal(live.freshness, "REALTIME");
  assert.ok(Math.abs(live.mid - 1.0841) < 1e-9);
  assert.ok(Math.abs(live.spread - 0.0002) < 1e-9);

  const stale = normalizeQuote({
    symbol: "EURUSD",
    providerSymbol: "EUR_USD",
    category: "FOREX",
    provider: "OANDA",
    bid: 1.084,
    ask: 1.0842,
    timestampMs: now - 10 * 60_000,
    nowMs: now,
  });
  assert.equal(stale.freshness, "STALE");
  assert.equal(stale.status, "DELAYED");

  const missing = normalizeQuote({
    symbol: "EURUSD",
    providerSymbol: "EUR_USD",
    category: "FOREX",
    provider: "OANDA",
    bid: null,
    ask: null,
    timestampMs: 0,
    nowMs: now,
  });
  assert.equal(missing.mid, null);
  assert.equal(missing.status, "DISCONNECTED");
});

test("FailoverManager switches eligible instrument to Deriv backup and waits for recovery stability", () => {
  const registry = new InstrumentRegistry();
  const health = new ProviderHealthMonitor({ failureThreshold: 2, recoverySuccessThreshold: 3, staleThresholdMs: 30_000 });
  const failover = new FailoverManager(health);
  const eur = registry.getRoute("EURUSD");
  const v75 = registry.getRoute("V75");
  let t = 1_000_000;

  // Both healthy -> EURUSD uses OANDA, V75 uses DERIV
  health.recordSuccess("OANDA", "EURUSD", t);
  health.recordSuccess("DERIV", "EURUSD", t);
  health.recordSuccess("DERIV", "V75", t);

  let d = failover.resolve(eur, t);
  assert.equal(d.activeProvider, "OANDA");
  assert.equal(d.status, "LIVE");
  assert.equal(d.isBackup, false);

  let dSyn = failover.resolve(v75, t);
  assert.equal(dSyn.activeProvider, "DERIV");
  assert.equal(dSyn.status, "LIVE");

  // OANDA fails twice on EURUSD -> fail over to DERIV BACKUP
  health.recordFailure("OANDA", "EURUSD", "timeout", t + 100);
  health.recordFailure("OANDA", "EURUSD", "timeout", t + 200);
  d = failover.resolve(eur, t + 200);
  assert.equal(d.activeProvider, "DERIV");
  assert.equal(d.isBackup, true);
  assert.equal(d.status, "BACKUP_PROVIDER");

  // First 2 successes on OANDA should NOT prematurely switch back
  health.recordSuccess("OANDA", "EURUSD", t + 300);
  health.recordSuccess("OANDA", "EURUSD", t + 400);
  d = failover.resolve(eur, t + 400);
  assert.equal(d.activeProvider, "DERIV");

  // 3rd consecutive healthy tick -> switches back to OANDA primary
  health.recordSuccess("OANDA", "EURUSD", t + 500);
  d = failover.resolve(eur, t + 500);
  assert.equal(d.activeProvider, "OANDA");
  assert.equal(d.isBackup, false);
  assert.equal(d.status, "LIVE");
  assert.equal(failover.getTransitions("EURUSD").length, 2);

  // V75 disconnects on Deriv -> stays DISCONNECTED, never routes to OANDA
  health.recordFailure("DERIV", "V75", "ws drop", t + 600);
  health.recordFailure("DERIV", "V75", "ws drop", t + 700);
  dSyn = failover.resolve(v75, t + 700);
  assert.equal(dSyn.activeProvider, "NONE");
  assert.equal(dSyn.status, "DISCONNECTED");
});

test("CandleEngine supports M1..MN1 on OANDA and M1..D1 on Deriv; HistoricalDataManager keeps providers separate", () => {
  const all = ["M1", "M5", "M15", "M30", "H1", "H4", "D1", "W1", "MN1"];
  for (const tf of all) {
    assert.equal(parseTimeframe(tf), tf);
    assert.equal(supportsTimeframe("OANDA", tf), true);
  }
  assert.equal(TIMEFRAMES.D1.oanda, "D");
  assert.equal(TIMEFRAMES.W1.oanda, "W");
  assert.equal(TIMEFRAMES.MN1.oanda, "M");
  assert.equal(supportsTimeframe("DERIV", "D1"), true);
  assert.equal(supportsTimeframe("DERIV", "W1"), false);
  assert.equal(supportsTimeframe("DERIV", "MN1"), false);

  const normalized = normalizeCandles([
    { openTimeMs: 2000, open: 1.1, high: 1.2, low: 1.0, close: 1.15, volume: 10 },
    { openTimeMs: 1000, open: 1.0, high: 1.1, low: 0.9, close: 1.05, volume: 5 },
    { openTimeMs: 3000, open: 1.0, high: 0.8, low: 1.2, close: 1.0, volume: 1 }, // invalid high < low
  ]);
  assert.equal(normalized.length, 2);
  assert.equal(normalized[0].openTimeMs, 1000);

  const history = new HistoricalDataManager({ defaultTtlMs: 60_000 });
  const oandaSeries = history.put({
    symbol: "EURUSD",
    providerSymbol: "EUR_USD",
    timeframe: "H1",
    provider: "OANDA",
    isBackup: false,
    candles: normalized,
    nowMs: 10_000,
  });
  const derivSeries = history.put({
    symbol: "EURUSD",
    providerSymbol: "frxEURUSD",
    timeframe: "H1",
    provider: "DERIV",
    isBackup: true,
    candles: [{ openTimeMs: 5000, open: 1.08, high: 1.09, low: 1.07, close: 1.085, volume: 0 }],
    nowMs: 11_000,
  });
  assert.equal(oandaSeries.provider, "OANDA");
  assert.equal(derivSeries.provider, "DERIV");
  assert.equal(derivSeries.candles.length, 1); // NOT merged with OANDA candles
  assert.equal(derivSeries.transitions.length, 1);
  assert.equal(derivSeries.transitions[0].fromProvider, "OANDA");
  assert.equal(derivSeries.transitions[0].toProvider, "DERIV");
});

test("OandaProvider targets practice host and parses v20 candles with Bearer token", async () => {
  const seen = [];
  const mockFetch = async (url, opts) => {
    seen.push({ url, auth: opts?.headers?.Authorization });
    return {
      ok: true,
      status: 200,
      async json() {
        return {
          candles: [
            {
              time: "2026-01-01T00:00:00.000000000Z",
              volume: 42,
              complete: true,
              mid: { o: "1.08000", h: "1.08200", l: "1.07900", c: "1.08150" },
            },
          ],
        };
      },
    };
  };
  const provider = new OandaProvider({
    token: "test-token-placeholder",
    accountId: "001-001-0000000-001",
    environment: "practice",
    fetchImpl: mockFetch,
  });
  const registry = new InstrumentRegistry();
  const res = await provider.fetchCandles(registry.getRoute("EURUSD"), "MN1", 50);
  assert.equal(seen[0].url.startsWith("https://api-fxpractice.oanda.com/v3/instruments/EUR_USD/candles?granularity=M"), true);
  assert.equal(seen[0].auth, "Bearer test-token-placeholder");
  assert.equal(res.providerSymbol, "EUR_USD");
  assert.equal(res.candles.length, 1);
  assert.equal(res.candles[0].volume, 42);
});

test("Multi-user HTTP + WebSocket broadcast delivers quotes to multiple simultaneous clients", async () => {
  const app = createMarketDataServer({
    oandaProvider: new OandaProvider({ token: "", accountId: "", environment: "practice" }),
  });

  await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
  const { port } = app.server.address();
  const httpBase = `http://127.0.0.1:${port}`;
  const wsUrl = `ws://127.0.0.1:${port}/ws`;

  let ws1;
  let ws2;
  const received1 = [];
  const received2 = [];

  try {
    // Check /health
    const healthResp = await fetch(`${httpBase}/health`);
    const healthJson = await healthResp.json();
    assert.equal(healthJson.ok, true);
    assert.equal(healthJson.oandaConfigured, false);

    // Check /api/instruments
    const instResp = await fetch(`${httpBase}/api/instruments`);
    const instJson = await instResp.json();
    assert.ok(instJson.instruments.length >= 20);

    ws1 = new WebSocket(wsUrl);
    ws2 = new WebSocket(wsUrl);

    const openAndSub = (ws, bucket) =>
      new Promise((resolve, reject) => {
        ws.addEventListener("open", () => {
          ws.send(JSON.stringify({ type: "subscribe", symbols: ["EURUSD"] }));
          resolve();
        });
        ws.addEventListener("message", (ev) => {
          const msg = JSON.parse(String(ev.data));
          if (msg.type === "quote") bucket.push(msg.data);
        });
        ws.addEventListener("error", reject);
      });

    await Promise.all([openAndSub(ws1, received1), openAndSub(ws2, received2)]);
    await new Promise((r) => setTimeout(r, 80));

    // Inject a normalized quote through the router broadcast hook
    const quote = normalizeQuote({
      symbol: "EURUSD",
      providerSymbol: "frxEURUSD",
      category: "FOREX",
      provider: "DERIV",
      bid: 1.091,
      ask: 1.0912,
      timestampMs: Date.now(),
      isBackup: true,
    });
    app.wsManager.broadcastQuote(quote);

    await new Promise((r) => setTimeout(r, 150));

    assert.ok(received1.some((q) => q.symbol === "EURUSD" && q.provider === "DERIV" && q.isBackup === true));
    assert.ok(received2.some((q) => q.symbol === "EURUSD" && q.provider === "DERIV" && q.isBackup === true));
    assert.equal(app.wsManager.clientCount(), 2);
  } finally {
    try { ws1.close(); } catch { /* ignore */ }
    try { ws2.close(); } catch { /* ignore */ }
    await app.close();
  }
});
