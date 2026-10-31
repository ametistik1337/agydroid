package dev.borich.agydroid.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Transport Lifecycle States
 */
enum class TransportState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
    CLOSED
}

/**
 * Mcp Exception Hierarchy
 */
open class McpException(message: String, cause: Throwable? = null) : Exception(message, cause)
class McpRpcException(val code: Int, message: String, val data: JsonElement? = null) : McpException("[$code] $message")
class McpTimeoutException(message: String) : McpException(message)
class McpTransportException(message: String, cause: Throwable? = null) : McpException(message, cause)
class McpTransportClosedException(message: String) : McpException(message)

/**
 * Unified Asynchronous MCP Transport Interface (Stdio, SSE, In-Process)
 */
interface McpTransport {
    val state: StateFlow<TransportState>
    val isConnected: Boolean
        get() = state.value == TransportState.CONNECTED
    val notifications: Flow<JsonRpcNotification>

    suspend fun start()
    suspend fun sendRequest(method: String, params: JsonElement? = null): JsonRpcResponse
    suspend fun sendRequest(method: String, params: Any?): JsonRpcResponse
    suspend fun sendNotification(method: String, params: Any? = null)
    fun close()
}

/**
 * Unpack result or throw McpRpcException
 */
suspend fun McpTransport.call(method: String, params: Any? = null): JsonElement {
    val response = sendRequest(method, params)
    if (response.error != null) {
        throw McpRpcException(response.error.code, response.error.message, response.error.data)
    }
    return response.result ?: JsonObject()
}
