import { OANDA_SYMBOLS, DERIV_FOREX_METALS_INDICES, DERIV_SYNTHETICS, canonicalSymbol } from "./symbolMapping.js";

/**
 * Configurable per-instrument routing table:
 * - Forex -> Primary: OANDA | Secondary: DERIV
 * - Supported Indices -> Primary: OANDA | Secondary: DERIV
 * - Metals -> Primary: OANDA | Secondary: DERIV
 * - Deriv Synthetic Indices -> Primary: DERIV | Secondary: NONE
 */
const INDEX_SET = new Set(["NAS100", "US30"]);
const METAL_SET = new Set(["XAUUSD", "XAGUSD"]);

function buildRegistry() {
  const table = new Map();

  for (const [symbol, oandaSym] of Object.entries(OANDA_SYMBOLS)) {
    const category = INDEX_SET.has(symbol)
      ? "INDICES"
      : METAL_SET.has(symbol)
        ? "METALS"
        : "FOREX";
    const derivSym = DERIV_FOREX_METALS_INDICES[symbol] || null;
    table.set(symbol, {
      symbol,
      category,
      primaryProvider: "OANDA",
      secondaryProvider: derivSym ? "DERIV" : "NONE",
      mappings: {
        OANDA: { providerSymbol: oandaSym, verifiedEquivalent: true },
        ...(derivSym
          ? {
              DERIV: {
                providerSymbol: derivSym,
                verifiedEquivalent: true,
                pricingNote: category === "INDICES" ? "Deriv OTC index CFD proxy; pricing may differ slightly from OANDA" : "Deriv FX/Metal backup",
              },
            }
          : {}),
      },
    });
  }

  for (const [symbol, derivSym] of Object.entries(DERIV_SYNTHETICS)) {
    table.set(symbol, {
      symbol,
      category: "DERIV_SYNTHETIC",
      primaryProvider: "DERIV",
      secondaryProvider: "NONE",
      mappings: {
        DERIV: { providerSymbol: derivSym, verifiedEquivalent: true },
      },
    });
  }

  return table;
}

export class InstrumentRegistry {
  constructor() {
    this.routes = buildRegistry();
  }

  getRoute(rawSymbol) {
    return this.routes.get(canonicalSymbol(rawSymbol)) || null;
  }

  getAllRoutes() {
    return Array.from(this.routes.values());
  }

  getRoutesByPrimary(provider) {
    return this.getAllRoutes().filter((r) => r.primaryProvider === provider);
  }

  /**
   * Updates verified active_symbols availability reported dynamically by Deriv API.
   */
  applyDerivActiveSymbols(activeSymbolSet) {
    for (const route of this.routes.values()) {
      const derivMap = route.mappings.DERIV;
      if (!derivMap) continue;
      derivMap.verifiedEquivalent = activeSymbolSet.has(derivMap.providerSymbol);
      if (route.primaryProvider === "OANDA" && !derivMap.verifiedEquivalent) {
        route.secondaryProvider = "NONE";
      } else if (route.primaryProvider === "OANDA" && derivMap.verifiedEquivalent) {
        route.secondaryProvider = "DERIV";
      }
    }
  }
}
