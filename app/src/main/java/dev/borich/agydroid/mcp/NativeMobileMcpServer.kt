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

/**
 * In-process Native Kotlin Mobile MCP Server (serverId = "mobile").
 * Exposes core mobile tools: device_info, clipboard, files, and shell execution.
 * Supports optional mockFilesystem and optional context for unit testing without Android runtime.
 */
class NativeMobileMcpServer(
    private val context: Context? = null,
    override val serverId: String = "mobile",
    private val mockFilesystem: MutableMap<String, String>? = null
) : McpServer {

    companion object {
        private const val TAG = "NativeMobileMcpServer"

        val WRITE_TOOLS = setOf(
            "file_write",
            "write_file",
            "clipboard_write"
        )

        fun isWriteTool(name: String): Boolean = WRITE_TOOLS.contains(name)
    }

    private fun getEffectiveContext(): Context? {
        if (context != null) return context
        return try {
            AgyApplication.instance
        } catch (_: Throwable) {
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

        // 4. file_read & read_file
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

        // 5. file_write & write_file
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

        // 6. file_list & list_dir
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

        // 7. shell_exec & run_command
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

    override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
        return when (name) {
            "device_info" -> executeDeviceInfo()
            "clipboard_read" -> executeClipboardRead()
            "clipboard_write" -> {
                val text = arguments.get("text")?.asString
                    ?: return McpToolResult.error("Error: missing 'text' parameter")
                val label = arguments.get("label")?.asString ?: "agydroid"
                executeClipboardWrite(text, label)
            }
            "file_read", "read_file" -> {
                val path = arguments.get("path")?.asString
                    ?: return McpToolResult.error("Error: missing 'path' parameter")
                executeFileRead(path)
            }
            "file_write", "write_file" -> {
                val path = arguments.get("path")?.asString
                    ?: return McpToolResult.error("Error: missing 'path' parameter")
                val content = arguments.get("content")?.asString
                    ?: return McpToolResult.error("Error: missing 'content' parameter")
                val append = arguments.get("append")?.asBoolean ?: false
                executeFileWrite(path, content, append)
            }
            "file_list", "list_dir" -> {
                val path = arguments.get("path")?.asString ?: "/"
                executeFileList(path)
            }
            "shell_exec", "run_command" -> {
                val cmd = arguments.get("command")?.asString
                    ?: return McpToolResult.error("Error: missing 'command' parameter")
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
        val model = Build.MODEL ?: "Generic Android"
        val manufacturer = Build.MANUFACTURER ?: "Google"
        val device = Build.DEVICE ?: "generic"
        val release = Build.VERSION.RELEASE ?: "14"
        val sdkInt = Build.VERSION.SDK_INT
        val buildId = Build.ID ?: "UP1A.231005.007"
        val abis = Build.SUPPORTED_ABIS?.joinToString(", ") ?: "arm64-v8a"

        sb.appendLine("- **Model**: $manufacturer $model ($device)")
        sb.appendLine("- **OS**: Android $release (API $sdkInt, Build $buildId)")
        sb.appendLine("- **Architecture**: $abis")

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
            } catch (e: Throwable) {
                sb.appendLine("- **Battery**: unavailable (${e.message})")
            }

            try {
                val actManager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                actManager?.getMemoryInfo(memInfo)
                val totalGb = String.format("%.1f", memInfo.totalMem.toDouble() / (1024 * 1024 * 1024))
                val availGb = String.format("%.1f", memInfo.availMem.toDouble() / (1024 * 1024 * 1024))
                sb.appendLine("- **Memory (RAM)**: $availGb GB available / $totalGb GB total (Low Memory: ${memInfo.lowMemory})")
            } catch (_: Throwable) {
                sb.appendLine("- **Memory (RAM)**: unavailable")
            }
        }

        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val totalBytes = stat.blockCountLong * stat.blockSizeLong
            val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
            val totalGb = String.format("%.1f", totalBytes.toDouble() / (1024 * 1024 * 1024))
            val freeGb = String.format("%.1f", freeBytes.toDouble() / (1024 * 1024 * 1024))
            sb.appendLine("- **Internal Storage**: $freeGb GB free / $totalGb GB total")
        } catch (_: Throwable) {
            sb.appendLine("- **Internal Storage**: unavailable")
        }

        val hasRoot = try { Shell.getShell().isRoot } catch (_: Throwable) { false }
        sb.appendLine("- **Root Access**: ${if (hasRoot) "Granted (libsu)" else "Not root / Not granted"}")

        return McpToolResult.text(sb.toString().trim())
    }

    private suspend fun executeClipboardRead(): McpToolResult {
        val ctx = getEffectiveContext()
        if (ctx == null) {
            return McpToolResult.text("")
        }
        return try {
            withContext(Dispatchers.Main) {
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = clipboard?.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    val text = clip.getItemAt(0).coerceToText(ctx).toString()
                    McpToolResult.text(text)
                } else {
                    val rootRes = withContext(Dispatchers.IO) {
                        Shell.cmd("cmd clipboard get 2>/dev/null || dumpsys clipboard 2>/dev/null").exec()
                    }
                    if (rootRes.isSuccess && rootRes.out.isNotEmpty()) {
                        McpToolResult.text(rootRes.out.joinToString("\n"))
                    } else {
                        McpToolResult.text("")
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to read clipboard: ${e.message}")
            McpToolResult.error("Error reading clipboard: ${e.message}")
        }
    }

    private suspend fun executeClipboardWrite(text: String, label: String): McpToolResult {
        val ctx = getEffectiveContext()
        if (ctx != null) {
            try {
                val success = withContext(Dispatchers.Main) {
                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val clip = ClipData.newPlainText(label, text)
                    clipboard?.setPrimaryClip(clip)
                    true
                }
                if (success) {
                    return McpToolResult.text("Successfully copied ${text.length} characters to clipboard.")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Direct clipboard write failed: ${e.message}")
            }
        }

        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val res = withContext(Dispatchers.IO) {
            Shell.cmd("echo '$b64' | base64 -d | cmd clipboard set 2>/dev/null").exec()
        }
        return if (res.isSuccess) {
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
        } catch (_: Exception) {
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
        if (mockFilesystem != null) {
            return McpToolResult.text("Command executed: $command\nexit code: 0")
        }

        val res = if (useRoot) {
            dev.borich.agydroid.root.RootShellManager.execute(command)
        } else {
            try {
                val shBinary = if (java.io.File("/system/bin/sh").exists()) "/system/bin/sh" else "sh"
                val proc = ProcessBuilder(shBinary, "-c", command)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                val code = proc.waitFor()
                dev.borich.agydroid.root.CommandResult(out, "", code, isRoot = false)
            } catch (e: Exception) {
                dev.borich.agydroid.root.RootShellManager.execute(command)
            }
        }

        val output = buildString {
            if (res.stdout.isNotEmpty()) appendLine(res.stdout.trim())
            if (res.stderr.isNotEmpty()) appendLine("stderr: ${res.stderr.trim()}")
            append("exit code: ${res.exitCode}")
        }.trim()

        return McpToolResult(
            content = listOf(McpContent(type = "text", text = output)),
            isError = !res.isSuccess
        )
    }
}
