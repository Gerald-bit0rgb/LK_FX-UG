/**
 * Converts heterogeneous quotes from OANDA and Deriv into a canonical normalized schema.
 * Never fabricates prices and never labels stale data as LIVE.
 */
export const REALTIME_MAX_AGE_MS = 30_000;
export const RECENT_MAX_AGE_MS = 5 * 60_000;

export function evaluateFreshness(timestampMs, nowMs = Date.now()) {
  if (!timestampMs || timestampMs <= 0) return "UNAVAILABLE";
  const age = Math.max(0, nowMs - timestampMs);
  if (age <= REALTIME_MAX_AGE_MS) return "REALTIME";
  if (age <= RECENT_MAX_AGE_MS) return "RECENT";
  return "STALE";
}

function toFinitePositive(value) {
  const n = typeof value === "string" ? Number(value) : value;
  return Number.isFinite(n) && n > 0 ? n : null;
}

export function normalizeQuote({
  symbol,
  providerSymbol,
  category,
  provider,
  bid = null,
  ask = null,
  mid = null,
  timestampMs = Date.now(),
  isBackup = false,
  requestedStatus = null,
  statusDetail = null,
  nowMs = Date.now(),
}) {
  const validBid = toFinitePositive(bid);
  const validAsk = toFinitePositive(ask);
  const validMid =
    toFinitePositive(mid) ??
    (validBid != null && validAsk != null
      ? (validBid + validAsk) / 2
      : validBid ?? validAsk);
  const spread =
    validBid != null && validAsk != null && validAsk >= validBid
      ? validAsk - validBid
      : null;

  const freshness = validMid == null ? "UNAVAILABLE" : evaluateFreshness(timestampMs, nowMs);
  let status = requestedStatus;
  if (validMid == null) {
    status = "DISCONNECTED";
  } else if (!status) {
    if (freshness === "STALE") status = "DELAYED";
    else if (isBackup) status = "BACKUP_PROVIDER";
    else status = "LIVE";
  } else if (status === "LIVE" && freshness === "STALE") {
    status = "DELAYED";
  }

  return {
    symbol,
    providerSymbol: providerSymbol || symbol,
    category,
    provider,
    isBackup: Boolean(isBackup),
    bid: validBid,
    ask: validAsk,
    mid: validMid,
    spread,
    timestampMs,
    freshness,
    status,
    statusDetail: statusDetail || null,
  };
}

export function disconnectedQuote(route, reason, status = "DISCONNECTED") {
  return {
    symbol: route.symbol,
    providerSymbol: route.mappings[route.primaryProvider]?.providerSymbol || route.symbol,
    category: route.category,
    provider: "NONE",
    isBackup: false,
    bid: null,
    ask: null,
    mid: null,
    spread: null,
    timestampMs: 0,
    freshness: "UNAVAILABLE",
    status,
    statusDetail: reason,
  };
}
