# MCP Transports Architecture & Implementation Blueprint (M3-2)

## 1. Observation

1. **Gradle Dependencies Analysis (`app/build.gradle.kts`)**:
   - `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0` (lines 84)
   - `com.google.code.gson:gson:2.10.1` (line 85)
   - `com.squareup.okhttp3:okhttp:4.12.0` (line 88)
   - `com.squareup.okhttp3:okhttp-sse:4.12.0` (line 89)
   - `com.github.topjohnwu.libsu:core:5.2.2` (line 95)
   - `com.github.topjohnwu.libsu:io:5.2.2` (line 96)
   - *Result*: All necessary network, SSE, root execution, and JSON parsing libraries are already fully declared and available in the project. No new dependencies or Gradle modifications are required.

2. **Root & Shell Access in Codebase**:
   - `AgyApplication.kt:26-31`: Configures `Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).setTimeout(15))`.
   - `AgyProcessManager.kt:87`: Root detection idiom `Shell.isAppGrantedRoot() == true || Shell.getShell().isRoot`.
   - `NativeAgentEngine.kt`: Uses `Shell.cmd(...)` for one-off commands.
   - *Result*: `libsu` is used for global root state and batch execution. For continuous bidirectional streaming stdio processes (Node.js/Python), `ProcessBuilder("su", "--mount-master", "-c", ...)` with standard Java stream wrappers (`process.inputStream`, `process.outputStream`) is the optimal mechanism, with `libsu` providing root availability checks and process group termination (`kill -9 $pid`).

3. **OkHttp SSE API Inspection**:
   - Verified `okhttp3.sse.EventSources.createFactory(OkHttpClient)` and `okhttp3.sse.EventSourceListener` in `okhttp-sse:4.12.0`.
   - Callbacks: `onOpen(eventSource, response)`, `onEvent(eventSource, id, type, data)`, `onClosed(eventSource)`, `onFailure(eventSource, t, response)`.
   - *Result*: EventSourceListener natively provides event-driven processing of `endpoint` discovery events and subsequent `message` events.

4. **Peer Explorer Boundaries**:
   - `explorer_m3_1`: Responsible for `mcp_config.json`, `McpModels.kt` (protocol schemas & tool definitions), and `NativeMobileMcpServer.kt`.
   - `explorer_m3_2` (Current): Responsible for `McpTransport.kt`, `StdioRootMcpTransport.kt`, and `SseMcpTransport.kt`.
   - `explorer_m3_3`: Responsible for `McpClientManager.kt` and `NativeAgentEngine.kt` integration.

---

## 2. Logic Chain

1. **Bidirectional Coroutine Concurrency**:
   - Both Stdio and SSE transports are asynchronous and multiplexed: requests can be sent concurrently, and responses or notifications may arrive at any time.
   - Using a thread-safe correlation map `ConcurrentHashMap<Long, CompletableDeferred<JsonRpcResponse>>` maps request IDs to suspended callers.
   - Mutex-guarded writing ensures that concurrent `sendRequest` or notification calls never interleave bytes on the stdio pipe or network socket.

2. **Android Environment Nuances for Stdio CLI Servers**:
   - Android standard `ProcessBuilder` PATH only includes `/system/bin` and `/system/xbin`. Node.js and Python runtimes typically reside in Termux (`/data/data/com.termux/files/usr/bin`) or `/data/local/tmp`.
   - In non-root mode, `PATH` must be explicitly augmented with `/data/data/com.termux/files/usr/bin:/data/local/tmp/bin`.
   - Python by default enables standard I/O block buffering when connected to pipes. Without `PYTHONUNBUFFERED=1` or `-u`, stdout lines are held in a 4KB/8KB internal buffer, causing JSON-RPC calls to hang indefinitely. Injecting `PYTHONUNBUFFERED=1` and `NODE_NO_WARNINGS=1` is mandatory.
   - When running via root `su`, `--mount-master` grants access to all Android storage namespaces (preventing isolated storage sandbox restrictions).

3. **Lifecycle, Watchdogs, and Process Killing**:
   - When `close()` is called, stdio `stdin` is closed first (sending EOF), giving well-behaved MCP servers a chance to terminate gracefully.
   - A configurable watchdog timeout (`gracefulStopTimeoutMs`, default 2000ms) awaits normal exit before calling `process.destroy()` (SIGTERM) followed by `process.destroyForcibly()` (SIGKILL).
   - In root mode on Android, `su` wraps the child process. To ensure no orphan child processes remain, reflection extracts the PID and `Shell.cmd("kill -9 $pid")` cleans up the process tree.

4. **SSE Endpoint Discovery and Two-Phase Communication**:
   - Per MCP SSE specification, connecting to the SSE stream (`GET /sse`) returns an initial event `event: endpoint\ndata: <uri>`.
   - The transport must suspend in `start()` until the `endpoint` event is received and resolved (using `baseUrl.toHttpUrl().resolve(data)`), ensuring the client never sends requests before the server has established session routing.
   - JSON-RPC requests are dispatched via HTTP POST to the discovered URI. Some servers return `202 Accepted` and emit the response on the SSE stream; other servers return `200 OK` with the JSON-RPC response directly in the POST body. The transport must support both seamlessly.
   - Reconnection logic with exponential backoff (1s, 2s, 4s... up to 16s) ensures resilience against transient mobile Wi-Fi/cellular drops.

---

## 3. Caveats

1. **Termux / Local Binary Permissions**: Non-root processes cannot execute binaries in `/sdcard` due to `noexec` mount flags on Android storage. CLI binaries must reside in `/data/data/<package>/...` or `/data/local/tmp` with executable permissions (`chmod 755`).
2. **SELinux in Root Mode**: Some strict Samsung/Knox kernels enforce SELinux domains that block `su` from spawning background daemons without permissive domain switching. Using `FLAG_MOUNT_MASTER` via `libsu` minimizes this friction.
3. **SSE Connection Limits**: Mobile devices may drop idle HTTP connections when entering Doze mode. For long-running SSE transports, keep-alive headers and reconnection logic are required.
4. **ID Collision**: Request IDs must be monotonically increasing using an `AtomicLong` scoped per transport instance.

---

## 4. Conclusion & Concrete Class Blueprints

The MCP Transports subsystem consists of three primary source files located in `app/src/main/java/dev/borich/agydroid/mcp/`:
1. `McpTransport.kt`: Core interface, transport lifecycle state, common JSON-RPC models, and exceptions.
2. `StdioRootMcpTransport.kt`: Bidirectional stdio process runner supporting both `su` root and fallback non-root execution.
3. `SseMcpTransport.kt`: Network SSE client with endpoint discovery, HTTP POST request routing, and reconnection logic.

### 4.1. File: `app/src/main/java/dev/borich/agydroid/mcp/McpTransport.kt`

```kotlin
package dev.borich.agydroid.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Состояния жизненного цикла транспорта MCP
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
 * Базовые модели JSON-RPC 2.0 для MCP транспортов
 */
data class JsonRpcRequest(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: Long,
    @SerializedName("method") val method: String,
    @SerializedName("params") val params: JsonElement? = null
)

data class JsonRpcResponse(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: Long? = null,
    @SerializedName("result") val result: JsonElement? = null,
    @SerializedName("error") val error: JsonRpcError? = null
) {
    val isSuccess: Boolean get() = error == null && result != null
}

data class JsonRpcError(
    @SerializedName("code") val code: Int,
    @SerializedName("message") val message: String,
    @SerializedName("data") val data: JsonElement? = null
)

data class JsonRpcNotification(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("method") val method: String,
    @SerializedName("params") val params: JsonElement? = null
)

object JsonRpcErrorCodes {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603
    const val SERVER_NOT_INITIALIZED = -32002
    const val TIMEOUT = -32000
    const val CONNECTION_CLOSED = -32001
}

// Исключения MCP
open class McpException(message: String, cause: Throwable? = null) : Exception(message, cause)
class McpRpcException(val code: Int, message: String, val data: JsonElement? = null) : McpException("[$code] $message")
class McpTimeoutException(message: String) : McpException(message)
class McpTransportException(message: String, cause: Throwable? = null) : McpException(message, cause)
class McpTransportClosedException(message: String) : McpException(message)

/**
 * Унифицированный асинхронный интерфейс для MCP транспортов (Stdio, SSE, In-Process)
 */
interface McpTransport {
    /**
     * Текущее состояние подключения
     */
    val state: StateFlow<TransportState>

    /**
     * Поток входящих JSON-RPC нотификаций от сервера
     */
    val notifications: Flow<JsonRpcNotification>

    /**
     * Инициализация и запуск транспорта (запуск процесса или открытие SSE стрима)
     */
    suspend fun start()

    /**
     * Отправка запроса с JsonElement параметрами
     */
    suspend fun sendRequest(method: String, params: JsonElement? = null): JsonRpcResponse

    /**
     * Отправка запроса с сериализуемым объектом
     */
    suspend fun sendRequest(method: String, params: Any?): JsonRpcResponse

    /**
     * Отправка нотификации (без ожидания ответа)
     */
    suspend fun sendNotification(method: String, params: Any? = null)

    /**
     * Остановка транспорта и освобождение системных ресурсов
     */
    fun close()
}

/**
 * Удобное расширение для распаковки result или генерации McpRpcException
 */
suspend fun McpTransport.call(method: String, params: Any? = null): JsonElement {
    val response = sendRequest(method, params)
    if (response.error != null) {
        throw McpRpcException(response.error.code, response.error.message, response.error.data)
    }
    return response.result ?: JsonObject()
}
```

---

### 4.2. File: `app/src/main/java/dev/borich/agydroid/mcp/StdioRootMcpTransport.kt`

```kotlin
package dev.borich.agydroid.mcp

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred

/**
 * MCP транспорт для исполнения локальных CLI серверов (Node.js, Python, бинарники)
 * через stdin/stdout с поддержкой root-привилегий (libsu/su) и fallback на обычный ProcessBuilder.
 */
class StdioRootMcpTransport(
    val serverName: String,
    val command: String,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val workingDir: File? = null,
    val useRoot: Boolean = true,
    val requestTimeoutMs: Long = 30_000L,
    val gracefulStopTimeoutMs: Long = 2_000L,
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) : McpTransport {

    companion object {
        private const val TAG = "StdioRootMcpTransport"
        private const val TERMUX_BIN_PATH = "/data/data/com.termux/files/usr/bin"
        private const val LOCAL_TMP_BIN = "/data/local/tmp/bin"
    }

    private val gson = Gson()
    private val nextRequestId = AtomicLong(1L)
    private val isClosing = AtomicBoolean(false)

    private val _state = MutableStateFlow(TransportState.DISCONNECTED)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<JsonRpcNotification>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val notifications: Flow<JsonRpcNotification> = _notifications.asSharedFlow()

    private val pendingRequests = ConcurrentHashMap<Long, CompletableDeferred<JsonRpcResponse>>()
    private val writeMutex = Mutex()

    @Volatile
    private var process: Process? = null
    @Volatile
    private var stdinWriter: BufferedWriter? = null
    @Volatile
    private var isRootActive: Boolean = false
    @Volatile
    private var activePid: Int? = null

    override suspend fun start() = withContext(Dispatchers.IO) {
        if (_state.value == TransportState.CONNECTED || _state.value == TransportState.CONNECTING) {
            return@withContext
        }
        _state.value = TransportState.CONNECTING

        try {
            val rootAvailable = useRoot && checkRootPrivilege()
            isRootActive = rootAvailable

            val proc = if (rootAvailable) {
                spawnRootProcess()
            } else {
                spawnStandardProcess()
            }
            process = proc
            activePid = extractProcessPid(proc)

            stdinWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

            // Запуск корутин чтения stdout и stderr
            startStdoutReader(proc)
            startStderrReader(proc)

            _state.value = TransportState.CONNECTED
            Log.i(TAG, "[$serverName] Stdio process started (pid=$activePid, root=$isRootActive)")
        } catch (e: Exception) {
            _state.value = TransportState.ERROR
            Log.e(TAG, "[$serverName] Failed to start stdio process: ${e.message}", e)
            close()
            throw McpTransportException("Failed to spawn MCP server '$serverName': ${e.message}", e)
        }
    }

    private fun checkRootPrivilege(): Boolean {
        return try {
            Shell.isAppGrantedRoot() == true || Shell.getShell().isRoot
        } catch (e: Exception) {
            Log.w(TAG, "[$serverName] Root check failed: ${e.message}")
            false
        }
    }

    private fun spawnRootProcess(): Process {
        val envPairs = mutableMapOf<String, String>()
        // Termux & Android root PATH defaults
        envPairs["PATH"] = "$TERMUX_BIN_PATH:$LOCAL_TMP_BIN:/sbin:/system/sbin:/system/bin:/system/xbin"
        envPairs["HOME"] = "/data/local/tmp"
        envPairs["TMPDIR"] = "/data/local/tmp"
        envPairs["PYTHONUNBUFFERED"] = "1"
        envPairs["NODE_NO_WARNINGS"] = "1"
        envPairs.putAll(env)

        val envExports = envPairs.entries.joinToString(" ") { (k, v) ->
            "export $k=\"${escapeQuotes(v)}\";"
        }

        val quotedArgs = args.joinToString(" ") { quoteShellArg(it) }
        val fullExec = if (quotedArgs.isNotEmpty()) "$command $quotedArgs" else command
        val shellCommand = "$envExports exec $fullExec"

        Log.d(TAG, "[$serverName] Spawning root shell: su --mount-master -c '$shellCommand'")

        return try {
            ProcessBuilder("su", "--mount-master", "-c", shellCommand)
                .directory(workingDir ?: File("/data/local/tmp"))
                .start()
        } catch (e: Exception) {
            Log.w(TAG, "[$serverName] su --mount-master failed, falling back to standard su: ${e.message}")
            ProcessBuilder("su", "-c", shellCommand)
                .directory(workingDir ?: File("/data/local/tmp"))
                .start()
        }
    }

    private fun spawnStandardProcess(): Process {
        val cmdList = listOf(command) + args
        val pb = ProcessBuilder(cmdList)
        if (workingDir != null) pb.directory(workingDir)

        val pbEnv = pb.environment()
        val currentPath = pbEnv["PATH"] ?: "/system/bin:/system/xbin"
        pbEnv["PATH"] = "$TERMUX_BIN_PATH:$LOCAL_TMP_BIN:$currentPath"
        pbEnv["HOME"] = workingDir?.absolutePath ?: "/data/local/tmp"
        pbEnv["TMPDIR"] = "/data/local/tmp"
        pbEnv["PYTHONUNBUFFERED"] = "1"
        pbEnv["NODE_NO_WARNINGS"] = "1"
        pbEnv.putAll(env)

        Log.d(TAG, "[$serverName] Spawning standard process: ${cmdList.joinToString(" ")}")
        return pb.start()
    }

    private fun startStdoutReader(proc: Process) {
        coroutineScope.launch(Dispatchers.IO) {
            val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
            try {
                while (isActive) {
                    val line = reader.readLine() ?: break // EOF
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    handleIncomingLine(trimmed)
                }
            } catch (e: IOException) {
                if (isActive && !isClosing.get()) {
                    Log.e(TAG, "[$serverName] Stdout read error: ${e.message}")
                }
            } finally {
                handleProcessExit(proc)
            }
        }
    }

    private fun startStderrReader(proc: Process) {
        coroutineScope.launch(Dispatchers.IO) {
            val reader = BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8))
            try {
                while (isActive) {
                    val line = reader.readLine() ?: break
                    Log.w(TAG, "[$serverName stderr] $line")
                }
            } catch (_: IOException) {
                // Ignore upon process termination
            }
        }
    }

    private fun handleIncomingLine(line: String) {
        try {
            val element = JsonParser.parseString(line)
            if (!element.isJsonObject) return
            val obj = element.asJsonObject

            if (obj.has("id") && (obj.has("result") || obj.has("error"))) {
                // Response
                val id = obj.get("id").asLong
                val response = gson.fromJson(obj, JsonRpcResponse::class.java)
                val deferred = pendingRequests.remove(id)
                deferred?.complete(response)
            } else if (obj.has("method")) {
                // Notification
                val notif = gson.fromJson(obj, JsonRpcNotification::class.java)
                _notifications.tryEmit(notif)
            }
        } catch (e: Exception) {
            Log.w(TAG, "[$serverName] Failed to parse stdout JSON line: $line", e)
        }
    }

    private fun handleProcessExit(proc: Process) {
        if (isClosing.get()) return
        val exitCode = try { proc.exitValue() } catch (_: Exception) { -1 }
        Log.w(TAG, "[$serverName] Process terminated with exitCode=$exitCode")

        _state.value = TransportState.DISCONNECTED
        val errorException = McpTransportException("Server '$serverName' process terminated (exitCode=$exitCode)")
        pendingRequests.values.forEach { it.completeExceptionally(errorException) }
        pendingRequests.clear()
    }

    override suspend fun sendRequest(method: String, params: JsonElement?): JsonRpcResponse {
        check(state.value == TransportState.CONNECTED) { "Transport '$serverName' is not connected (${state.value})" }

        val id = nextRequestId.getAndIncrement()
        val request = JsonRpcRequest(id = id, method = method, params = params)
        val deferred = CompletableDeferred<JsonRpcResponse>()
        pendingRequests[id] = deferred

        try {
            val jsonLine = gson.toJson(request)
            writeLine(jsonLine)

            return withTimeout(requestTimeoutMs) {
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

    override suspend fun sendNotification(method: String, params: Any?) {
        check(state.value == TransportState.CONNECTED) { "Transport '$serverName' is not connected" }
        val jsonParams = if (params != null) gson.toJsonTree(params) else null
        val notif = JsonRpcNotification(method = method, params = jsonParams)
        writeLine(gson.toJson(notif))
    }

    private suspend fun writeLine(line: String) = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            val writer = stdinWriter ?: throw McpTransportException("Stdin is not open for '$serverName'")
            writer.write(line)
            writer.newLine()
            writer.flush()
        }
    }

    override fun close() {
        if (!isClosing.compareAndSet(false, true)) return
        _state.value = TransportState.CLOSED
        Log.i(TAG, "[$serverName] Closing transport...")

        // 1. Закрываем stdin для сигнала EOF
        try {
            stdinWriter?.flush()
            stdinWriter?.close()
        } catch (_: Exception) {}
        stdinWriter = null

        // 2. Отменяем зависшие запросы
        val closedException = McpTransportClosedException("Transport closed")
        pendingRequests.values.forEach { it.completeExceptionally(closedException) }
        pendingRequests.clear()

        // 3. Graceful остановка процесса с эскалацией до SIGKILL
        val proc = process
        val pid = activePid
        val isRoot = isRootActive

        if (proc != null) {
            coroutineScope.launch(Dispatchers.IO) {
                try {
                    val exited = proc.waitFor(graceStopTimeout(gracefulStopTimeoutMs), TimeUnit.MILLISECONDS)
                    if (!exited) {
                        proc.destroy() // SIGTERM
                        val terminated = proc.waitFor(500, TimeUnit.MILLISECONDS)
                        if (!terminated) {
                            proc.destroyForcibly() // SIGKILL
                        }
                    }
                } catch (_: Exception) {
                    proc.destroyForcibly()
                }

                // В root-режиме подчищаем процесс через su kill -9
                if (isRoot && pid != null) {
                    try {
                        Shell.cmd("kill -9 $pid 2>/dev/null").exec()
                    } catch (_: Exception) {}
                }
            }
        }

        coroutineScope.cancel()
    }

    private fun graceStopTimeout(ms: Long): Long = if (ms > 0) ms else 1000L

    private fun extractProcessPid(proc: Process): Int? {
        return try {
            val pidMethod = proc.javaClass.getMethod("pid")
            (pidMethod.invoke(proc) as? Number)?.toInt()
        } catch (_: Exception) {
            try {
                val field = proc.javaClass.getDeclaredField("pid")
                field.isAccessible = true
                field.getInt(proc)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun escapeQuotes(s: String): String = s.replace("\"", "\\\"")

    private fun quoteShellArg(arg: String): String {
        return if (arg.contains(" ") || arg.contains("\"") || arg.contains("'")) {
            "\"" + arg.replace("\"", "\\\"") + "\""
        } else {
            arg
        }
    }
}
```

---

### 4.3. File: `app/src/main/java/dev/borich/agydroid/mcp/SseMcpTransport.kt`

```kotlin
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * MCP транспорт по протоколу Server-Sent Events (SSE).
 * Поддерживает Endpoint Discovery (получение адреса POST из события 'endpoint'),
 * асинхронную отправку JSON-RPC запросов через HTTP POST, корреляцию ответов и автореконнект.
 */
class SseMcpTransport(
    val serverName: String,
    val sseUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val connectTimeoutMs: Long = 15_000L,
    val requestTimeoutMs: Long = 30_000L,
    val maxReconnectAttempts: Int = 5,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Бесконечный таймаут для SSE стрима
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

    private val pendingRequests = ConcurrentHashMap<Long, CompletableDeferred<JsonRpcResponse>>()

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

        // Ожидаем Endpoint Discovery из начального события SSE 'endpoint'
        try {
            withTimeout(connectTimeoutMs) {
                val resolvedPostUrl = deferred.await()
                postEndpointUrl = resolvedPostUrl
                _state.value = TransportState.CONNECTED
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
                        _state.value = TransportState.CONNECTED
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
                val id = obj.get("id").asLong
                val response = gson.fromJson(obj, JsonRpcResponse::class.java)
                pendingRequests.remove(id)?.complete(response)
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
                connectSse()
            }
        }
    }

    override suspend fun sendRequest(method: String, params: JsonElement?): JsonRpcResponse {
        check(state.value == TransportState.CONNECTED) { "Transport '$serverName' not connected (${state.value})" }
        val targetUrl = postEndpointUrl ?: throw McpTransportException("No POST endpoint discovered for '$serverName'")

        val id = nextRequestId.getAndIncrement()
        val request = JsonRpcRequest(id = id, method = method, params = params)
        val deferred = CompletableDeferred<JsonRpcResponse>()
        pendingRequests[id] = deferred

        try {
            val requestBody = gson.toJson(request).toRequestBody(JSON_MEDIA_TYPE)
            val httpReqBuilder = Request.Builder()
                .url(targetUrl)
                .post(requestBody)

            headers.forEach { (k, v) -> httpReqBuilder.header(k, v) }

            val response = withContext(Dispatchers.IO) {
                httpClient.newCall(httpReqBuilder.build()).execute()
            }

            if (!response.isSuccessful) {
                pendingRequests.remove(id)
                val errBody = response.body?.string() ?: ""
                throw McpTransportException("POST $targetUrl failed with HTTP ${response.code}: $errBody")
            }

            // Некоторые серверы возвращают ответ сразу в теле POST (200 OK)
            val bodyStr = response.body?.string()?.trim()
            if (response.code == 200 && !bodyStr.isNullOrEmpty()) {
                try {
                    val parsed = gson.fromJson(bodyStr, JsonRpcResponse::class.java)
                    if (parsed.id == id) {
                        pendingRequests.remove(id)
                        deferred.complete(parsed)
                        return parsed
                    }
                } catch (_: Exception) {}
            }

            // Иначе ответ ожидается асинхронно через поток SSE (202 Accepted)
            return withTimeout(requestTimeoutMs) {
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

    override suspend fun sendNotification(method: String, params: Any?) {
        check(state.value == TransportState.CONNECTED) { "Transport '$serverName' not connected" }
        val targetUrl = postEndpointUrl ?: throw McpTransportException("No POST endpoint discovered")

        val jsonParams = if (params != null) gson.toJsonTree(params) else null
        val notif = JsonRpcNotification(method = method, params = jsonParams)

        withContext(Dispatchers.IO) {
            val requestBody = gson.toJson(notif).toRequestBody(JSON_MEDIA_TYPE)
            val httpReqBuilder = Request.Builder().url(targetUrl).post(requestBody)
            headers.forEach { (k, v) -> httpReqBuilder.header(k, v) }
            val response = httpClient.newCall(httpReqBuilder.build()).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "[$serverName] Failed to send notification '$method': HTTP ${response.code}")
            }
        }
    }

    override fun close() {
        if (!isClosing.compareAndSet(false, true)) return
        _state.value = TransportState.CLOSED
        Log.i(TAG, "[$serverName] Closing SSE transport...")

        eventSource?.cancel()
        eventSource = null

        val closedException = McpTransportClosedException("Transport closed")
        pendingRequests.values.forEach { it.completeExceptionally(closedException) }
        pendingRequests.clear()

        coroutineScope.cancel()
    }
}
```

---

## 5. Verification Method

### Independent Verification Steps for Implementation & Testing:
1. **Compilation Check**:
   ```bash
   ./gradlew assembleDebug
   ```
   Ensures that imports for `okhttp3.sse.EventSource`, `com.topjohnwu.superuser.Shell`, `com.google.gson.Gson`, and coroutines compile cleanly with 0 errors.

2. **Unit Test Suite (`app/src/test/java/dev/borich/agydroid/mcp/McpTransportTest.kt`)**:
   - Create mock standard input/output streams using `PipedInputStream`/`PipedOutputStream` or loopback process to verify `StdioRootMcpTransport`:
     - Test request-response correlation (`id = 1` matches response `id = 1`).
     - Test timeout handling when no response line is written.
     - Test graceful shutdown on `close()`.
   - Create mock web server (`okhttp3.mockwebserver.MockWebServer`) with SSE headers:
     - Verify endpoint event `/messages?sessionId=test` triggers discovery.
     - Verify subsequent request POSTs to the discovered endpoint.
     - Verify response arriving over SSE stream triggers `deferred.complete()`.

3. **Invalidation Conditions**:
   - If `okhttp3.sse` is missing from the classpath, `SseMcpTransport` will fail to compile.
   - If `libsu` Shell fails to initialize, `StdioRootMcpTransport` must fall back cleanly to standard non-root `ProcessBuilder` without crashing.
   - If `PYTHONUNBUFFERED=1` is omitted, Python-based CLI servers will hang during unit or integration testing.
