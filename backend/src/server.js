import http from "node:http";
import { pathToFileURL } from "node:url";
import { InstrumentRegistry } from "./instrumentRegistry.js";
import { ProviderHealthMonitor } from "./healthMonitor.js";
import { FailoverManager } from "./failoverManager.js";
import { HistoricalDataManager } from "./historicalDataManager.js";
import { OandaProvider } from "./oandaProvider.js";
import { DerivProvider } from "./derivProvider.js";
import { ProviderRouter } from "./providerRouter.js";
import { ClientWsManager } from "./clientWsManager.js";
import { parseTimeframe } from "./candleEngine.js";

const DEFAULT_PORT = Number(process.env.PORT || 8080);
const ALLOWED_ORIGIN = (process.env.ALLOWED_ORIGIN || "").trim();
const HTTP_RATE_LIMIT_PER_MIN = Math.max(20, Number(process.env.HTTP_RATE_LIMIT_PER_MIN || 120));

function createRateLimiter({ maxPerMinute = HTTP_RATE_LIMIT_PER_MIN } = {}) {
  const buckets = new Map();
  const cleanupTimer = setInterval(() => {
    const now = Date.now();
    for (const [ip, entry] of buckets.entries()) {
      if (now - entry.windowStart > 120_000) buckets.delete(ip);
    }
  }, 60_000);
  cleanupTimer.unref?.();

  return {
    allow(ip) {
      const now = Date.now();
      let entry = buckets.get(ip);
      if (!entry || now - entry.windowStart >= 60_000) {
        entry = { windowStart: now, count: 0 };
        buckets.set(ip, entry);
      }
      entry.count += 1;
      return entry.count <= maxPerMinute;
    },
    stop() {
      clearInterval(cleanupTimer);
    },
  };
}

function getClientIp(req) {
  const xff = req.headers["x-forwarded-for"];
  if (typeof xff === "string" && xff.trim()) {
    return xff.split(",")[0].trim();
  }
  return req.socket?.remoteAddress || "unknown";
}

function applySecurityHeaders(req, res) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Cache-Control", "no-store");
  if (ALLOWED_ORIGIN) {
    const origin = req.headers.origin;
    if (ALLOWED_ORIGIN === "*" || origin === ALLOWED_ORIGIN) {
      res.setHeader("Access-Control-Allow-Origin", ALLOWED_ORIGIN === "*" ? "*" : origin);
      res.setHeader("Vary", "Origin");
      res.setHeader("Access-Control-Allow-Methods", "GET, OPTIONS");
      res.setHeader("Access-Control-Allow-Headers", "Content-Type");
    }
  }
}

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

/**
 * Factory to build an HTTP + WebSocket market-data server instance.
 * Exported for automated integration tests on ephemeral ports.
 */
export function createMarketDataServer({
  registry = new InstrumentRegistry(),
  healthMonitor = new ProviderHealthMonitor(),
  failoverManager = new FailoverManager(healthMonitor),
  historicalManager = new HistoricalDataManager(),
  oandaProvider = new OandaProvider(),
  derivProvider = new DerivProvider(),
  wsManager = new ClientWsManager(),
  rateLimitPerMinute = HTTP_RATE_LIMIT_PER_MIN,
} = {}) {
  const router = new ProviderRouter({
    registry,
    oandaProvider,
    derivProvider,
    healthMonitor,
    failoverManager,
    historicalManager,
  });

  const limiter = createRateLimiter({ maxPerMinute: rateLimitPerMinute });

  const server = http.createServer(async (req, res) => {
    applySecurityHeaders(req, res);

    if (req.method === "OPTIONS") {
      res.writeHead(204);
      res.end();
      return;
    }

    if (req.method !== "GET") {
      sendJson(res, 405, { error: "Method not allowed" });
      return;
    }

    const ip = getClientIp(req);
    if (!limiter.allow(ip)) {
      sendJson(res, 429, { error: "Rate limit exceeded. Please slow down." });
      return;
    }

    let url;
    try {
      url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
    } catch {
      sendJson(res, 400, { error: "Invalid request URL" });
      return;
    }

    const path = url.pathname;

    try {
      if (path === "/health") {
        sendJson(res, 200, {
          ok: true,
          service: "lkfx-market-data-backend",
          timestampMs: Date.now(),
          oandaConfigured: oandaProvider.isConfigured(),
          oandaEnvironment: oandaProvider.environment,
          connectedClients: wsManager.clientCount(),
        });
        return;
      }

      if (path === "/api/instruments") {
        sendJson(res, 200, {
          timestampMs: Date.now(),
          instruments: registry.getAllRoutes(),
        });
        return;
      }

      if (path === "/api/quotes") {
        const rawSymbols = url.searchParams.get("symbols");
        const symbols = rawSymbols
          ? rawSymbols
              .split(",")
              .map((s) => s.trim())
              .filter(Boolean)
              .slice(0, 80)
          : null;
        sendJson(res, 200, {
          timestampMs: Date.now(),
          quotes: router.getQuotes(symbols),
        });
        return;
      }

      if (path === "/api/candles") {
        const symbol = (url.searchParams.get("symbol") || "").trim();
        if (!symbol) {
          sendJson(res, 400, { error: "Query parameter 'symbol' is required" });
          return;
        }
        const tfCode = parseTimeframe(url.searchParams.get("timeframe") || "H1");
        if (!tfCode) {
          sendJson(res, 400, { error: "Unsupported timeframe. Use M1, M5, M15, M30, H1, H4, D1, W1, or MN1." });
          return;
        }
        const rawCount = Number(url.searchParams.get("count") || 180);
        const count = Number.isFinite(rawCount) ? Math.max(10, Math.min(500, Math.trunc(rawCount))) : 180;
        const series = await router.getCandles(symbol, tfCode, count);
        sendJson(res, 200, series);
        return;
      }

      if (path === "/api/providers/status") {
        sendJson(res, 200, {
          timestampMs: Date.now(),
          connectedClients: wsManager.clientCount(),
          ...router.statusReport(),
        });
        return;
      }

      sendJson(res, 404, { error: "Not found" });
    } catch (err) {
      const msg = String(err?.message || "Internal error");
      const status = msg.startsWith("Unknown instrument:") ? 404 : msg.includes("not configured") ? 503 : 502;
      // Never leak tokens, headers, or stack traces in HTTP responses or logs.
      sendJson(res, status, { error: msg.slice(0, 180) });
    }
  });

  server.on("upgrade", (req, socket) => {
    let url;
    try {
      url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
    } catch {
      socket.write("HTTP/1.1 400 Bad Request\r\n\r\n");
      socket.destroy();
      return;
    }

    if (url.pathname !== "/ws") {
      socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
      socket.destroy();
      return;
    }

    if (ALLOWED_ORIGIN && ALLOWED_ORIGIN !== "*") {
      const origin = req.headers.origin;
      if (origin && origin !== ALLOWED_ORIGIN) {
        socket.write("HTTP/1.1 403 Forbidden\r\n\r\n");
        socket.destroy();
        return;
      }
    }

    wsManager.handleUpgrade(req, socket, {
      onSubscribe: (symbol, sendJson) => {
        const snapshot = router.getQuote(symbol);
        if (snapshot) sendJson({ type: "quote", data: snapshot });
      },
    });
  });

  return {
    server,
    router,
    wsManager,
    startProviders() {
      wsManager.startHeartbeat();
      router.start({
        onQuote: (quote) => wsManager.broadcastQuote(quote),
      });
    },
    async close() {
      router.stop();
      wsManager.stop();
      limiter.stop();
      await new Promise((resolve) => {
        server.close(() => resolve());
        server.closeAllConnections?.();
      });
    },
  };
}

function isMainModule() {
  if (!process.argv[1]) return false;
  return import.meta.url === pathToFileURL(process.argv[1]).href;
}

if (isMainModule()) {
  const app = createMarketDataServer();
  app.startProviders();

  app.server.listen(DEFAULT_PORT, "0.0.0.0", () => {
    const oandaState = app.router.oanda.isConfigured()
      ? `configured (${app.router.oanda.environment})`
      : "not configured (Deriv backup active for eligible pairs)";
    console.log(`LK_FX market-data backend listening on port ${DEFAULT_PORT} | OANDA: ${oandaState}`);
  });

  const shutdown = async () => {
    console.log("Shutting down LK_FX market-data backend...");
    await app.close();
    process.exit(0);
  };

  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}
