package dev.borich.agydroid.harness

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.contract.JsonRpcError
import dev.borich.agydroid.contract.JsonRpcRequest
import dev.borich.agydroid.contract.JsonRpcResponse
import dev.borich.agydroid.contract.McpContent
import dev.borich.agydroid.contract.McpServer
import dev.borich.agydroid.contract.McpToolDefinition
import dev.borich.agydroid.contract.McpToolResult
import dev.borich.agydroid.contract.McpTransport

class MockMcpTransport(
    private val handler: suspend (method: String, params: JsonElement?) -> JsonElement
) : McpTransport {
    private var connected = false

    override val isConnected: Boolean
        get() = connected

    override suspend fun start() {
        connected = true
    }

    override suspend fun sendRequest(method: String, params: JsonElement?): JsonElement {
        if (!connected) throw IllegalStateException("McpTransport is not connected")
        return handler(method, params)
    }

    override fun close() {
        connected = false
    }
}

class NativeMobileMcpServer(
    override val serverId: String = "native-mobile",
    private val mockFilesystem: MutableMap<String, String> = mutableMapOf()
) : McpServer {

    private val tools = listOf(
        McpToolDefinition(
            name = "read_file",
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
            name = "write_file",
            description = "Write or create a file with given contents on the device.",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                val props = JsonObject().apply {
                    add("path", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "Target path.")
                    })
                    add("content", JsonObject().apply {
                        addProperty("type", "string")
                        addProperty("description", "File content.")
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
            name = "list_dir",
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
            name = "run_command",
            description = "Execute a shell command with root privileges.",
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

    override suspend fun listTools(): List<McpToolDefinition> = tools

    override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
        return when (name) {
            "read_file" -> {
                val path = arguments.get("path")?.asString ?: return McpToolResult(
                    content = listOf(McpContent(text = "Error: missing 'path' parameter")),
                    isError = true
                )
                val content = mockFilesystem[path]
                if (content != null) {
                    McpToolResult(content = listOf(McpContent(text = content)))
                } else {
                    McpToolResult(
                        content = listOf(McpContent(text = "File not found: $path")),
                        isError = true
                    )
                }
            }
            "write_file" -> {
                val path = arguments.get("path")?.asString ?: return McpToolResult(
                    content = listOf(McpContent(text = "Error: missing 'path' parameter")),
                    isError = true
                )
                val content = arguments.get("content")?.asString ?: ""
                mockFilesystem[path] = content
                McpToolResult(
                    content = listOf(McpContent(text = "Successfully written ${content.length} characters to $path"))
                )
            }
            "list_dir" -> {
                val path = arguments.get("path")?.asString ?: "/"
                val prefix = if (path.endsWith("/")) path else "$path/"
                val files = mockFilesystem.keys
                    .filter { it.startsWith(prefix) }
                    .map { it.removePrefix(prefix).substringBefore("/") }
                    .distinct()
                val output = if (files.isEmpty()) "(empty directory)" else files.joinToString("\n")
                McpToolResult(content = listOf(McpContent(text = output)))
            }
            "run_command" -> {
                val cmd = arguments.get("command")?.asString ?: return McpToolResult(
                    content = listOf(McpContent(text = "Error: missing 'command' parameter")),
                    isError = true
                )
                McpToolResult(content = listOf(McpContent(text = "Command executed: $cmd\nexit code: 0")))
            }
            else -> {
                McpToolResult(
                    content = listOf(McpContent(text = "Unknown tool '$name'")),
                    isError = true
                )
            }
        }
    }
}
