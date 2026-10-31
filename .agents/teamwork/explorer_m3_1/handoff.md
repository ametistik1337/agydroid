# Handoff Report: Native Mobile MCP Server & Config Architecture Blueprint

**Milestone**: Milestone 3 (Hybrid MCP Client: Native Mobile Server & Config)  
**Agent**: Explorer M3-1 (`dev.borich.agydroid.mcp`)  
**Date**: 2026-10-31  

---

## 1. Observation

### 1.1 Dependency & Serialization Analysis
- **File**: `app/build.gradle.kts` (lines 83-85):
  ```kotlin
  // Coroutines & Serialization
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
  implementation("com.google.code.gson:gson:2.10.1")
  ```
  `app/build.gradle.kts` does **NOT** apply `kotlinx.serialization` (no gradle plugin applied, no json dependency). The codebase consistently uses Google **Gson 2.10.1** (`com.google.code.gson:gson`) with `@SerializedName` annotations, `JsonObject`, `JsonArray`, and `JsonElement`.
- **File**: `app/src/main/java/dev/borich/agydroid/model/Models.kt` (lines 188-248):
  All streaming, API models, and tool structures are annotated with `@SerializedName` and parsed using `com.google.gson.JsonParser`.

### 1.2 Existing Assets & Config Layout
- **File**: `app/src/main/assets/gemini/` currently contains:
  - `gemini/GEMINI.md`
  - `gemini/MEMORY.md`
  - `gemini/rules/` (`adhd-rules.md`, `communication.md`, `karpathy.md`, `project-memory.md`)
  - `gemini/skills/` (11 domain skill definitions)
  - `mcp_config.json` does **not** exist yet and must be created at `app/src/main/assets/gemini/mcp_config.json`.

### 1.3 Existing Contracts in Test Harness
- **File**: `app/src/test/java/dev/borich/agydroid/contract/McpContracts.kt` (lines 13-103):
  The E2E test harness already defined contracts for:
  - `JsonRpcRequest`, `JsonRpcResponse`, `JsonRpcError`
  - `McpToolDefinition`, `McpContent`, `McpToolResult`
  - `McpTransport`, `McpServer`, `McpToolConverter`
- **File**: `app/src/test/java/dev/borich/agydroid/tier1/McpClientFeatureTest.kt` (lines 75-160):
  The existing test suite tests:
  - JSON-RPC 2.0 serialization/deserialization.
  - NativeMobileMcpServer tool listing (`read_file`, `write_file`, `list_dir`, `run_command`).
  - Schema translation via `McpToolConverter.toCloudCodeToolDeclaration()`.
  - Tool execution via `manager.executeTool(name, args)` expecting exact output strings like `"Successfully written ${content.length} characters to $path"`.
- **File**: `app/src/test/java/dev/borich/agydroid/tier2/BoundaryAndCornerCasesTest.kt` (lines 182-196):
  - Missing parameter check expects substring `"missing 'path'"`.
  - Unregistered tool check expects substring `"No MCP server found"`.

---

## 2. Logic Chain

1. **Serialization Choice**: Because `build.gradle.kts` uses `com.google.code.gson:gson:2.10.1` and `kotlinx.serialization` is absent, all MCP models must use `Gson` annotations (`@SerializedName`) and Gson data structures (`JsonObject`, `JsonArray`, `JsonElement`).
2. **Package Separation**: Production MCP code belongs in `app/src/main/java/dev/borich/agydroid/mcp/`:
   - `McpModels.kt`: Data contracts, JSON-RPC 2.0 envelopes, MCP tool schemas, configuration models, and `McpToolConverter`.
   - `NativeMobileMcpServer.kt`: In-process Kotlin MCP server providing native mobile tools.
3. **Tool Name Aliasing for Backward & Specification Compatibility**:
   - Dispatch specification requires tools: `device_info`, `clipboard_read`, `clipboard_write`, `file_read`, `file_write`, `file_list`, `shell_exec`.
   - Existing Tier 1-4 tests and current `NativeAgentEngine.kt` expect: `read_file`, `write_file`, `list_dir`, `run_command`.
   - Therefore, `NativeMobileMcpServer` must expose **both** standard MCP names (`file_read`, `file_write`, `file_list`, `shell_exec`) and their backward-compatible aliases (`read_file`, `write_file`, `list_dir`, `run_command`), plus new mobile tools (`device_info`, `clipboard_read`, `clipboard_write`).
4. **Android Context & Threading Rules**:
   - `ClipboardManager` operations MUST run on the Android Main thread (`withContext(Dispatchers.Main)`), otherwise Android throws thread-safety exceptions.
   - `device_info` battery metrics require `BroadcastReceiver` registration (`Intent.ACTION_BATTERY_CHANGED`), and memory metrics require `ActivityManager.MemoryInfo`.
   - In unit testing environments (Robolectric / JUnit), `AgyApplication.instance` might not be initialized. Thus, `NativeMobileMcpServer` must accept an optional `Context? = null` and optional `mockFilesystem: MutableMap<String, String>? = null` so that tests can run entirely in-memory without crashing with `UninitializedPropertyAccessException`.

---

## 3. Caveats

1. **Android Clipboard Privacy Restrictions (Android 10+)**: Starting with Android 10 (API 29), reading the clipboard is restricted if the application does not have foreground focus or is not the default input method. When agydroid is running in the background or during automated tests without focus, `ClipboardManager.primaryClip` might return null. In `NativeMobileMcpServer`, we provide a root fallback (`cmd clipboard get` or `dumpsys clipboard`) when root is available.
2. **Plan Mode Enforcement**: When `ExecutionMode.PLAN` is active, write tools (`file_write`, `write_file`) and destructive shell commands must be intercepted and rejected before execution. `NativeMobileMcpServer` provides a helper `isWriteTool(name: String): Boolean` so that `NativeAgentEngine` and `McpClientManager` can easily block write actions.
3. **No Direct Production Code Modification**: Per instructions, Explorer M3-1 performs analysis and designs the blueprint without directly writing to `app/src/main/` production code.

---

## 4. Conclusion & Complete Implementation Blueprint

### 4.1 Asset Configuration: `app/src/main/assets/gemini/mcp_config.json`

Create file at `app/src/main/assets/gemini/mcp_config.json`:

```json
{
  "mcpServers": {
    "mobile": {
      "type": "native",
      "description": "Android Native In-Process MCP Server (device_info, clipboard, files, shell)",
      "enabled": true
    },
    "node_sample": {
      "type": "stdio",
      "description": "External Node.js MCP server running via Termux/libsu root shell",
      "command": "node",
      "args": ["/data/local/tmp/mcp-server.js"],
      "env": {
        "PATH": "/data/data/com.termux/files/usr/bin:/system/bin:/system/xbin:/data/local/tmp",
        "NODE_PATH": "/data/data/com.termux/files/usr/lib/node_modules"
      },
      "enabled": false
    },
    "sse_sample": {
      "type": "sse",
      "description": "Remote SSE MCP server",
      "url": "http://127.0.0.1:8080/sse",
      "enabled": false
    }
  }
}
```

---

### 4.2 Protocol & Schema Models: `app/src/main/java/dev/borich/agydroid/mcp/McpModels.kt`

Target file: `app/src/main/java/dev/borich/agydroid/mcp/McpModels.kt`

```kotlin
package dev.borich.agydroid.mcp

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

/**
 * Standard JSON-RPC 2.0 Protocol Envelopes
 */
data class JsonRpcRequest(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: String,
    @SerializedName("method") val method: String,
    @SerializedName("params") val params: JsonElement? = null
)

data class JsonRpcNotification(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("method") val method: String,
    @SerializedName("params") val params: JsonElement? = null
)

data class JsonRpcError(
    @SerializedName("code") val code: Int,
    @SerializedName("message") val message: String,
    @SerializedName("data") val data: JsonElement? = null
) {
    companion object {
        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val INTERNAL_ERROR = -32603
    }
}

data class JsonRpcResponse(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: String,
    @SerializedName("result") val result: JsonElement? = null,
    @SerializedName("error") val error: JsonRpcError? = null
)

/**
 * MCP Protocol Core Models (Draft 2024-11-05)
 */
data class McpImplementation(
    @SerializedName("name") val name: String,
    @SerializedName("version") val version: String
)

data class McpServerCapabilities(
    @SerializedName("tools") val tools: McpToolsCapability? = McpToolsCapability()
)

data class McpToolsCapability(
    @SerializedName("listChanged") val listChanged: Boolean = false
)

data class McpInitializeRequest(
    @SerializedName("protocolVersion") val protocolVersion: String = "2024-11-05",
    @SerializedName("capabilities") val capabilities: JsonObject = JsonObject(),
    @SerializedName("clientInfo") val clientInfo: McpImplementation = McpImplementation("agydroid", "1.0.0")
)

data class McpInitializeResult(
    @SerializedName("protocolVersion") val protocolVersion: String = "2024-11-05",
    @SerializedName("capabilities") val capabilities: McpServerCapabilities = McpServerCapabilities(),
    @SerializedName("serverInfo") val serverInfo: McpImplementation = McpImplementation("agydroid-mobile", "1.0.0")
)

data class McpToolDefinition(
    @SerializedName("name") val name: String,
    @SerializedName("description") val description: String,
    @SerializedName("inputSchema") val inputSchema: JsonObject
)

data class McpContent(
    @SerializedName("type") val type: String = "text",
    @SerializedName("text") val text: String? = null,
    @SerializedName("data") val data: String? = null,
    @SerializedName("mimeType") val mimeType: String? = null
)

data class McpToolResult(
    @SerializedName("content") val content: List<McpContent>,
    @SerializedName("isError") val isError: Boolean = false
) {
    val textOutput: String
        get() = content.filter { it.type == "text" }.mapNotNull { it.text }.joinToString("\n")

    companion object {
        fun text(text: String, isError: Boolean = false): McpToolResult =
            McpToolResult(content = listOf(McpContent(type = "text", text = text)), isError = isError)

        fun error(message: String): McpToolResult =
            McpToolResult(content = listOf(McpContent(type = "text", text = message)), isError = true)
    }
}

data class McpListToolsResult(
    @SerializedName("tools") val tools: List<McpToolDefinition>,
    @SerializedName("nextCursor") val nextCursor: String? = null
)

/**
 * MCP Server & Transport Interfaces
 */
interface McpTransport {
    val isConnected: Boolean
    suspend fun start()
    suspend fun sendRequest(method: String, params: JsonElement?): JsonElement
    fun close()
}

interface McpServer {
    val serverId: String
    suspend fun listTools(): List<McpToolDefinition>
    suspend fun callTool(name: String, arguments: JsonObject): McpToolResult
}

/**
 * MCP Configuration File Models (`mcp_config.json`)
 */
data class McpConfig(
    @SerializedName("mcpServers") val mcpServers: Map<String, McpServerConfig> = emptyMap()
)

data class McpServerConfig(
    @SerializedName("type") val type: String = "native", // "native", "stdio", "sse"
    @SerializedName("command") val command: String? = null,
    @SerializedName("args") val args: List<String> = emptyList(),
    @SerializedName("env") val env: Map<String, String> = emptyMap(),
    @SerializedName("url") val url: String? = null,
    @SerializedName("enabled") val enabled: Boolean = true,
    @SerializedName("description") val description: String? = null
)

/**
 * Converter between MCP Tool Schemas and Google Cloud Code Function Declarations
 */
class McpToolConverter {
    companion object {
        fun toCloudCodeToolDeclaration(mcpTool: McpToolDefinition): JsonObject {
            val funcObj = JsonObject().apply {
                addProperty("name", mcpTool.name)
                addProperty("description", mcpTool.description)

                val parameters = JsonObject().apply {
                    addProperty("type", "OBJECT")
                    val props = mcpTool.inputSchema.getAsJsonObject("properties")
                    if (props != null) {
                        add("properties", props)
                    } else {
                        add("properties", JsonObject())
                    }
                    val req = mcpTool.inputSchema.getAsJsonArray("required")
                    if (req != null) {
                        add("required", req)
                    }
                }
                add("parameters", parameters)
            }
            return funcObj
        }

        fun toCloudCodeToolsArray(tools: List<McpToolDefinition>): JsonArray {
            val funcs = JsonArray()
            tools.forEach { funcs.add(toCloudCodeToolDeclaration(it)) }
            val toolsArray = JsonArray()
            toolsArray.add(JsonObject().apply {
                add("functionDeclarations", funcs)
            })
            return toolsArray
        }
    }
}
```

---

### 4.3 Native Mobile MCP Server: `app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt`

Target file: `app/src/main/java/dev/borich/agydroid/mcp/NativeMobileMcpServer.kt`

```kotlin
package dev.borich.agydroid.mcp

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.Base64
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.AgyApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class NativeMobileMcpServer(
    private val context: Context? = null,
    override val serverId: String = "mobile",
    private val mockFilesystem: MutableMap<String, String>? = null
) : McpServer {

    companion object {
        private const val TAG = "NativeMobileMcpServer"

        val WRITE_TOOLS = setOf(
            "file_write",
            "write_file"
        )

        fun isWriteTool(name: String): Boolean = WRITE_TOOLS.contains(name)
    }

    private fun getEffectiveContext(): Context? {
        if (context != null) return context
        return try {
            AgyApplication.instance
        } catch (e: Throwable) {
            null
        }
    }

    override suspend fun listTools(): List<McpToolDefinition> = listOf(
        // 1. device_info
        McpToolDefinition(
            name = "device_info",
            description = "Get detailed Android device telemetry (OS version, model, battery, storage, memory, root status).",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject())
            }
        ),

        // 2. clipboard_read
        McpToolDefinition(
            name = "clipboard_read",
            description = "Read current plain text from Android system clipboard.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject())
            }
        ),

        // 3. clipboard_write
        McpToolDefinition(
            name = "clipboard_write",
            description = "Write text to Android system clipboard.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("text", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Text to copy to clipboard.")
                    })
                    add("label", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Optional clipboard label (default: 'agydroid').")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("text") })
            }
        ),

        // 4. file_read (and alias read_file)
        McpToolDefinition(
            name = "file_read",
            description = "Read contents of a file on the device filesystem.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Absolute path to the file.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("path") })
            }
        ),
        McpToolDefinition(
            name = "read_file",
            description = "Read contents of a file on the device filesystem (alias for file_read).",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Absolute path to the file.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("path") })
            }
        ),

        // 5. file_write (and alias write_file)
        McpToolDefinition(
            name = "file_write",
            description = "Write or create a file with given contents on the device.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Target file path.")
                    })
                    add("content", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "File text content.")
                    })
                    add("append", JsonObject().apply {
                        addProperty("type", "boolean")
                        addProperty("description", "If true, append to existing file instead of overwrite.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply {
                    add("path")
                    add("content")
                })
            }
        ),
        McpToolDefinition(
            name = "write_file",
            description = "Write or create a file with given contents on the device (alias for file_write).",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Target file path.")
                    })
                    add("content", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "File text content.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply {
                    add("path")
                    add("content")
                })
            }
        ),

        // 6. file_list (and alias list_dir)
        McpToolDefinition(
            name = "file_list",
            description = "List files and directories at a given path.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Directory path.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("path") })
            }
        ),
        McpToolDefinition(
            name = "list_dir",
            description = "List files and directories at a given path (alias for file_list).",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Directory path.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("path") })
            }
        ),

        // 7. shell_exec (and alias run_command)
        McpToolDefinition(
            name = "shell_exec",
            description = "Execute a shell command with root or standard process privileges.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("command", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Shell command to execute.")
                    })
                    add("use_root", JsonObject().apply {
                        addProperty("type", "boolean")
                        addProperty("description", "Force execution via libsu root shell (default: false).")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("command") })
            }
        ),
        McpToolDefinition(
            name = "run_command",
            description = "Execute a shell command with root privileges (alias for shell_exec).",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("command", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Shell command.")
                    })
                }
                add("properties", props)
                add("required", JsonArray().apply { add("command") })
            }
        )
    )

    override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult = withContext(Dispatchers.IO) {
        when (name) {
            "device_info" -> executeDeviceInfo()
            "clipboard_read" -> executeClipboardRead()
            "clipboard_write" -> {
                val text = arguments.get("text")?.asString ?: return@withContext McpToolResult.error("Error: missing 'text' parameter")
                val label = arguments.get("label")?.asString ?: "agydroid"
                executeClipboardWrite(text, label)
            }
            "file_read", "read_file" -> {
                val path = arguments.get("path")?.asString ?: return@withContext McpToolResult.error("Error: missing 'path' parameter")
                executeFileRead(path)
            }
            "file_write", "write_file" -> {
                val path = arguments.get("path")?.asString ?: return@withContext McpToolResult.error("Error: missing 'path' parameter")
                val content = arguments.get("content")?.asString ?: return@withContext McpToolResult.error("Error: missing 'content' parameter")
                val append = arguments.get("append")?.asBoolean ?: false
                executeFileWrite(path, content, append)
            }
            "file_list", "list_dir" -> {
                val path = arguments.get("path")?.asString ?: "/"
                executeFileList(path)
            }
            "shell_exec", "run_command" -> {
                val cmd = arguments.get("command")?.asString ?: return@withContext McpToolResult.error("Error: missing 'command' parameter")
                val useRoot = arguments.get("use_root")?.asBoolean ?: (name == "run_command")
                executeShell(cmd, useRoot)
            }
            else -> McpToolResult.error("Unknown tool '$name'")
        }
    }

    private fun executeDeviceInfo(): McpToolResult {
        val ctx = getEffectiveContext()
        val sb = StringBuilder()
        sb.appendLine("### Android Device Telemetry")
        sb.appendLine("- **Model**: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("- **OS**: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, Build ${Build.ID})")
        sb.appendLine("- **Architecture**: ${Build.SUPPORTED_ABIS.joinToString(", ")}")

        // Battery
        if (ctx != null) {
            try {
                val ifilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                val bStatus = ctx.registerReceiver(null, ifilter)
                val level = bStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = bStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                val status = bStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                sb.appendLine("- **Battery**: $pct% (Charging: $isCharging)")
            } catch (e: Exception) {
                sb.appendLine("- **Battery**: unavailable (${e.message})")
            }

            // Memory
            try {
                val actManager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                actManager?.getMemoryInfo(memInfo)
                val totalGb = String.format("%.1f", memInfo.totalMem.toDouble() / (1024 * 1024 * 1024))
                val availGb = String.format("%.1f", memInfo.availMem.toDouble() / (1024 * 1024 * 1024))
                sb.appendLine("- **Memory (RAM)**: $availGb GB available / $totalGb GB total (Low Memory: ${memInfo.lowMemory})")
            } catch (e: Exception) {
                sb.appendLine("- **Memory (RAM)**: unavailable")
            }
        }

        // Storage
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val totalBytes = stat.blockCountLong * stat.blockSizeLong
            val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
            val totalGb = String.format("%.1f", totalBytes.toDouble() / (1024 * 1024 * 1024))
            val freeGb = String.format("%.1f", freeBytes.toDouble() / (1024 * 1024 * 1024))
            sb.appendLine("- **Internal Storage**: $freeGb GB free / $totalGb GB total")
        } catch (e: Exception) {
            sb.appendLine("- **Internal Storage**: unavailable")
        }

        // Root
        val hasRoot = try { Shell.getShell().isRoot } catch (e: Throwable) { false }
        sb.appendLine("- **Root Access**: ${if (hasRoot) "Granted (libsu)" else "Not root / Not granted"}")

        return McpToolResult.text(sb.toString().trim())
    }

    private suspend fun executeClipboardRead(): McpToolResult = withContext(Dispatchers.Main) {
        val ctx = getEffectiveContext()
        if (ctx == null) {
            return@withContext McpToolResult.text("")
        }
        try {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = clipboard?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val text = clip.getItemAt(0).coerceToText(ctx).toString()
                McpToolResult.text(text)
            } else {
                // Fallback to root dumpsys / cmd clipboard
                val rootRes = withContext(Dispatchers.IO) {
                    Shell.cmd("cmd clipboard get 2>/dev/null || dumpsys clipboard 2>/dev/null").exec()
                }
                if (rootRes.isSuccess && rootRes.out.isNotEmpty()) {
                    McpToolResult.text(rootRes.out.joinToString("\n"))
                } else {
                    McpToolResult.text("")
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to read clipboard: ${e.message}")
            McpToolResult.error("Error reading clipboard: ${e.message}")
        }
    }

    private suspend fun executeClipboardWrite(text: String, label: String): McpToolResult = withContext(Dispatchers.Main) {
        val ctx = getEffectiveContext()
        if (ctx != null) {
            try {
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = ClipData.newPlainText(label, text)
                clipboard?.setPrimaryClip(clip)
                return@withContext McpToolResult.text("Successfully copied ${text.length} characters to clipboard.")
            } catch (e: Throwable) {
                Log.w(TAG, "Direct clipboard write failed: ${e.message}")
            }
        }
        // Fallback to root clipboard command
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val res = withContext(Dispatchers.IO) {
            Shell.cmd("echo '$b64' | base64 -d | cmd clipboard set 2>/dev/null").exec()
        }
        if (res.isSuccess) {
            McpToolResult.text("Successfully copied ${text.length} characters to clipboard via service.")
        } else {
            McpToolResult.error("Clipboard service unavailable")
        }
    }

    private fun executeFileRead(path: String): McpToolResult {
        if (mockFilesystem != null) {
            val content = mockFilesystem[path]
            return if (content != null) {
                McpToolResult.text(content)
            } else {
                McpToolResult.error("File not found: $path")
            }
        }

        val file = File(path)
        if (file.exists() && file.canRead()) {
            return try {
                McpToolResult.text(file.readText())
            } catch (e: Exception) {
                McpToolResult.error("Error reading file $path: ${e.message}")
            }
        }

        // Fallback to root cat
        val res = Shell.cmd("cat \"$path\" 2>&1").exec()
        return if (res.isSuccess) {
            McpToolResult.text(res.out.joinToString("\n"))
        } else {
            McpToolResult.error("File not found: $path")
        }
    }

    private fun executeFileWrite(path: String, content: String, append: Boolean): McpToolResult {
        if (mockFilesystem != null) {
            val existing = if (append) mockFilesystem[path] ?: "" else ""
            mockFilesystem[path] = existing + content
            return McpToolResult.text("Successfully written ${content.length} characters to $path")
        }

        try {
            val file = File(path)
            file.parentFile?.mkdirs()
            if (append) {
                file.appendText(content)
            } else {
                file.writeText(content)
            }
            return McpToolResult.text("Successfully written ${content.length} characters to $path")
        } catch (e: Exception) {
            // Fallback to base64 root write
            val b64 = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val redirect = if (append) ">>" else ">"
            val res = Shell.cmd("echo '$b64' | base64 -d $redirect \"$path\"").exec()
            return if (res.isSuccess) {
                McpToolResult.text("Successfully written ${content.length} characters to $path")
            } else {
                McpToolResult.error("Failed to write to $path: ${res.err.joinToString("\n")}")
            }
        }
    }

    private fun executeFileList(path: String): McpToolResult {
        if (mockFilesystem != null) {
            val prefix = if (path.endsWith("/")) path else "$path/"
            val files = mockFilesystem.keys
                .filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix).substringBefore("/") }
                .distinct()
            val output = if (files.isEmpty()) "(empty directory)" else files.joinToString("\n")
            return McpToolResult.text(output)
        }

        val file = File(path)
        if (file.exists() && file.isDirectory) {
            val list = file.listFiles()?.map { if (it.isDirectory) "${it.name}/" else it.name } ?: emptyList()
            val output = if (list.isEmpty()) "(empty directory)" else list.joinToString("\n")
            return McpToolResult.text(output)
        }

        val res = Shell.cmd("ls -la \"$path\" 2>&1").exec()
        return if (res.isSuccess) {
            val out = res.out.joinToString("\n")
            McpToolResult.text(if (out.isBlank()) "(empty directory)" else out)
        } else {
            McpToolResult.error("Cannot list directory $path: ${res.err.joinToString("\n")}")
        }
    }

    private fun executeShell(command: String, useRoot: Boolean): McpToolResult {
        val (stdout, stderr, exitCode) = try {
            if (useRoot) {
                val res = Shell.cmd(command).exec()
                Triple(res.out.joinToString("\n"), res.err.joinToString("\n"), res.code)
            } else {
                val proc = ProcessBuilder("/system/bin/sh", "-c", command).start()
                val out = proc.inputStream.bufferedReader().readText()
                val err = proc.errorStream.bufferedReader().readText()
                val code = proc.waitFor()
                Triple(out, err, code)
            }
        } catch (e: Exception) {
            val res = Shell.cmd(command).exec()
            Triple(res.out.joinToString("\n"), res.err.joinToString("\n"), res.code)
        }

        val output = buildString {
            if (stdout.isNotEmpty()) appendLine(stdout.trim())
            if (stderr.isNotEmpty()) appendLine("stderr: ${stderr.trim()}")
            append("exit code: $exitCode")
        }.trim()

        return McpToolResult(
            content = listOf(McpContent(type = "text", text = output)),
            isError = exitCode != 0
        )
    }
}
```

---

## 5. Verification Method

### 5.1 Compilation & Test Verification
1. Command:
   ```bash
   ./gradlew testDebugUnitTest
   ```
2. Invalidation Conditions:
   - Any compilation error in `app/src/main/` or `app/src/test/`.
   - Broken test contracts in `McpClientFeatureTest` or `BoundaryAndCornerCasesTest`.
   - Missing required Gson `@SerializedName` causing malformed JSON-RPC payloads.

### 5.2 Test Interoperability
Verify that `McpClientFeatureTest` passes with 0 failures when pointing to `dev.borich.agydroid.mcp.NativeMobileMcpServer` and `dev.borich.agydroid.mcp.McpModels`.
