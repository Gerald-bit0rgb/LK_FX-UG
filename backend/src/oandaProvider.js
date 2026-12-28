import { TIMEFRAMES } from "./candleEngine.js";
import { normalizeQuote } from "./priceNormalizer.js";

/**
 * OANDA v20 REST + official Pricing Stream provider.
 * Reads credentials EXCLUSIVELY from process.env; never logs tokens or account IDs.
 */
export class OandaProvider {
  constructor({
    token = process.env.OANDA_API_TOKEN || "",
    accountId = process.env.OANDA_ACCOUNT_ID || "",
    environment = (process.env.OANDA_ENVIRONMENT || "practice").toLowerCase(),
    fetchImpl = globalThis.fetch,
  } = {}) {
    this.token = token.trim();
    this.accountId = accountId.trim();
    this.environment = environment === "live" ? "live" : "practice";
    this.fetchImpl = fetchImpl;
    this.restBase =
      this.environment === "live"
        ? "https://api-fxtrade.oanda.com"
        : "https://api-fxpractice.oanda.com";
    this.streamBase =
      this.environment === "live"
        ? "https://stream-fxtrade.oanda.com"
        : "https://stream-fxpractice.oanda.com";

    this.streamAbort = null;
    this.streamRunning = false;
    this.reconnectAttempt = 0;
  }

  isConfigured() {
    return Boolean(this.token && this.accountId);
  }

  _headers() {
    return {
      Authorization: `Bearer ${this.token}`,
      "Content-Type": "application/json",
      "Accept-Datetime-Format": "RFC3339",
    };
  }

  async fetchInstruments() {
    if (!this.isConfigured()) {
      throw new Error("OANDA credentials not configured in backend environment");
    }
    const url = `${this.restBase}/v3/accounts/${encodeURIComponent(this.accountId)}/instruments`;
    const resp = await this.fetchImpl(url, { headers: this._headers() });
    if (!resp.ok) {
      throw new Error(`OANDA instruments HTTP ${resp.status}`);
    }
    const data = await resp.json();
    return Array.isArray(data.instruments) ? data.instruments.map((i) => i.name) : [];
  }

  async fetchPricing(routes) {
    if (!this.isConfigured()) {
      throw new Error("OANDA credentials not configured");
    }
    const oandaSyms = routes
      .map((r) => r.mappings.OANDA?.providerSymbol)
      .filter(Boolean);
    if (oandaSyms.length === 0) return {};

    const url = `${this.restBase}/v3/accounts/${encodeURIComponent(this.accountId)}/pricing?instruments=${encodeURIComponent(oandaSyms.join(","))}`;
    const resp = await this.fetchImpl(url, { headers: this._headers() });
    if (!resp.ok) {
      throw new Error(`OANDA pricing HTTP ${resp.status}`);
    }
    const data = await resp.json();
    const byProviderSym = new Map(
      routes.filter((r) => r.mappings.OANDA?.providerSymbol).map((r) => [r.mappings.OANDA.providerSymbol, r])
    );
    const out = {};
    for (const p of data.prices || []) {
      const route = byProviderSym.get(p.instrument);
      if (!route) continue;
      const bid = Number(p.bids?.[0]?.price);
      const ask = Number(p.asks?.[0]?.price);
      const ts = p.time ? Date.parse(p.time) : Date.now();
      out[route.symbol] = normalizeQuote({
        symbol: route.symbol,
        providerSymbol: p.instrument,
        category: route.category,
        provider: "OANDA",
        bid,
        ask,
        timestampMs: Number.isFinite(ts) ? ts : Date.now(),
        isBackup: false,
        statusDetail: p.tradeable === false ? "OANDA market closed/non-tradeable" : "OANDA v20 REST",
        requestedStatus: p.tradeable === false ? "DELAYED" : null,
      });
    }
    return out;
  }

  async fetchCandles(route, tfCode, count = 180) {
    if (!this.isConfigured()) {
      throw new Error("OANDA credentials not configured");
    }
    const providerSymbol = route.mappings.OANDA?.providerSymbol;
    if (!providerSymbol) {
      throw new Error(`Instrument ${route.symbol} is not mapped on OANDA`);
    }
    const spec = TIMEFRAMES[tfCode];
    if (!spec) {
      throw new Error(`Unsupported timeframe: ${tfCode}`);
    }
    const safeCount = Math.max(10, Math.min(500, Number(count) || 180));
    const url = `${this.restBase}/v3/instruments/${encodeURIComponent(providerSymbol)}/candles?granularity=${spec.oanda}&count=${safeCount}&price=M`;
    const resp = await this.fetchImpl(url, { headers: this._headers() });
    if (!resp.ok) {
      throw new Error(`OANDA candles HTTP ${resp.status}`);
    }
    const data = await resp.json();
    const candles = (data.candles || [])
      .filter((c) => c.mid)
      .map((c) => ({
        openTimeMs: Date.parse(c.time),
        open: Number(c.mid.o),
        high: Number(c.mid.h),
        low: Number(c.mid.l),
        close: Number(c.mid.c),
        volume: Number(c.volume || 0),
        closed: Boolean(c.complete),
      }));
    return { providerSymbol, candles };
  }

  /**
   * Starts persistent NDJSON HTTP streaming against OANDA's official pricing stream.
   * Reconnects automatically with exponential backoff; never prints tokens.
   */
  startStream(routes, { onQuote, onError, onHeartbeat } = {}) {
    if (!this.isConfigured() || routes.length === 0) return;
    this.stopStream();
    this.streamRunning = true;
    const byProviderSym = new Map(
      routes.filter((r) => r.mappings.OANDA?.providerSymbol).map((r) => [r.mappings.OANDA.providerSymbol, r])
    );
    const instrumentsParam = Array.from(byProviderSym.keys()).join(",");

    const runLoop = async () => {
      while (this.streamRunning) {
        this.streamAbort = new AbortController();
        try {
          const url = `${this.streamBase}/v3/accounts/${encodeURIComponent(this.accountId)}/pricing/stream?instruments=${encodeURIComponent(instrumentsParam)}`;
          const resp = await this.fetchImpl(url, {
            headers: this._headers(),
            signal: this.streamAbort.signal,
          });
          if (!resp.ok || !resp.body) {
            throw new Error(`OANDA stream HTTP ${resp.status}`);
          }
          this.reconnectAttempt = 0;
          const reader = resp.body.getReader();
          const decoder = new TextDecoder();
          let buffer = "";

          while (this.streamRunning) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            const lines = buffer.split("\n");
            buffer = lines.pop() || "";

            for (const line of lines) {
              const trimmed = line.trim();
              if (!trimmed) continue;
              let msg;
              try {
                msg = JSON.parse(trimmed);
              } catch {
                continue;
              }
              if (msg.type === "HEARTBEAT") {
                onHeartbeat?.(Date.parse(msg.time) || Date.now());
              } else if (msg.type === "PRICE") {
                const route = byProviderSym.get(msg.instrument);
                if (!route) continue;
                const bid = Number(msg.bids?.[0]?.price);
                const ask = Number(msg.asks?.[0]?.price);
                const ts = msg.time ? Date.parse(msg.time) : Date.now();
                const quote = normalizeQuote({
                  symbol: route.symbol,
                  providerSymbol: msg.instrument,
                  category: route.category,
                  provider: "OANDA",
                  bid,
                  ask,
                  timestampMs: Number.isFinite(ts) ? ts : Date.now(),
                  isBackup: false,
                  statusDetail: msg.tradeable === false ? "OANDA market closed" : "OANDA v20 Stream",
                  requestedStatus: msg.tradeable === false ? "DELAYED" : "LIVE",
                });
                onQuote?.(quote);
              }
            }
          }
        } catch (err) {
          if (!this.streamRunning) break;
          this.reconnectAttempt += 1;
          const safeMsg = err?.name === "AbortError" ? "Stream aborted" : (err?.message || "OANDA stream disconnect");
          onError?.(safeMsg, routes);
          const delayMs = Math.min(60_000, 2_000 * 2 ** Math.min(5, this.reconnectAttempt - 1));
          await new Promise((r) => setTimeout(r, delayMs));
        }
      }
    };

    runLoop();
  }

  stopStream() {
    this.streamRunning = false;
    try {
      this.streamAbort?.abort();
    } catch {
      // ignore
    }
    this.streamAbort = null;
  }
}
