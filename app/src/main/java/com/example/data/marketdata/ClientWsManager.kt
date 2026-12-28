package com.example.data.marketdata

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.pow

private const val TAG = "ClientWsManager"

/**
 * Persistent WebSocket client manager for subscribing to multiple instruments
 * from the backend multi-user market-data hub with exponential-backoff reconnection.
 */
class ClientWsManager(
    private val client: OkHttpClient,
    private val proxyClient: OandaProxyClient
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val subscriptions = ConcurrentHashMap.newKeySet<String>()
    private var socket: WebSocket? = null
    private var attempt = 0
    private var stopped = true

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _quoteUpdates = MutableSharedFlow<NormalizedQuote>(extraBufferCapacity = 64)
    val quoteUpdates: SharedFlow<NormalizedQuote> = _quoteUpdates.asSharedFlow()

    fun start(initialSymbols: Collection<String> = emptyList()) {
        val wsUrl = proxyClient.resolvedWsUrl() ?: return
        subscriptions.addAll(initialSymbols.map { SymbolMapping.canonicalSymbol(it) })
        if (!stopped) return
        stopped = false
        connect(wsUrl)
    }

    fun subscribe(symbol: String) {
        val sym = SymbolMapping.canonicalSymbol(symbol)
        subscriptions.add(sym)
        sendAction("subscribe", listOf(sym))
    }

    fun unsubscribe(symbol: String) {
        val sym = SymbolMapping.canonicalSymbol(symbol)
        subscriptions.remove(sym)
        sendAction("unsubscribe", listOf(sym))
    }

    private fun sendAction(action: String, symbols: List<String>) {
        if (symbols.isEmpty()) return
        val payload = JSONObject()
            .put("type", action)
            .put("symbols", JSONArray(symbols))
        runCatching { socket?.send(payload.toString()) }
    }

    private fun connect(wsUrl: String) {
        if (stopped) return
        _connectionStatus.value = ConnectionStatus.RECONNECTING
        val req = Request.Builder().url(wsUrl).build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                attempt = 0
                _connectionStatus.value = ConnectionStatus.LIVE
                if (subscriptions.isNotEmpty()) {
                    sendAction("subscribe", subscriptions.toList())
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val root = JSONObject(text)
                    if (root.optString("type") == "quote") {
                        val qObj = root.optJSONObject("data") ?: return
                        proxyClient.parseNormalizedQuote(qObj, System.currentTimeMillis())?.let {
                            _quoteUpdates.tryEmit(it)
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "Malformed backend WS quote: ${it.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Backend WS error: ${t.javaClass.simpleName}")
                scheduleReconnect(wsUrl)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!stopped) scheduleReconnect(wsUrl)
            }
        })
    }

    private fun scheduleReconnect(wsUrl: String) {
        if (stopped) return
        _connectionStatus.value = ConnectionStatus.RECONNECTING
        attempt += 1
        val delayMs = min(60_000.0, 2_000.0 * 2.0.pow((attempt - 1).coerceAtMost(6).toDouble())).toLong()
        scope.launch {
            delay(delayMs)
            if (!stopped) connect(wsUrl)
        }
    }

    fun stop() {
        stopped = true
        _connectionStatus.value = ConnectionStatus.DISCONNECTED
        runCatching { socket?.close(1000, "Client stopped") }
        socket = null
    }

    fun dispose() {
        stop()
        scope.cancel()
    }
}
