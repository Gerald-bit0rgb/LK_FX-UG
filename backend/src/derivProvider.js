import { TIMEFRAMES } from "./candleEngine.js";
import { normalizeQuote } from "./priceNormalizer.js";

/**
 * Official Deriv WebSocket provider (Node 22 native WebSocket).
 * Supports 24/7 Synthetic Indices (primary) and verified FX/Metals/Indices (backup).
 */
export class DerivProvider {
  constructor({
    appId = process.env.DERIV_APP_ID || "1089",
    wsHosts = [
      "wss://api.derivws.com/trading/v1/options/ws/public",
      `wss://ws.derivws.com/websockets/v3?app_id=${encodeURIComponent(process.env.DERIV_APP_ID || "1089")}`,
      `wss://ws.binaryws.com/websockets/v3?app_id=${encodeURIComponent(process.env.DERIV_APP_ID || "1089")}`,
    ],
    WebSocketImpl = globalThis.WebSocket,
  } = {}) {
    this.appId = appId;
    this.wsHosts = wsHosts;
    this.WebSocketImpl = WebSocketImpl;
    this.socket = null;
    this.hostIndex = 0;
    this.running = false;
    this.reconnectAttempt = 0;
    this.reqCounter = 1;
    this.pending = new Map();
    this.subscriptions = new Map(); // providerSymbol -> route
  }

  _send(obj) {
    if (this.socket && this.socket.readyState === 1) {
      this.socket.send(JSON.stringify(obj));
      return true;
    }
    return false;
  }

  _rpc(payload, timeoutMs = 10_000) {
    const reqId = this.reqCounter++;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(reqId);
        reject(new Error("Deriv RPC timeout"));
      }, timeoutMs);
      this.pending.set(reqId, {
        resolve: (data) => {
          clearTimeout(timer);
          resolve(data);
        },
        reject: (err) => {
          clearTimeout(timer);
          reject(err);
        },
      });
      if (!this._send({ ...payload, req_id: reqId })) {
        clearTimeout(timer);
        this.pending.delete(reqId);
        reject(new Error("Deriv WebSocket not connected"));
      }
    });
  }

  start(routes, { onQuote, onError, onActiveSymbols } = {}) {
    this.running = true;
    for (const r of routes) {
      const sym = r.mappings.DERIV?.providerSymbol;
      if (sym) this.subscriptions.set(sym, r);
    }

    const connect = () => {
      if (!this.running) return;
      const host = this.wsHosts[this.hostIndex % this.wsHosts.length];
      let ws;
      try {
        ws = new this.WebSocketImpl(host);
      } catch (err) {
        onError?.(`Deriv WS init failed: ${err?.message || "error"}`);
        this._scheduleReconnect(connect);
        return;
      }
      this.socket = ws;

      ws.addEventListener("open", async () => {
        this.reconnectAttempt = 0;
        // Dynamically verify active symbols offered by this Deriv host
        try {
          const resp = await this._rpc({ active_symbols: "brief", product_type: "basic" });
          const syms = new Set((resp.active_symbols || []).map((s) => s.symbol || s.underlying_symbol).filter(Boolean));
          if (syms.size > 0) onActiveSymbols?.(syms);
        } catch {
          // Non-fatal: continue with mapped symbols
        }
        // Subscribe to all tracked symbols
        let i = 0;
        for (const derivSym of this.subscriptions.keys()) {
          setTimeout(() => {
            if (this.running && this.socket === ws) {
              this._send({ ticks: derivSym, subscribe: 1 });
            }
          }, Math.floor(i / 4) * 150);
          i += 1;
        }
      });

      ws.addEventListener("message", (event) => {
        let root;
        try {
          root = JSON.parse(String(event.data));
        } catch {
          return;
        }
        const reqId = root.req_id ?? root.echo_req?.req_id;
        if (reqId && this.pending.has(reqId)) {
          const waiter = this.pending.get(reqId);
          this.pending.delete(reqId);
          if (root.error) waiter.reject(new Error(root.error.message || "Deriv API error"));
          else waiter.resolve(root);
          return;
        }
        if (root.msg_type === "tick" && root.tick) {
          const t = root.tick;
          const route = this.subscriptions.get(t.symbol);
          if (!route) return;
          const px = Number(t.quote);
          const bid = t.bid != null ? Number(t.bid) : px;
          const ask = t.ask != null ? Number(t.ask) : px;
          const tsMs = t.epoch ? Number(t.epoch) * 1000 : Date.now();
          onQuote?.(
            normalizeQuote({
              symbol: route.symbol,
              providerSymbol: t.symbol,
              category: route.category,
              provider: "DERIV",
              bid,
              ask,
              mid: px,
              timestampMs: tsMs,
              isBackup: route.primaryProvider !== "DERIV",
              statusDetail:
                route.primaryProvider === "DERIV"
                  ? `Deriv synthetic (${t.symbol})`
                  : `DERIV BACKUP (${t.symbol})`,
            })
          );
        }
      });

      const handleDrop = (reason) => {
        if (!this.running) return;
        for (const waiter of this.pending.values()) {
          waiter.reject(new Error("Deriv WebSocket disconnected"));
        }
        this.pending.clear();
        onError?.(reason);
        this.hostIndex = (this.hostIndex + 1) % this.wsHosts.length;
        this._scheduleReconnect(connect);
      };

      ws.addEventListener("error", () => handleDrop("Deriv WS error"));
      ws.addEventListener("close", () => handleDrop("Deriv WS closed"));
    };

    connect();
  }

  _scheduleReconnect(fn) {
    this.reconnectAttempt += 1;
    const delayMs = Math.min(60_000, 2_000 * 2 ** Math.min(5, this.reconnectAttempt - 1));
    setTimeout(fn, delayMs);
  }

  async fetchCandles(route, tfCode, count = 180) {
    const providerSymbol = route.mappings.DERIV?.providerSymbol;
    if (!providerSymbol) throw new Error(`Instrument ${route.symbol} is not mapped on Deriv`);
    const spec = TIMEFRAMES[tfCode];
    if (!spec || spec.derivSec == null) {
      throw new Error(`Timeframe ${tfCode} is not supported by Deriv API (use M1-D1)`);
    }
    const resp = await this._rpc({
      ticks_history: providerSymbol,
      style: "candles",
      granularity: spec.derivSec,
      count: Math.max(10, Math.min(500, Number(count) || 180)),
      end: "latest",
      adjust_start_time: 1,
    });
    const list = resp.candles || [];
    const candles = list.map((c, idx) => ({
      openTimeMs: Number(c.epoch) * 1000,
      open: Number(c.open),
      high: Number(c.high),
      low: Number(c.low),
      close: Number(c.close),
      volume: 0,
      closed: idx < list.length - 1,
    }));
    return { providerSymbol, candles };
  }

  stop() {
    this.running = false;
    try {
      this._send({ forget_all: "ticks" });
      this.socket?.close(1000, "Server shutdown");
    } catch {
      // ignore
    }
    this.socket = null;
  }
}
