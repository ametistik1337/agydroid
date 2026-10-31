package dev.borich.agydroid.mcp

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * MCP Server-Sent Events (SSE) Transport.
 * Implements MCP SSE Specification:
 * - Connects to SSE stream (GET /sse)
 * - Discovers HTTP POST endpoint from initial 'endpoint' event
 * - Dispatches JSON-RPC requests via HTTP POST
 * - Correlates responses from HTTP POST body or SSE event stream
 * - Exponential backoff auto-reconnection
 */
class SseMcpTransport(
    val serverName: String = "sse",
    val sseUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val connectTimeoutMs: Long = 15_000L,
    val requestTimeoutMs: Long = 30_000L,
    val maxReconnectAttempts: Int = 5,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Indefinite read timeout for SSE stream
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) : McpTransport {

    companion object {
        private const val TAG = "SseMcpTransport"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val gson = Gson()
    private val nextRequestId = AtomicLong(1L)
    private val isClosing = AtomicBoolean(false)
    private val reconnectCount = AtomicInteger(0)

    private val _state = MutableStateFlow(TransportState.DISCONNECTED)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<JsonRpcNotification>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val notifications: Flow<JsonRpcNotification> = _notifications.asSharedFlow()

    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<JsonRpcResponse>>()

    @Volatile
    private var eventSource: EventSource? = null

    @Volatile
    private var postEndpointUrl: String? = null

    @Volatile
    private var endpointDeferred: CompletableDeferred<String>? = null

    override suspend fun start() = withContext(Dispatchers.IO) {
        if (_state.value == TransportState.CONNECTED || _state.value == TransportState.CONNECTING) {
            return@withContext
        }
        _state.value = TransportState.CONNECTING
        reconnectCount.set(0)

        val deferred = CompletableDeferred<String>()
        endpointDeferred = deferred

        connectSse()

        try {
            withTimeout(connectTimeoutMs) {
                val resolvedPostUrl = deferred.await()
                postEndpointUrl = resolvedPostUrl
                if (!isClosing.get() && _state.value != TransportState.CLOSED) {
                    _state.value = TransportState.CONNECTED
                }
                Log.i(TAG, "[$serverName] Connected via SSE, postEndpoint=$resolvedPostUrl")
            }
        } catch (e: TimeoutCancellationException) {
            _state.value = TransportState.ERROR
            close()
            throw McpTimeoutException("Timed out waiting for SSE endpoint event from '$sseUrl' after ${connectTimeoutMs}ms")
        } catch (e: Exception) {
            _state.value = TransportState.ERROR
            close()
            throw McpTransportException("Failed to connect to SSE at '$sseUrl': ${e.message}", e)
        }
    }

    private fun connectSse() {
        val reqBuilder = Request.Builder()
            .url(sseUrl)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val factory = EventSources.createFactory(httpClient)
        eventSource = factory.newEventSource(reqBuilder.build(), createSseListener())
    }

    private fun createSseListener(): EventSourceListener {
        return object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                Log.d(TAG, "[$serverName] SSE connection opened (HTTP ${response.code})")
                reconnectCount.set(0)
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                when (type) {
                    "endpoint" -> {
                        val resolved = resolveEndpoint(sseUrl, data.trim())
                        postEndpointUrl = resolved
                        endpointDeferred?.complete(resolved)
                        if (!isClosing.get() && _state.value != TransportState.CLOSED) {
                            _state.value = TransportState.CONNECTED
                        }
                        Log.d(TAG, "[$serverName] Discovered endpoint: $resolved")
                    }
                    "message", null -> {
                        handleIncomingMessage(data.trim())
                    }
                    else -> {
                        Log.d(TAG, "[$serverName] Unknown SSE event type: $type, data: $data")
                    }
                }
            }

            override fun onClosed(eventSource: EventSource) {
                Log.w(TAG, "[$serverName] SSE connection closed by server")
                if (!isClosing.get()) {
                    triggerReconnect()
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val code = response?.code
                Log.e(TAG, "[$serverName] SSE failure (HTTP $code): ${t?.message}")
                if (!isClosing.get()) {
                    triggerReconnect()
                }
            }
        }
    }

    private fun resolveEndpoint(baseUri: String, endpointData: String): String {
        return try {
            val base = baseUri.toHttpUrl()
            base.resolve(endpointData)?.toString() ?: endpointData
        } catch (e: Exception) {
            if (endpointData.startsWith("http://") || endpointData.startsWith("https://")) {
                endpointData
            } else {
                "${baseUri.trimEnd('/')}/${endpointData.trimStart('/')}"
            }
        }
    }

    private fun handleIncomingMessage(data: String) {
        if (data.isEmpty()) return
        try {
            val element = JsonParser.parseString(data)
            if (!element.isJsonObject) return
            val obj = element.asJsonObject

            if (obj.has("id") && (obj.has("result") || obj.has("error"))) {
                val idElem = obj.get("id")
                val idStr = if (idElem.isJsonPrimitive) idElem.asString else idElem.toString()
                val response = gson.fromJson(obj, JsonRpcResponse::class.java)
                pendingRequests.remove(idStr)?.complete(response)
            } else if (obj.has("method")) {
                val notification = gson.fromJson(obj, JsonRpcNotification::class.java)
                _notifications.tryEmit(notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "[$serverName] Error parsing SSE payload: $data", e)
        }
    }

    private fun triggerReconnect() {
        if (isClosing.get()) return
        val currentAttempt = reconnectCount.incrementAndGet()
        if (currentAttempt > maxReconnectAttempts) {
            Log.e(TAG, "[$serverName] Max reconnect attempts ($maxReconnectAttempts) exceeded. Giving up.")
            _state.value = TransportState.ERROR
            val err = McpTransportException("SSE connection lost, reconnect failed after $maxReconnectAttempts attempts")
            pendingRequests.values.forEach { it.completeExceptionally(err) }
            pendingRequests.clear()
            return
        }

        _state.value = TransportState.RECONNECTING
        val backoffMs = min(1000L * (1 shl (currentAttempt - 1)), 16000L)
        Log.i(TAG, "[$serverName] Scheduling reconnect #$currentAttempt in ${backoffMs}ms")

        coroutineScope.launch(Dispatchers.IO) {
            delay(backoffMs)
            if (!isClosing.get()) {
                try {
                    connectSse()
                } catch (e: Exception) {
                    Log.e(TAG, "[$serverName] Reconnect attempt #$currentAttempt failed: ${e.message}")
                    triggerReconnect()
                }
            }
        }
    }

    override suspend fun sendRequest(method: String, params: JsonElement?): JsonRpcResponse = withContext(Dispatchers.IO) {
        check(state.value == TransportState.CONNECTED) { "SSE transport '$serverName' is not connected (${state.value})" }
        val targetUrl = postEndpointUrl ?: throw McpTransportException("No POST endpoint discovered for '$serverName'")

        val id = nextRequestId.getAndIncrement().toString()
        val request = JsonRpcRequest(id = id, method = method, params = params)
        val deferred = CompletableDeferred<JsonRpcResponse>()
        pendingRequests[id] = deferred

        try {
            val jsonPayload = gson.toJson(request)
            val requestBody = jsonPayload.toRequestBody(JSON_MEDIA_TYPE)

            val httpReqBuilder = Request.Builder()
                .url(targetUrl)
                .post(requestBody)
                .header("Content-Type", "application/json")

            headers.forEach { (k, v) -> httpReqBuilder.header(k, v) }

            val response = httpClient.newCall(httpReqBuilder.build()).execute()
            if (!response.isSuccessful) {
                response.close()
                pendingRequests.remove(id)
                throw McpRpcException(
                    code = response.code,
                    message = "HTTP POST failed with status ${response.code}: ${response.message}"
                )
            }

            val bodyString = response.body?.string()?.trim()
            if (!bodyString.isNullOrEmpty()) {
                try {
                    val parsed = JsonParser.parseString(bodyString)
                    if (parsed.isJsonObject) {
                        val obj = parsed.asJsonObject
                        if (obj.has("result") || obj.has("error")) {
                            val rpcResponse = gson.fromJson(obj, JsonRpcResponse::class.java)
                            pendingRequests.remove(id)
                            return@withContext rpcResponse
                        }
                    }
                } catch (_: Exception) {
                    // Body might be simple acknowledgment like "Accepted", await response from SSE stream
                }
            }

            // Await response from SSE stream
            return@withContext withTimeout(requestTimeoutMs) {
                deferred.await()
            }
        } catch (e: TimeoutCancellationException) {
            pendingRequests.remove(id)
            throw McpTimeoutException("Request '$method' (id=$id) timed out after ${requestTimeoutMs}ms")
        } catch (e: Exception) {
            pendingRequests.remove(id)
            throw e
        }
    }

    override suspend fun sendRequest(method: String, params: Any?): JsonRpcResponse {
        val jsonParams = if (params != null) gson.toJsonTree(params) else null
        return sendRequest(method, jsonParams)
    }

    override suspend fun sendNotification(method: String, params: Any?) = withContext(Dispatchers.IO) {
        check(state.value == TransportState.CONNECTED) { "SSE transport '$serverName' is not connected" }
        val targetUrl = postEndpointUrl ?: return@withContext

        val jsonParams = if (params != null) gson.toJsonTree(params) else null
        val notif = JsonRpcNotification(method = method, params = jsonParams)
        val jsonPayload = gson.toJson(notif)
        val requestBody = jsonPayload.toRequestBody(JSON_MEDIA_TYPE)

        val httpReq = Request.Builder()
            .url(targetUrl)
            .post(requestBody)
            .header("Content-Type", "application/json")
            .build()

        try {
            httpClient.newCall(httpReq).execute().close()
        } catch (e: IOException) {
            Log.w(TAG, "[$serverName] Failed to send notification '$method': ${e.message}")
        }
    }

    override fun close() {
        if (!isClosing.compareAndSet(false, true)) return
        _state.value = TransportState.CLOSED
        Log.i(TAG, "[$serverName] Closing SSE transport...")

        try {
            eventSource?.cancel()
        } catch (_: Exception) {}
        eventSource = null

        val closedException = McpTransportClosedException("Transport closed")
        pendingRequests.values.forEach { it.completeExceptionally(closedException) }
        pendingRequests.clear()

        coroutineScope.cancel()
    }
}
