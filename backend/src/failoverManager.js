/**
 * Per-instrument automatic failover manager with verified recovery stability
 * and provider transition audit log.
 */
export class FailoverManager {
  constructor(healthMonitor) {
    this.healthMonitor = healthMonitor;
    this.activeProviders = new Map();
    this.transitions = [];
    this.maxTransitions = 250;
  }

  resolve(route, nowMs = Date.now()) {
    const primarySnap = this.healthMonitor.snapshot(route.primaryProvider, route.symbol, nowMs);
    const hasSecondary =
      route.secondaryProvider !== "NONE" &&
      Boolean(route.mappings[route.secondaryProvider]?.verifiedEquivalent);
    const secondarySnap = hasSecondary
      ? this.healthMonitor.snapshot(route.secondaryProvider, route.symbol, nowMs)
      : null;

    const prev = this.activeProviders.get(route.symbol) || null;
    let activeProvider = "NONE";
    let isBackup = false;
    let status = "DISCONNECTED";
    let reason = "";

    if (primarySnap.healthy) {
      activeProvider = route.primaryProvider;
      isBackup = false;
      status = "LIVE";
      reason =
        prev && prev !== route.primaryProvider
          ? `Primary ${route.primaryProvider} recovered & stabilized`
          : `Primary ${route.primaryProvider} healthy`;
    } else if (hasSecondary && secondarySnap?.healthy) {
      activeProvider = route.secondaryProvider;
      isBackup = true;
      status = "BACKUP_PROVIDER";
      reason = `${route.primaryProvider} unavailable — switched to ${route.secondaryProvider} backup`;
    } else if (hasSecondary && secondarySnap?.status === "RECONNECTING") {
      activeProvider = route.secondaryProvider;
      isBackup = true;
      status = "RECONNECTING";
      reason = `${route.primaryProvider} down; ${route.secondaryProvider} backup reconnecting`;
    } else if (primarySnap.status === "RECONNECTING") {
      activeProvider = route.primaryProvider;
      isBackup = false;
      status = "RECONNECTING";
      reason = `${route.primaryProvider} reconnecting`;
    } else if (primarySnap.status === "DELAYED") {
      activeProvider = route.primaryProvider;
      isBackup = false;
      status = "DELAYED";
      reason = `${route.primaryProvider} delayed/stale`;
    } else if (hasSecondary) {
      reason = `Both ${route.primaryProvider} and ${route.secondaryProvider} unavailable`;
    } else {
      reason = `${route.primaryProvider} unavailable (no backup configured)`;
    }

    if (prev && prev !== activeProvider) {
      this.transitions.push({
        timestampMs: nowMs,
        symbol: route.symbol,
        fromProvider: prev,
        toProvider: activeProvider,
        reason,
      });
      if (this.transitions.length > this.maxTransitions) {
        this.transitions.shift();
      }
    }
    this.activeProviders.set(route.symbol, activeProvider);

    return {
      symbol: route.symbol,
      activeProvider,
      providerSymbol:
        activeProvider === "NONE" ? null : route.mappings[activeProvider]?.providerSymbol || null,
      isBackup,
      status,
      reason,
    };
  }

  getTransitions(symbol = null, limit = 50) {
    const list = symbol
      ? this.transitions.filter((t) => t.symbol === symbol)
      : this.transitions;
    return list.slice(-limit);
  }
}
