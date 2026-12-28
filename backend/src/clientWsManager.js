import crypto from "node:crypto";

const WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

function encodeFrame(text, opcode = 0x1) {
  const payload = Buffer.from(text, "utf8");
  const len = payload.length;
  let header;
  if (len < 126) {
    header = Buffer.alloc(2);
    header[0] = 0x80 | opcode;
    header[1] = len;
  } else if (len < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x80 | opcode;
    header[1] = 126;
    header.writeUInt16BE(len, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x80 | opcode;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(len), 2);
  }
  return Buffer.concat([header, payload]);
}

function decodeFrames(buffer) {
  const messages = [];
  let offset = 0;
  while (offset + 2 <= buffer.length) {
    const b0 = buffer[offset];
    const b1 = buffer[offset + 1];
    const opcode = b0 & 0x0f;
    const masked = (b1 & 0x80) !== 0;
    let payloadLen = b1 & 0x7f;
    let headerLen = 2;

    if (payloadLen === 126) {
      if (offset + 4 > buffer.length) break;
      payloadLen = buffer.readUInt16BE(offset + 2);
      headerLen = 4;
    } else if (payloadLen === 127) {
      if (offset + 10 > buffer.length) break;
      payloadLen = Number(buffer.readBigUInt64BE(offset + 2));
      headerLen = 10;
    }
    const maskLen = masked ? 4 : 0;
    if (offset + headerLen + maskLen + payloadLen > buffer.length) break;

    const payloadStart = offset + headerLen + maskLen;
    const data = Buffer.from(buffer.subarray(payloadStart, payloadStart + payloadLen));
    if (masked) {
      const mask = buffer.subarray(offset + headerLen, offset + headerLen + 4);
      for (let i = 0; i < data.length; i += 1) data[i] ^= mask[i % 4];
    }
    messages.push({ opcode, text: data.toString("utf8") });
    offset = payloadStart + payloadLen;
  }
  return { messages, remaining: buffer.subarray(offset) };
}

/**
 * Zero-dependency RFC 6455 multi-user WebSocket broadcast hub.
 * Supports simultaneous clients, per-client instrument subscriptions,
 * rate limiting, heartbeat pings, and automatic cleanup.
 */
export class ClientWsManager {
  constructor({ maxMessagesPerSec = 10, maxSubscriptionsPerClient = 60, heartbeatMs = 25_000 } = {}) {
    this.clients = new Set();
    this.maxMessagesPerSec = maxMessagesPerSec;
    this.maxSubscriptionsPerClient = maxSubscriptionsPerClient;
    this.heartbeatMs = heartbeatMs;
    this.heartbeatTimer = null;
  }

  startHeartbeat() {
    if (this.heartbeatTimer) return;
    this.heartbeatTimer = setInterval(() => {
      const ping = encodeFrame("", 0x9);
      for (const client of this.clients) {
        if (client.socket.destroyed) {
          this.clients.delete(client);
          continue;
        }
        try {
          client.socket.write(ping);
        } catch {
          this.clients.delete(client);
        }
      }
    }, this.heartbeatMs);
    this.heartbeatTimer.unref?.();
  }

  handleUpgrade(req, socket, { onSubscribe } = {}) {
    const key = req.headers["sec-websocket-key"];
    if (!key) {
      socket.write("HTTP/1.1 400 Bad Request\r\n\r\n");
      socket.destroy();
      return;
    }
    const accept = crypto.createHash("sha1").update(key + WS_GUID).digest("base64");
    socket.write(
      [
        "HTTP/1.1 101 Switching Protocols",
        "Upgrade: websocket",
        "Connection: Upgrade",
        `Sec-WebSocket-Accept: ${accept}`,
        "",
        "",
      ].join("\r\n")
    );

    const client = {
      id: crypto.randomUUID(),
      socket,
      subscriptions: new Set(),
      msgCount: 0,
      msgWindowStart: Date.now(),
      buffer: Buffer.alloc(0),
    };
    this.clients.add(client);

    const sendJson = (obj) => {
      if (!socket.destroyed) {
        socket.write(encodeFrame(JSON.stringify(obj), 0x1));
      }
    };
    client.sendJson = sendJson;

    sendJson({ type: "welcome", clientId: client.id });

    socket.on("data", (chunk) => {
      client.buffer = Buffer.concat([client.buffer, chunk]);
      const { messages, remaining } = decodeFrames(client.buffer);
      client.buffer = remaining;

      for (const m of messages) {
        if (m.opcode === 0x8) {
          socket.end();
          this.clients.delete(client);
          return;
        }
        if (m.opcode === 0x9) {
          socket.write(encodeFrame("", 0xa));
          continue;
        }
        if (m.opcode !== 0x1) continue;

        // Per-client rate limit protection
        const now = Date.now();
        if (now - client.msgWindowStart > 1000) {
          client.msgWindowStart = now;
          client.msgCount = 0;
        }
        client.msgCount += 1;
        if (client.msgCount > this.maxMessagesPerSec) {
          sendJson({ type: "error", message: "Rate limit exceeded" });
          continue;
        }

        let payload;
        try {
          payload = JSON.parse(m.text);
        } catch {
          sendJson({ type: "error", message: "Invalid JSON" });
          continue;
        }

        const syms = Array.isArray(payload.symbols) ? payload.symbols : [];
        if (payload.type === "subscribe") {
          for (const raw of syms) {
            if (client.subscriptions.size >= this.maxSubscriptionsPerClient) break;
            const sym = String(raw || "").trim().toUpperCase();
            if (sym) {
              client.subscriptions.add(sym);
              onSubscribe?.(sym, sendJson);
            }
          }
          sendJson({ type: "subscribed", symbols: Array.from(client.subscriptions) });
        } else if (payload.type === "unsubscribe") {
          for (const raw of syms) {
            client.subscriptions.delete(String(raw || "").trim().toUpperCase());
          }
          sendJson({ type: "subscribed", symbols: Array.from(client.subscriptions) });
        } else if (payload.type === "ping") {
          sendJson({ type: "pong", timestampMs: Date.now() });
        }
      }
    });

    socket.on("close", () => this.clients.delete(client));
    socket.on("error", () => this.clients.delete(client));
  }

  broadcastQuote(quote) {
    if (!quote || this.clients.size === 0) return;
    const frame = encodeFrame(JSON.stringify({ type: "quote", data: quote }), 0x1);
    for (const client of this.clients) {
      if (client.socket.destroyed) {
        this.clients.delete(client);
        continue;
      }
      if (client.subscriptions.has(quote.symbol) || client.subscriptions.has("*")) {
        try {
          client.socket.write(frame);
        } catch {
          this.clients.delete(client);
        }
      }
    }
  }

  clientCount() {
    return this.clients.size;
  }

  stop() {
    clearInterval(this.heartbeatTimer);
    this.heartbeatTimer = null;
    for (const client of this.clients) {
      try {
        client.socket.end(encodeFrame("", 0x8));
      } catch {
        // ignore
      }
    }
    this.clients.clear();
  }
}
