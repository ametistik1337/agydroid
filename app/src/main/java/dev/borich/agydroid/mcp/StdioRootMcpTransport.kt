package dev.borich.agydroid.mcp

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

/**
 * MCP Stdio Transport executing local CLI servers (Node.js, Python, binaries)
 * via stdin/stdout with root privileges (libsu / su) and fallback to standard ProcessBuilder.
 */
class StdioRootMcpTransport(
    val serverName: String = "stdio",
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

    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<JsonRpcResponse>>()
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
                val idElem = obj.get("id")
                val idStr = if (idElem.isJsonPrimitive) idElem.asString else idElem.toString()
                val response = gson.fromJson(obj, JsonRpcResponse::class.java)
                val deferred = pendingRequests.remove(idStr)
                deferred?.complete(response)
            } else if (obj.has("method")) {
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

        val id = nextRequestId.getAndIncrement().toString()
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

        try {
            stdinWriter?.flush()
            stdinWriter?.close()
        } catch (_: Exception) {}
        stdinWriter = null

        val closedException = McpTransportClosedException("Transport closed")
        pendingRequests.values.forEach { it.completeExceptionally(closedException) }
        pendingRequests.clear()

        val proc = process
        val pid = activePid
        val isRoot = isRootActive

        if (proc != null) {
            CoroutineScope(Dispatchers.IO).launch {
                withContext(NonCancellable) {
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

                    if (isRoot && pid != null) {
                        try {
                            Shell.cmd("kill -9 $pid 2>/dev/null").exec()
                        } catch (_: Exception) {}
                    }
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
        return if (arg.contains(" ") || arg.contains("\"") || arg.contains("'") || arg.contains("$") || arg.contains("`") || arg.contains("\\")) {
            "\"" + arg.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\$", "\\\$")
                .replace("`", "\\`") + "\""
        } else {
            arg
        }
    }
}
