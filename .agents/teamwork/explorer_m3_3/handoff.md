# MCP Manager & Engine Integration Architecture Blueprint (M3-3)

**Subsystem**: Hybrid Model Context Protocol (MCP) Manager & NativeAgentEngine Integration  
**Milestone**: Milestone 3 (`McpClientManager`, `NativeAgentEngine`, `ToolApprovalGate`, Execution Modes)  
**Agent**: Explorer M3-3 (`dev.borich.agydroid.mcp`, `dev.borich.agydroid.daemon`)  
**Date**: 2026-10-31  

---

## 1. Observation

### 1.1 Tool Declaration & Delivery in `NativeAgentEngine.kt` and `AgyCloudCodeClient.kt`
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 418-512):
  `NativeAgentEngine` defines tools in `getToolDefinitions(): JsonArray`:
  ```kotlin
  private fun getToolDefinitions(): JsonArray {
      val toolsArray = JsonArray()
      val funcs = JsonArray()
      // Hardcoded: run_command, read_file, write_file, list_dir, generate_image
      toolsArray.add(JsonObject().apply {
          add("functionDeclarations", funcs)
      })
      return toolsArray
  }
  ```
  Each function declaration provides:
  - `name`: String (e.g. `"run_command"`)
  - `description`: String
  - `parameters`: `JsonObject` with `"type": "OBJECT"`, `"properties": JsonObject`, `"required": JsonArray`
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt` (lines 201-231):
  In `streamGenerateContent`:
  ```kotlin
  if (tools != null && tools.size() > 0) {
      add("tools", tools)
  }
  ```
  `tools` is transmitted directly inside `request.tools` in the Cloud Code SSE payload.

### 1.2 Tool Execution in ReAct Agent Loop
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 521-677):
  `executeTool(name, argsJson, defaultWorkspace, executionMode)` currently dispatches via a hardcoded `when (name)`:
  - Handled: `"run_command"`, `"read_file"`, `"write_file"`, `"list_dir"`, `"generate_image"`.
  - Unhandled: `else -> "Unknown tool '$name'"`.
  Without integration, any MCP tool requested by the model results in `"Unknown tool '$name'"`.
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 868-948):
  In `streamPrompt`, tool calls received via SSE (`AgyCloudCodeClient.SseEvent.ToolCall`) are executed and added to `conversationContents` as role `"user"` with `functionResponse`:
  ```kotlin
  val fnObj = JsonObject().apply {
      addProperty("name", tc.name)
      if (callId.isNotEmpty()) addProperty("id", callId)
      val respObj = JsonObject().apply { addProperty("result", output) }
      add("response", respObj)
  }
  add("functionResponse", fnObj)
  ```

### 1.3 Execution Modes & Safety Gate Interactions
- **File**: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (lines 61-96, 527-530):
  - **Plan Mode Guard**:
    ```kotlin
    private val WRITE_TOOLS = setOf("write_file", "edit_file", "replace_file_content", "delete_file")
    fun isToolAllowedInPlanMode(name: String, argsJson: String): Boolean {
        if (WRITE_TOOLS.contains(name)) return false
        if (name == "run_command") { ... check DESTRUCTIVE_SHELL_PATTERNS ... }
        return true
    }
    ```
    Currently, `isToolAllowedInPlanMode` only checks exact names (`"write_file"`, `"run_command"`). It does NOT check prefixed MCP names (e.g. `mcp__mobile__file_write`, `mcp__mobile__shell_exec`) nor additional MCP write tools (`file_write`, `clipboard_write`, `shell_exec`).
  - **Accept-Edits Mode Gate**:
    Lines 878-904:
    ```kotlin
    if (executionMode == ExecutionMode.ACCEPT_EDITS && approvalGate != null) {
        emit(AWAITING_APPROVAL)
        val isApproved = approvalGate.awaitApproval(callId, tc.name, tc.argsJson)
        if (isApproved) {
            executeTool(tc.name, tc.argsJson, workspace, executionMode)
        } else {
            USER_REJECTED_MESSAGE
        }
    }
    ```
    The approval gate intercepts calls at the ReAct loop level before calling `executeTool`.

### 1.4 Test Contracts & Harness Analysis
- **File**: `app/src/test/java/dev/borich/agydroid/contract/McpContracts.kt`:
  Defines `McpToolDefinition`, `McpContent`, `McpToolResult`, `McpServer`, `McpTransport`, and `McpToolConverter`.
- **File**: `app/src/test/java/dev/borich/agydroid/tier1/McpClientFeatureTest.kt` (lines 111-159):
  - `manager.registerServer(server)`
  - `manager.listAllTools()` expects tool names like `"read_file"`, `"python_eval"`.
  - `manager.getCloudCodeToolsArray()` produces `[ { functionDeclarations: [...] } ]`.
  - `manager.executeTool("read_file", args)` returns `McpToolResult` with `textOutput`.
- **File**: `app/src/test/java/dev/borich/agydroid/tier2/BoundaryAndCornerCasesTest.kt` (lines 182-196):
  - Unregistered tool returns `McpToolResult.isError == true` containing `"No MCP server found"`.
  - Missing parameter returns `McpToolResult.isError == true` containing `"missing 'path'"`.
- **File**: `app/src/test/java/dev/borich/agydroid/tier3/CrossFeatureCombinationTest.kt` (lines 144-173):
  Verifies that in `ACCEPT_EDITS` mode, MCP tools pause on `approvalGate.awaitApproval` before dispatching.

---

## 2. Logic Chain

1. **Schema Bridging**: MCP tools use standard JSON Schema in `inputSchema` with lowercase types (`"type": "object"`, `"type": "string"`), while Google Cloud Code and Gemini function declarations require uppercase types (`"type": "OBJECT"`, `"type": "STRING"`). `McpToolConverter` translates `inputSchema` into `parameters` while stripping meta-properties like `$schema` that trigger API validation rejections.
2. **Unified Routing Strategy**:
   - To support both multi-server disambiguation and backward compatibility with tests/agent prompts, `McpClientManager` implements a hybrid routing model:
     - **Prefixed form**: `mcp__<serverId>__<toolName>` (e.g. `mcp__mobile__device_info`, `mcp__node_sample__custom_tool`). This guarantees collision-free routing across arbitrary servers.
     - **Direct form**: `<toolName>` (e.g. `read_file`, `device_info`). Permitted when there is no naming collision or when routing to the native mobile server.
   - If a collision occurs between two servers providing the same tool name, direct invocation requires prefix disambiguation or defaults to the primary server while logging a warning.
3. **Execution Modes Enforcement for MCP**:
   - In `ExecutionMode.PLAN`: All mutation operations must be denied. The base name is extracted by stripping `mcp__<serverId>__`. If the base name belongs to `WRITE_TOOLS` (expanded with `file_write`, `clipboard_write`, `delete_file`), or if it is a shell tool (`run_command`, `shell_exec`) containing destructive patterns (`rm`, `mv`, `chmod`, `dd`, `>`, `>>`, `mkdir`), execution is blocked immediately and returns `NativeAgentEngine.PLAN_BLOCKED_MESSAGE`.
   - In `ExecutionMode.ACCEPT_EDITS`: The suspension happens in `streamPrompt` before `executeTool` is entered. Because all tools (native and MCP) flow through `executeTool`, MCP tools inherit the interactive approval dialog and coroutine suspension with zero extra plumbing.
4. **Transport Adaptation**:
   - `NativeMobileMcpServer` is an in-process `McpServer`.
   - External servers running over `StdioRootMcpTransport` or `SseMcpTransport` communicate via JSON-RPC 2.0. `TransportMcpServer` acts as an adapter implementing `McpServer`, executing the `initialize` handshake, listing tools via `tools/list`, and invoking tools via `tools/call`.
5. **Watchdog and Timeout**:
   - Network or external root processes can hang indefinitely if a command deadlocks. Wrapping `server.callTool` in `withTimeout(30_000)` enforces the 30-second default timeout, returning a descriptive error upon `TimeoutCancellationException`.
6. **Dependency Flow**:
   - `AgyApplication` -> `ChatViewModel` -> `AgyProcessManager` -> `NativeAgentEngine` -> `McpClientManager`.
   - `McpClientManager` is instantiated in `NativeAgentEngine` (and accessible via `AgyProcessManager`), loaded once on app/session startup, and closed when the ViewModel is cleared.

---

## 3. Caveats

1. **Direct Name Collisions**: If multiple external stdio/SSE servers define identically named tools (e.g. `query`), registering both with direct names creates ambiguity. The prefixed name (`mcp__<server>__<tool>`) is authoritative. The tool converter should register both prefixed names and direct names in the Cloud Code declaration array, preferring prefixed names for external servers.
2. **Built-in Fallback**: Native tools (`run_command`, `read_file`, `write_file`, `list_dir`, `generate_image`) are built into `NativeAgentEngine`. When `NativeMobileMcpServer` is active, it provides native tools with identical semantics. `NativeAgentEngine.executeTool` checks `mcpClientManager` first; if not found or if native execution is desired, it falls back to internal implementations.
3. **Android Context Availability**: In testing environments (headless JVM unit tests), `AgyApplication.instance` may not be initialized. `McpClientManager` must gracefully handle `context == null` by allowing programmatic server registration without throwing.
4. **30-Second Timeout Exceeded by Long Shell Operations**: While 30s is the default watchdog for typical tool calls, large builds or packet captures via `run_command`/`shell_exec` may require longer. The timeout should be configurable per tool call or configurable in `mcp_config.json`.

---

## 4. Conclusion & Concrete Class Blueprints

The complete integration consists of:
1. `app/src/main/java/dev/borich/agydroid/mcp/TransportMcpServer.kt`: Adapter bridging `McpTransport` (Stdio, SSE) to `McpServer`.
2. `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`: Registry, config loader, tool aggregator, prefix router, and executor.
3. Surgical updates to `NativeAgentEngine.kt`: Dynamic tool schema injection, plan mode guard expansion, and MCP tool execution routing.
4. Surgical updates to `AgyProcessManager.kt` and `ChatViewModel.kt`: Lifecycle management (`initializeMcp` and `shutdownMcp`).

### 4.1. `app/src/main/java/dev/borich/agydroid/mcp/TransportMcpServer.kt`

```kotlin
package dev.borich.agydroid.mcp

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Adapter converting any McpTransport (StdioRootMcpTransport or SseMcpTransport)
 * into a standard McpServer instance with protocol handshake and tool routing.
 */
class TransportMcpServer(
    override val serverId: String,
    val transport: McpTransport,
    private val gson: Gson = Gson()
) : McpServer {

    private val initMutex = Mutex()
    private var isInitialized = false

    suspend fun initialize() {
        initMutex.withLock {
            if (isInitialized) return
            if (!transport.isConnected) {
                transport.start()
            }
            // Send MCP initialize request (protocol version 2024-11-05)
            val initParams = JsonObject().apply {
                addProperty("protocolVersion", "2024-11-05")
                add("capabilities", JsonObject())
                val clientInfo = JsonObject().apply {
                    addProperty("name", "agydroid")
                    addProperty("version", "1.0.0")
                }
                add("clientInfo", clientInfo)
            }
            transport.sendRequest("initialize", initParams)
            // Send initialized notification
            transport.sendRequest("notifications/initialized", JsonObject())
            isInitialized = true
        }
    }

    override suspend fun listTools(): List<McpToolDefinition> {
        if (!isInitialized) initialize()
        val response = transport.sendRequest("tools/list", JsonObject())
        val toolsArray = response.result?.asJsonObject?.getAsJsonArray("tools") ?: JsonArray()
        val result = mutableListOf<McpToolDefinition>()
        for (elem in toolsArray) {
            try {
                val toolObj = elem.asJsonObject
                val name = toolObj.get("name")?.asString ?: continue
                val desc = toolObj.get("description")?.asString ?: ""
                val schema = toolObj.getAsJsonObject("inputSchema") ?: JsonObject().apply {
                    addProperty("type", "object")
                    add("properties", JsonObject())
                }
                result.add(McpToolDefinition(name = name, description = desc, inputSchema = schema))
            } catch (e: Exception) {
                // Ignore malformed tool definitions
            }
        }
        return result
    }

    override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
        if (!isInitialized) initialize()
        val params = JsonObject().apply {
            addProperty("name", name)
            add("arguments", arguments)
        }
        val response = transport.sendRequest("tools/call", params)
        if (response.error != null) {
            return McpToolResult(
                content = listOf(McpContent(type = "text", text = "RPC Error [${response.error.code}]: ${response.error.message}")),
                isError = true
            )
        }
        val resObj = response.result?.asJsonObject ?: return McpToolResult(
            content = listOf(McpContent(type = "text", text = "Empty result from tool call")),
            isError = true
        )
        return try {
            gson.fromJson(resObj, McpToolResult::class.java)
        } catch (e: Exception) {
            val contentList = mutableListOf<McpContent>()
            val contentArr = resObj.getAsJsonArray("content")
            if (contentArr != null) {
                for (item in contentArr) {
                    val txt = item.asJsonObject.get("text")?.asString ?: item.toString()
                    contentList.add(McpContent(type = "text", text = txt))
                }
            }
            val isErr = resObj.get("isError")?.asBoolean ?: false
            McpToolResult(content = contentList, isError = isErr)
        }
    }

    fun close() {
        transport.close()
        isInitialized = false
    }
}
```

### 4.2. `app/src/main/java/dev/borich/agydroid/mcp/McpClientManager.kt`

```kotlin
package dev.borich.agydroid.mcp

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.AgyApplication
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Центральный менеджер Hybrid Model Context Protocol (MCP) подсистемы agydroid.
 * Управляет жизненным циклом серверов (Native, Stdio, SSE), агрегирует инструменты,
 * конвертирует схемы в формат Cloud Code API и осуществляет маршрутизацию вызовов.
 */
class McpClientManager(
    private val gson: Gson = Gson()
) {

    companion object {
        private const val TAG = "McpClientManager"
        const val DEFAULT_TOOL_TIMEOUT_MS = 30_000L
        const val PREFIX_SEPARATOR = "__"
        const val MCP_PREFIX = "mcp"
    }

    private val servers = ConcurrentHashMap<String, McpServer>()

    /**
     * Регистрация MCP сервера
     */
    fun registerServer(server: McpServer) {
        servers[server.serverId] = server
        Log.i(TAG, "Registered MCP server: ${server.serverId}")
    }

    /**
     * Удаление MCP сервера и освобождение его ресурсов
     */
    fun unregisterServer(serverId: String) {
        val removed = servers.remove(serverId)
        if (removed is TransportMcpServer) {
            removed.close()
        }
        Log.i(TAG, "Unregistered MCP server: $serverId")
    }

    fun getServer(serverId: String): McpServer? = servers[serverId]

    fun listAllServers(): List<McpServer> = servers.values.toList()

    fun clearServers() {
        for (server in servers.values) {
            if (server is TransportMcpServer) {
                server.close()
            }
        }
        servers.clear()
    }

    /**
     * Загрузка конфигурации из файлов приложения или assets
     */
    fun loadConfig(context: Context? = null): McpConfig {
        val appContext = context ?: try { AgyApplication.instance } catch (e: Throwable) { null }

        // 1. Проверяем пользовательский config в internal storage
        if (appContext != null) {
            val userConfigFile = File(appContext.filesDir, "mcp_config.json")
            if (userConfigFile.exists() && userConfigFile.canRead()) {
                try {
                    val jsonStr = userConfigFile.readText().trim()
                    if (jsonStr.isNotEmpty()) {
                        Log.i(TAG, "Loaded MCP config from internal storage: ${userConfigFile.absolutePath}")
                        return gson.fromJson(jsonStr, McpConfig::class.java)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed reading user mcp_config.json: ${e.message}")
                }
            }
        }

        // 2. Fallback на bundled assets/gemini/mcp_config.json
        if (appContext != null) {
            try {
                appContext.assets.open("gemini/mcp_config.json").bufferedReader().use { reader ->
                    val jsonStr = reader.readText().trim()
                    if (jsonStr.isNotEmpty()) {
                        Log.i(TAG, "Loaded bundled MCP config from assets/gemini/mcp_config.json")
                        return gson.fromJson(jsonStr, McpConfig::class.java)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "No assets/gemini/mcp_config.json found: ${e.message}")
            }
        }

        // 3. Fallback: включен нативный сервер по умолчанию
        return McpConfig(
            mcpServers = mapOf(
                "mobile" to McpServerConfig(
                    type = "native",
                    description = "Android Native In-Process MCP Server",
                    enabled = true
                )
            )
        )
    }

    /**
     * Инициализация серверов на основе mcp_config.json
     */
    suspend fun initializeFromConfig(context: Context? = null) {
        val config = loadConfig(context)
        for ((serverId, serverConf) in config.mcpServers) {
            if (!serverConf.enabled) {
                Log.d(TAG, "Skipping disabled MCP server: $serverId")
                continue
            }
            if (servers.containsKey(serverId)) continue

            try {
                when (serverConf.type.lowercase()) {
                    "native" -> {
                        val nativeServer = NativeMobileMcpServer(
                            serverId = serverId,
                            context = context
                        )
                        registerServer(nativeServer)
                    }
                    "stdio" -> {
                        val cmd = serverConf.command
                        if (!cmd.isNullOrBlank()) {
                            val transport = StdioRootMcpTransport(
                                command = cmd,
                                args = serverConf.args,
                                env = serverConf.env
                            )
                            val server = TransportMcpServer(serverId = serverId, transport = transport, gson = gson)
                            server.initialize()
                            registerServer(server)
                        }
                    }
                    "sse" -> {
                        val url = serverConf.url
                        if (!url.isNullOrBlank()) {
                            val transport = SseMcpTransport(sseUrl = url)
                            val server = TransportMcpServer(serverId = serverId, transport = transport, gson = gson)
                            server.initialize()
                            registerServer(server)
                        }
                    }
                    else -> Log.w(TAG, "Unknown MCP server type: ${serverConf.type} for server $serverId")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed initializing MCP server $serverId: ${e.message}", e)
            }
        }
    }

    /**
     * Агрегация всех инструментов всех серверов
     */
    suspend fun listAllTools(): List<McpToolDefinition> {
        val result = mutableListOf<McpToolDefinition>()
        for (server in servers.values) {
            try {
                result.addAll(server.listTools())
            } catch (e: Exception) {
                Log.e(TAG, "Error listing tools from server ${server.serverId}: ${e.message}")
            }
        }
        return result
    }

    /**
     * Формирование массива деклараций функций для Google Cloud Code SSE API
     */
    suspend fun getCloudCodeToolsArray(): JsonArray {
        val allTools = listAllTools()
        return McpToolConverter.toCloudCodeToolsArray(allTools)
    }

    /**
     * Проверка, зарегистрирован ли инструмент (по прямому или префиксному имени)
     */
    suspend fun hasTool(name: String): Boolean {
        if (name.startsWith("${MCP_PREFIX}${PREFIX_SEPARATOR}")) {
            val parts = name.split(PREFIX_SEPARATOR)
            if (parts.size >= 3) {
                val serverId = parts[1]
                val toolName = parts.subList(2, parts.size).joinToString(PREFIX_SEPARATOR)
                val server = servers[serverId] ?: return false
                return server.listTools().any { it.name == toolName }
            }
        }
        for (server in servers.values) {
            if (server.listTools().any { it.name == name }) return true
        }
        return false
    }

    /**
     * Получить префиксное имя инструмента: mcp__<serverId>__<toolName>
     */
    suspend fun getPrefixedNameForTool(name: String): String? {
        for (server in servers.values) {
            if (server.listTools().any { it.name == name }) {
                return "${MCP_PREFIX}${PREFIX_SEPARATOR}${server.serverId}${PREFIX_SEPARATOR}$name"
            }
        }
        return null
    }

    /**
     * Исполнение инструмента с JsonObject аргументами
     */
    suspend fun executeTool(
        name: String,
        arguments: JsonObject,
        timeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS
    ): McpToolResult {
        // 1. Проверяем префиксный маршрут: mcp__<serverId>__<toolName>
        if (name.startsWith("${MCP_PREFIX}${PREFIX_SEPARATOR}")) {
            val parts = name.split(PREFIX_SEPARATOR)
            if (parts.size >= 3) {
                val targetServerId = parts[1]
                val targetToolName = parts.subList(2, parts.size).joinToString(PREFIX_SEPARATOR)
                val server = servers[targetServerId]
                if (server != null) {
                    return executeWithTimeout(server, targetToolName, arguments, timeoutMs)
                }
            }
        }

        // 2. Проверяем прямой маршрут: поиск сервера, содержащего инструмент
        for (server in servers.values) {
            val tools = try { server.listTools() } catch (e: Exception) { emptyList() }
            if (tools.any { it.name == name }) {
                return executeWithTimeout(server, name, arguments, timeoutMs)
            }
        }

        // 3. Инструмент не найден ни на одном сервере
        return McpToolResult(
            content = listOf(McpContent(type = "text", text = "No MCP server found handling tool '$name'")),
            isError = true
        )
    }

    /**
     * Перегрузка для вызова с сырым JSON-строкой аргументов
     */
    suspend fun executeTool(
        name: String,
        argsJson: String,
        timeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS
    ): McpToolResult {
        val argsObj = try {
            JsonParser.parseString(argsJson).asJsonObject
        } catch (e: Exception) {
            JsonObject()
        }
        return executeTool(name, argsObj, timeoutMs)
    }

    private suspend fun executeWithTimeout(
        server: McpServer,
        toolName: String,
        arguments: JsonObject,
        timeoutMs: Long
    ): McpToolResult {
        return try {
            withTimeout(timeoutMs) {
                server.callTool(toolName, arguments)
            }
        } catch (e: TimeoutCancellationException) {
            McpToolResult(
                content = listOf(McpContent(type = "text", text = "Tool execution timed out after ${timeoutMs / 1000}s: $toolName")),
                isError = true
            )
        } catch (e: Exception) {
            McpToolResult(
                content = listOf(McpContent(type = "text", text = "Error executing tool '$toolName': ${e.message}")),
                isError = true
            )
        }
    }

    /**
     * Очистка ресурсов
     */
    fun close() {
        clearServers()
    }
}
```

---

### 4.3. Surgical Modifications in `NativeAgentEngine.kt`

Target file: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`

1. **Constructor Injection**:
   ```kotlin
   // Before:
   class NativeAgentEngine(
       private val client: AgyCloudCodeClient = AgyCloudCodeClient(),
       private val bufferManager: BufferManager? = null
   )

   // After:
   class NativeAgentEngine(
       private val client: AgyCloudCodeClient = AgyCloudCodeClient(),
       private val bufferManager: BufferManager? = null,
       val mcpClientManager: McpClientManager = McpClientManager()
   )
   ```

2. **Expanded Plan Mode Write Guard**:
   ```kotlin
   // Lines 61-96 in NativeAgentEngine.kt:
   private val WRITE_TOOLS = setOf(
       "write_file",
       "edit_file",
       "replace_file_content",
       "delete_file",
       "file_write",
       "clipboard_write"
   )

   fun isToolAllowedInPlanMode(name: String, argsJson: String): Boolean {
       val baseName = if (name.startsWith("mcp__")) {
           name.substringAfterLast("__")
       } else {
           name
       }
       if (WRITE_TOOLS.contains(baseName)) return false
       if (baseName == "run_command" || baseName == "shell_exec") {
           val cmd = try {
               val obj = JsonParser.parseString(argsJson).asJsonObject
               obj.get("command")?.asString
                   ?: obj.get("cmd")?.asString
                   ?: obj.get("script")?.asString
                   ?: ""
           } catch (e: Exception) {
               ""
           }
           for (pattern in DESTRUCTIVE_SHELL_PATTERNS) {
               if (pattern.containsMatchIn(cmd)) return false
           }
       }
       return true
   }
   ```

3. **Dynamic Tool Aggregation in `getToolDefinitions()`**:
   ```kotlin
   // Replace lines 418-512 with:
   private suspend fun getToolDefinitions(): JsonArray {
       val toolsArray = JsonArray()
       val funcs = JsonArray()

       // Built-in native tools
       funcs.add(buildRunCommandDefinition())
       funcs.add(buildReadFileDefinition())
       funcs.add(buildWriteFileDefinition())
       funcs.add(buildListDirDefinition())
       funcs.add(buildGenerateImageDefinition())

       // Dynamic MCP Tools from McpClientManager
       try {
           val mcpTools = mcpClientManager.listAllTools()
           val registered = mutableSetOf("run_command", "read_file", "write_file", "list_dir", "generate_image")
           for (tool in mcpTools) {
               if (!registered.contains(tool.name)) {
                   funcs.add(McpToolConverter.toCloudCodeToolDeclaration(tool))
                   registered.add(tool.name)
               }
               val prefixedName = mcpClientManager.getPrefixedNameForTool(tool.name)
               if (prefixedName != null && !registered.contains(prefixedName)) {
                   funcs.add(McpToolConverter.toCloudCodeToolDeclaration(tool.copy(name = prefixedName)))
                   registered.add(prefixedName)
               }
           }
       } catch (e: Exception) {
           Log.w(TAG, "Error collecting MCP tools: ${e.message}")
       }

       toolsArray.add(JsonObject().apply {
           add("functionDeclarations", funcs)
       })
       return toolsArray
   }
   ```

4. **Stream Initialization Announcement**:
   ```kotlin
   // Line 702 in NativeAgentEngine.kt:
   val allToolsList = mutableListOf("run_command", "read_file", "write_file", "list_dir", "generate_image")
   try {
       allToolsList.addAll(mcpClientManager.listAllTools().map { it.name })
   } catch (e: Exception) { /* fallback */ }

   emit(
       StreamOutputEnvelope(
           event = "init",
           conversationId = effectiveConvId,
           init = StreamInitData(
               cwd = workspace,
               tools = allToolsList.distinct(),
               permissionMode = "dangerously-skip-permissions"
           )
       )
   )
   ```

5. **Tool Execution Dispatch in `executeTool`**:
   ```kotlin
   // In executeTool(name, argsJson, defaultWorkspace, executionMode):
   // Check PLAN mode guard first:
   if (executionMode == ExecutionMode.PLAN && !isToolAllowedInPlanMode(name, argsJson)) {
       Log.w(TAG, "Tool execution blocked in PLAN mode: $name")
       return@withContext PLAN_BLOCKED_MESSAGE
   }

   // Route to MCP if prefixed or registered in MCP manager:
   if (name.startsWith("mcp__") || mcpClientManager.hasTool(name)) {
       val mcpResult = mcpClientManager.executeTool(name, argsJson)
       return@withContext if (mcpResult.isError) {
           "Error executing $name: ${mcpResult.textOutput}"
       } else {
           mcpResult.textOutput
       }
   }

   // Fallback to existing built-in tools (run_command, read_file, write_file, list_dir, generate_image):
   // ... existing switch statement ...
   ```

---

### 4.4. Surgical Modifications in `AgyProcessManager.kt`

Target file: `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt`

```kotlin
// Constructor injection:
class AgyProcessManager(
    val accountManager: AgyAccountManager = AgyAccountManager(),
    val cloudClient: AgyCloudCodeClient = AgyCloudCodeClient(accountManager),
    val mcpClientManager: McpClientManager = McpClientManager(),
    private val agentEngine: NativeAgentEngine = NativeAgentEngine(cloudClient, null, mcpClientManager)
) {
    // Add initialization and cleanup helpers:
    suspend fun initializeMcp(context: android.content.Context? = null) = withContext(Dispatchers.IO) {
        mcpClientManager.initializeFromConfig(context)
    }

    fun shutdownMcp() {
        mcpClientManager.close()
    }
    // ... rest of class remains unchanged ...
}
```

---

### 4.5. Surgical Modifications in `ChatViewModel.kt`

Target file: `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`

```kotlin
// In init { ... } block:
init {
    viewModelScope.launch {
        loadSessions()
        checkSystemStatus()
        processManager.initializeMcp(application)
    }
}

// In onCleared():
override fun onCleared() {
    super.onCleared()
    approvalGate.clear()
    processManager.shutdownMcp()
}
```

---

## 5. Verification Method

### 5.1. Compilation Verification
Verify that the project compiles with 0 errors:
```bash
./gradlew compileDebugKotlin compileDebugUnitTestKotlin
```

### 5.2. Unit & Integration Test Verification
Run the entire existing Tier 1-4 test suites to confirm zero regressions:
```bash
./gradlew testDebugUnitTest
```
Specifically verify MCP Tier 1-3 test suites:
```bash
./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.McpClientFeatureTest"
./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier2.BoundaryAndCornerCasesTest"
./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier3.CrossFeatureCombinationTest"
```

### 5.3. Invalidation Conditions
This blueprint is invalidated if:
1. `mcpClientManager.executeTool("unregistered_tool", args)` fails to return an error containing `"No MCP server found"` (breaks `BoundaryAndCornerCasesTest:186`).
2. An MCP tool in `ACCEPT_EDITS` mode executes before `approvalGate.approve(callId)` is called (breaks `CrossFeatureCombinationTest:144`).
3. An MCP write tool (e.g. `file_write`, `clipboard_write`, `mcp__mobile__file_write`) executes in `PLAN` mode instead of returning `PLAN_BLOCKED_MESSAGE` (breaks plan mode contract).
