import { supportsTimeframe } from "./candleEngine.js";
import { disconnectedQuote } from "./priceNormalizer.js";

/**
 * Backend orchestrator wiring OANDA primary, Deriv primary/backup,
 * health monitoring, failover, quote cache, and candle provenance.
 */
export class ProviderRouter {
  constructor({ registry, oandaProvider, derivProvider, healthMonitor, failoverManager, historicalManager }) {
    this.registry = registry;
    this.oanda = oandaProvider;
    this.deriv = derivProvider;
    this.health = healthMonitor;
    this.failover = failoverManager;
    this.history = historicalManager;

    this.latestQuotesByProvider = new Map(); // `${provider}:${symbol}` -> quote
    this.onQuoteBroadcast = null;
  }

  start({ onQuote } = {}) {
    this.onQuoteBroadcast = onQuote || null;
    const allRoutes = this.registry.getAllRoutes();
    const oandaRoutes = allRoutes.filter((r) => r.primaryProvider === "OANDA");
    const derivRoutes = allRoutes.filter((r) => r.mappings.DERIV?.providerSymbol);

    this.oanda.startStream(oandaRoutes, {
      onQuote: (quote) => this._handleIncomingQuote(quote),
      onError: (msg, routes) => {
        for (const r of routes) {
          this.health.recordFailure("OANDA", r.symbol, msg);
          this._emitResolvedQuote(r);
        }
      },
      onHeartbeat: (ts) => {
        // Track stream liveliness without resetting failing individual pairs
        this.lastOandaHeartbeatMs = ts;
      },
    });

    this.deriv.start(derivRoutes, {
      onQuote: (quote) => this._handleIncomingQuote(quote),
      onError: (msg) => {
        for (const r of derivRoutes) {
          this.health.recordFailure("DERIV", r.symbol, msg);
          this._emitResolvedQuote(r);
        }
      },
      onActiveSymbols: (syms) => {
        this.registry.applyDerivActiveSymbols(syms);
      },
    });
  }

  stop() {
    this.oanda.stopStream();
    this.deriv.stop();
  }

  _handleIncomingQuote(quote) {
    this.latestQuotesByProvider.set(`${quote.provider}:${quote.symbol}`, quote);
    this.health.recordSuccess(quote.provider, quote.symbol, quote.timestampMs || Date.now());
    const route = this.registry.getRoute(quote.symbol);
    if (route) this._emitResolvedQuote(route);
  }

  _emitResolvedQuote(route) {
    if (!this.onQuoteBroadcast) return;
    const resolved = this.getQuote(route.symbol);
    if (resolved) this.onQuoteBroadcast(resolved);
  }

  getQuote(symbol, nowMs = Date.now()) {
    const route = this.registry.getRoute(symbol);
    if (!route) return null;
    const decision = this.failover.resolve(route, nowMs);
    if (decision.activeProvider === "NONE") {
      return disconnectedQuote(route, decision.reason, decision.status);
    }
    const raw = this.latestQuotesByProvider.get(`${decision.activeProvider}:${route.symbol}`);
    if (!raw) {
      return disconnectedQuote(route, decision.reason, decision.status);
    }
    return {
      ...raw,
      isBackup: decision.isBackup,
      status:
        raw.freshness === "STALE"
          ? "DELAYED"
          : decision.isBackup
            ? "BACKUP_PROVIDER"
            : decision.status,
      statusDetail: decision.reason,
    };
  }

  getQuotes(symbols = null, nowMs = Date.now()) {
    const routes = symbols && symbols.length > 0
      ? symbols.map((s) => this.registry.getRoute(s)).filter(Boolean)
      : this.registry.getAllRoutes();
    const out = {};
    for (const r of routes) {
      out[r.symbol] = this.getQuote(r.symbol, nowMs);
    }
    return out;
  }

  async getCandles(symbol, tfCode, count = 180, nowMs = Date.now()) {
    const route = this.registry.getRoute(symbol);
    if (!route) throw new Error(`Unknown instrument: ${symbol}`);

    const decision = this.failover.resolve(route, nowMs);
    const candidates = [];
    if (decision.activeProvider !== "NONE") candidates.push(decision.activeProvider);
    if (!candidates.includes(route.primaryProvider)) candidates.unshift(route.primaryProvider);
    if (
      route.secondaryProvider !== "NONE" &&
      route.mappings[route.secondaryProvider]?.verifiedEquivalent &&
      !candidates.includes(route.secondaryProvider)
    ) {
      candidates.push(route.secondaryProvider);
    }

    let lastError = null;
    for (const provider of candidates) {
      if (!supportsTimeframe(provider, tfCode)) {
        lastError = new Error(`${provider} does not support ${tfCode} candles`);
        continue;
      }
      const cached = this.history.getIfFresh(route.symbol, tfCode, provider, nowMs);
      if (cached) return cached;

      try {
        const res =
          provider === "OANDA"
            ? await this.oanda.fetchCandles(route, tfCode, count)
            : await this.deriv.fetchCandles(route, tfCode, count);
        this.health.recordSuccess(provider, route.symbol, nowMs);
        return this.history.put({
          symbol: route.symbol,
          providerSymbol: res.providerSymbol,
          timeframe: tfCode,
          provider,
          isBackup: provider !== route.primaryProvider,
          candles: res.candles,
          nowMs,
        });
      } catch (err) {
        lastError = err;
        this.health.recordFailure(provider, route.symbol, err?.message || `${provider} candle error`, nowMs);
      }
    }
    throw lastError || new Error(`No provider available for ${route.symbol} ${tfCode}`);
  }

  statusReport(nowMs = Date.now()) {
    return {
      oandaConfigured: this.oanda.isConfigured(),
      oandaEnvironment: this.oanda.environment,
      transitions: this.failover.getTransitions(null, 50),
      health: this.health.snapshotAll(nowMs),
      routes: this.registry.getAllRoutes(),
    };
  }
}
