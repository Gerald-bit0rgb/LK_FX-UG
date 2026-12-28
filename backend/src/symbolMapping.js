/**
 * Verified symbol mapping table for OANDA v20 and Deriv WebSocket API.
 * Preserves exact original provider symbol names for diagnostics.
 */
export const OANDA_SYMBOLS = {
  // Forex Majors & Crosses
  EURUSD: "EUR_USD",
  GBPUSD: "GBP_USD",
  USDJPY: "USD_JPY",
  USDCHF: "USD_CHF",
  AUDUSD: "AUD_USD",
  USDCAD: "USD_CAD",
  NZDUSD: "NZD_USD",
  EURGBP: "EUR_GBP",
  EURJPY: "EUR_JPY",
  GBPJPY: "GBP_JPY",
  AUDJPY: "AUD_JPY",
  EURCHF: "EUR_CHF",
  EURAUD: "EUR_AUD",
  GBPAUD: "GBP_AUD",
  CADJPY: "CAD_JPY",
  CHFJPY: "CHF_JPY",
  AUDCAD: "AUD_CAD",
  AUDNZD: "AUD_NZD",
  NZDJPY: "NZD_JPY",
  GBPCHF: "GBP_CHF",
  // Metals
  XAUUSD: "XAU_USD",
  XAGUSD: "XAG_USD",
  // Supported Indices
  NAS100: "NAS100_USD",
  US30: "US30_USD",
};

export const DERIV_FOREX_METALS_INDICES = {
  EURUSD: "frxEURUSD",
  GBPUSD: "frxGBPUSD",
  USDJPY: "frxUSDJPY",
  USDCHF: "frxUSDCHF",
  AUDUSD: "frxAUDUSD",
  USDCAD: "frxUSDCAD",
  NZDUSD: "frxNZDUSD",
  EURGBP: "frxEURGBP",
  EURJPY: "frxEURJPY",
  GBPJPY: "frxGBPJPY",
  AUDJPY: "frxAUDJPY",
  EURCHF: "frxEURCHF",
  EURAUD: "frxEURAUD",
  GBPAUD: "frxGBPAUD",
  CADJPY: "frxCADJPY",
  CHFJPY: "frxCHFJPY",
  AUDCAD: "frxAUDCAD",
  AUDNZD: "frxAUDNZD",
  NZDJPY: "frxNZDJPY",
  GBPCHF: "frxGBPCHF",
  XAUUSD: "frxXAUUSD",
  XAGUSD: "frxXAGUSD",
  // Verified OTC index CFD equivalents (note: pricing/hours can differ from OANDA)
  NAS100: "OTC_NDX",
  US30: "OTC_DJI",
};

export const DERIV_SYNTHETICS = {
  V75: "R_75",
  V100: "R_100",
  V50: "R_50",
  V25: "R_25",
  V10: "R_10",
  V75_1S: "1HZ75V",
  V100_1S: "1HZ100V",
  BOOM1000: "BOOM1000",
  CRASH1000: "CRASH1000",
  BOOM500: "BOOM500",
  CRASH500: "CRASH500",
  STEP: "stpRNG",
};

const ALIASES = {
  SLV: "XAGUSD",
  QQQ: "NAS100",
  DIA: "US30",
  "XAU/USD": "XAUUSD",
  "XAG/USD": "XAGUSD",
  XAU_USD: "XAUUSD",
  XAG_USD: "XAGUSD",
  NAS100_USD: "NAS100",
  US30_USD: "US30",
};

const FX_PAIR_SEPARATOR_RE = /^[A-Z]{3}[/_][A-Z]{3}$/;

export function canonicalSymbol(raw) {
  const clean = String(raw || "").trim().toUpperCase();
  if (ALIASES[clean]) return ALIASES[clean];
  if (DERIV_SYNTHETICS[clean]) return clean;
  if (FX_PAIR_SEPARATOR_RE.test(clean)) {
    return clean.replace(/[_/]/g, "");
  }
  return clean;
}

export function getProviderSymbol(symbol, provider) {
  const sym = canonicalSymbol(symbol);
  if (provider === "OANDA") return OANDA_SYMBOLS[sym] || null;
  if (provider === "DERIV") return DERIV_SYNTHETICS[sym] || DERIV_FOREX_METALS_INDICES[sym] || null;
  return null;
}
