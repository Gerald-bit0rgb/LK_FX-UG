import { normalizeCandles } from "./candleEngine.js";

/**
 * Bounded in-memory historical OHLC cache keyed strictly by (symbol, timeframe, provider).
 * Never silently splices candles from different providers; records explicit transitions.
 * Does not persist provider data to disk to respect redistribution/licensing terms.
 */
export class HistoricalDataManager {
  constructor({ defaultTtlMs = 20_000, maxEntries = 200 } = {}) {
    this.defaultTtlMs = defaultTtlMs;
    this.maxEntries = maxEntries;
    this.cache = new Map();
    this.lastProviderBySeries = new Map();
    this.transitionsBySeries = new Map();
  }

  _cacheKey(symbol, timeframe, provider) {
    return `${symbol}:${timeframe}:${provider}`;
  }

  _seriesKey(symbol, timeframe) {
    return `${symbol}:${timeframe}`;
  }

  getIfFresh(symbol, timeframe, provider, nowMs = Date.now(), ttlMs = this.defaultTtlMs) {
    const entry = this.cache.get(this._cacheKey(symbol, timeframe, provider));
    if (!entry) return null;
    return nowMs - entry.fetchedAtMs < ttlMs ? entry : null;
  }

  put({ symbol, providerSymbol, timeframe, provider, isBackup, candles, nowMs = Date.now() }) {
    const clean = normalizeCandles(candles);
    const sKey = this._seriesKey(symbol, timeframe);
    const prev = this.lastProviderBySeries.get(sKey);
    if (!this.transitionsBySeries.has(sKey)) this.transitionsBySeries.set(sKey, []);
    const transitions = this.transitionsBySeries.get(sKey);
    if (prev && prev !== provider) {
      transitions.push({
        timestampMs: nowMs,
        symbol,
        fromProvider: prev,
        toProvider: provider,
        reason: `Candle series switched from ${prev} to ${provider} (kept separate, never merged)`,
      });
      if (transitions.length > 20) transitions.shift();
    }
    this.lastProviderBySeries.set(sKey, provider);

    const record = {
      symbol,
      providerSymbol,
      timeframe,
      provider,
      isBackup: Boolean(isBackup),
      fetchedAtMs: nowMs,
      candles: clean,
      transitions: [...transitions],
    };

    if (this.cache.size >= this.maxEntries) {
      const oldestKey = this.cache.keys().next().value;
      if (oldestKey) this.cache.delete(oldestKey);
    }
    this.cache.set(this._cacheKey(symbol, timeframe, provider), record);
    return record;
  }
}
