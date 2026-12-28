/**
 * Independent per-(provider, symbol) health monitor with configurable failure threshold,
 * recovery stability threshold, and exponential backoff calculation.
 */
export class ProviderHealthMonitor {
  constructor({
    failureThreshold = 2,
    recoverySuccessThreshold = 3,
    staleThresholdMs = 30_000,
    baseBackoffMs = 2_000,
    maxBackoffMs = 60_000,
  } = {}) {
    this.failureThreshold = failureThreshold;
    this.recoverySuccessThreshold = recoverySuccessThreshold;
    this.staleThresholdMs = staleThresholdMs;
    this.baseBackoffMs = baseBackoffMs;
    this.maxBackoffMs = maxBackoffMs;
    this.entries = new Map();
  }

  _key(provider, symbol) {
    return `${provider}:${symbol}`;
  }

  _ensure(provider, symbol) {
    const k = this._key(provider, symbol);
    if (!this.entries.has(k)) {
      this.entries.set(k, {
        provider,
        symbol,
        healthy: false,
        hasEverSucceeded: false,
        consecutiveFailures: 0,
        consecutiveHealthy: 0,
        lastSuccessMs: 0,
        lastFailureMs: 0,
        nextRetryAtMs: 0,
        lastError: null,
      });
    }
    return this.entries.get(k);
  }

  recordSuccess(provider, symbol, nowMs = Date.now()) {
    const s = this._ensure(provider, symbol);
    s.hasEverSucceeded = true;
    s.consecutiveFailures = 0;
    s.consecutiveHealthy += 1;
    s.lastSuccessMs = nowMs;
    s.nextRetryAtMs = 0;
    s.lastError = null;
    if (!s.healthy && (s.lastFailureMs === 0 || s.consecutiveHealthy >= this.recoverySuccessThreshold)) {
      s.healthy = true;
    }
  }

  recordFailure(provider, symbol, errorMessage, nowMs = Date.now()) {
    const s = this._ensure(provider, symbol);
    s.consecutiveFailures += 1;
    s.consecutiveHealthy = 0;
    s.lastFailureMs = nowMs;
    s.lastError = String(errorMessage || "Unknown error").slice(0, 140);
    const backoff = Math.min(this.maxBackoffMs, this.baseBackoffMs * 2 ** Math.max(0, s.consecutiveFailures - 1));
    s.nextRetryAtMs = nowMs + backoff;
    if (s.consecutiveFailures >= this.failureThreshold) {
      s.healthy = false;
    }
  }

  isReadyToRetry(provider, symbol, nowMs = Date.now()) {
    const s = this.entries.get(this._key(provider, symbol));
    if (!s) return true;
    return nowMs >= s.nextRetryAtMs;
  }

  snapshot(provider, symbol, nowMs = Date.now()) {
    const s = this.entries.get(this._key(provider, symbol));
    if (!s) {
      return {
        provider,
        symbol,
        healthy: false,
        status: "DISCONNECTED",
        consecutiveFailures: 0,
        consecutiveHealthy: 0,
        lastSuccessMs: 0,
        lastFailureMs: 0,
        nextRetryAtMs: 0,
        lastError: null,
      };
    }
    const stale = s.lastSuccessMs > 0 && nowMs - s.lastSuccessMs > this.staleThresholdMs;
    const effectiveHealthy = s.healthy && !stale;
    let status = "DISCONNECTED";
    if (effectiveHealthy) status = "LIVE";
    else if (s.hasEverSucceeded && s.consecutiveFailures > 0 && s.consecutiveFailures < this.failureThreshold) status = "RECONNECTING";
    else if (s.consecutiveHealthy > 0 && s.consecutiveHealthy < this.recoverySuccessThreshold && s.lastFailureMs > 0) status = "RECONNECTING";
    else if (stale && s.hasEverSucceeded) status = "DELAYED";

    return {
      provider: s.provider,
      symbol: s.symbol,
      healthy: effectiveHealthy,
      status,
      consecutiveFailures: s.consecutiveFailures,
      consecutiveHealthy: s.consecutiveHealthy,
      lastSuccessMs: s.lastSuccessMs,
      lastFailureMs: s.lastFailureMs,
      nextRetryAtMs: s.nextRetryAtMs,
      lastError: s.lastError,
    };
  }

  snapshotAll(nowMs = Date.now()) {
    return Array.from(this.entries.values()).map((s) => this.snapshot(s.provider, s.symbol, nowMs));
  }
}
