# LK_FX Multi-Provider Market Data Backend (OANDA + Deriv)

Zero-dependency Node.js (>= 22) server that keeps OANDA credentials strictly server-side, maintains persistent upstream feeds for OANDA v20 and Deriv WebSocket, manages per-instrument failover and candle provenance, and broadcasts normalized quotes to multiple clients over `/ws`.

## Environment Variables

Configure these in your hosting provider's secret manager (never commit real values):

| Variable | Required | Default | Purpose |
| --- | --- | --- | --- |
| `OANDA_API_TOKEN` | Yes (for OANDA primary) | `""` | OANDA v20 personal access token |
| `OANDA_ACCOUNT_ID` | Yes (for OANDA primary) | `""` | OANDA Practice/Demo or Live account ID |
| `OANDA_ENVIRONMENT` | No | `practice` | `practice` (`api-fxpractice.oanda.com` / `stream-fxpractice.oanda.com`) or `live` |
| `DERIV_APP_ID` | No | `1089` | Deriv WebSocket app ID |
| `PORT` | No | `8080` | Listening port |
| `ALLOWED_ORIGIN` | No | `""` | Optional allowed browser origin for CORS / WS Origin check |
| `HTTP_RATE_LIMIT_PER_MIN` | No | `120` | Per-IP HTTP request cap per minute |

## Endpoints

- `GET /health` — Readiness check, OANDA config boolean (no secrets), connected client count
- `GET /api/instruments` — Full configurable instrument registry & provider routing table
- `GET /api/quotes?symbols=EURUSD,XAUUSD,V75` — Latest normalized quotes with active provider & status (`LIVE`, `BACKUP_PROVIDER`, `RECONNECTING`, `DELAYED`, `DISCONNECTED`)
- `GET /api/candles?symbol=EURUSD&timeframe=H1&count=180` — Normalized OHLC candles (`M1`, `M5`, `M15`, `M30`, `H1`, `H4`, `D1`, `W1`, `MN1` on OANDA; `M1`–`D1` on Deriv) with provider provenance & transition audit log (never spliced across providers)
- `GET /api/providers/status` — Per-(provider, symbol) health monitor snapshots and recent failover transitions
- `WS /ws` — Multi-user WebSocket broadcast hub (`subscribe`, `unsubscribe`, `ping` messages)

## Android App Wiring

Set only the public backend URLs in the Android build environment / GitHub Actions secrets (never OANDA keys):

- `MARKET_DATA_BACKEND_URL=https://your-backend.example.com`
- `MARKET_DATA_WS_URL=wss://your-backend.example.com/ws`

## Hosting Requirements & Limitations

- Use an **always-on** container service with persistent WebSocket support (e.g., Railway, Fly.io, Render Starter+, or Google Cloud Run with `min-instances=1` and CPU always allocated).
- Do **not** rely on free sleeping hosts or serverless functions for continuous live streaming or gap-free historical tracking.
- Candles are kept in a bounded in-memory cache (`HistoricalDataManager`) and are **not** persisted to disk so provider redistribution/storage rules are respected.
- Verify your OANDA and Deriv commercial/redistribution agreements before serving multi-user public traffic; individual practice tokens are typically limited to personal/non-redistribution use.

## Local Run & Tests

```bash
cd backend
npm test
npm start
```
