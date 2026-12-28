/**
 * Supports M1, M5, M15, M30, H1, H4, D1, W1, MN1 across OANDA v20 and Deriv.
 * OANDA uses D / W / M for daily / weekly / monthly.
 * Deriv WS supports 60 .. 86400 seconds (M1 .. D1).
 */
export const TIMEFRAMES = {
  M1: { oanda: "M1", derivSec: 60, minutes: 1 },
  M5: { oanda: "M5", derivSec: 300, minutes: 5 },
  M15: { oanda: "M15", derivSec: 900, minutes: 15 },
  M30: { oanda: "M30", derivSec: 1800, minutes: 30 },
  H1: { oanda: "H1", derivSec: 3600, minutes: 60 },
  H4: { oanda: "H4", derivSec: 14400, minutes: 240 },
  D1: { oanda: "D", derivSec: 86400, minutes: 1440 },
  W1: { oanda: "W", derivSec: null, minutes: 10080 },
  MN1: { oanda: "M", derivSec: null, minutes: 43200 },
};

export function parseTimeframe(raw) {
  const key = String(raw || "H1").trim().toUpperCase();
  if (key === "D") return "D1";
  if (key === "W") return "W1";
  if (key === "M" || key === "MN") return "MN1";
  return TIMEFRAMES[key] ? key : null;
}

export function supportsTimeframe(provider, tfCode) {
  const spec = TIMEFRAMES[tfCode];
  if (!spec) return false;
  if (provider === "OANDA") return true;
  if (provider === "DERIV") return spec.derivSec != null;
  return false;
}

export function normalizeCandles(candles) {
  const byTime = new Map();
  for (const c of candles) {
    const openTimeMs = Number(c.openTimeMs);
    const open = Number(c.open);
    const high = Number(c.high);
    const low = Number(c.low);
    const close = Number(c.close);
    const volume = Number.isFinite(Number(c.volume)) ? Number(c.volume) : 0;
    if (!Number.isFinite(openTimeMs) || openTimeMs <= 0) continue;
    if (!Number.isFinite(open) || !Number.isFinite(high) || !Number.isFinite(low) || !Number.isFinite(close)) continue;
    if (open <= 0 || close <= 0 || high < low) continue;
    byTime.set(openTimeMs, {
      openTimeMs,
      open,
      high,
      low,
      close,
      volume,
      closed: c.closed !== false,
    });
  }
  return Array.from(byTime.values()).sort((a, b) => a.openTimeMs - b.openTimeMs);
}
