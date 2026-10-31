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
 * Central Manager for Hybrid Model Context Protocol (MCP) in agydroid.
 * Manages server lifecycles (Native, Stdio, SSE), tool aggregation,
 * schema translation to Cloud Code / Gemini format, and tool dispatch.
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

    fun registerServer(server: McpServer) {
        servers[server.serverId] = server
        Log.i(TAG, "Registered MCP server: ${server.serverId}")
    }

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

    fun loadConfig(context: Context? = null): McpConfig {
        val appContext = context ?: try { AgyApplication.instance } catch (_: Throwable) { null }

        // 1. User config in internal storage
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

        // 2. Bundled assets/gemini/mcp_config.json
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

        // 3. Fallback: native mobile server enabled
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
                            context = context,
                            serverId = serverId
                        )
                        registerServer(nativeServer)
                    }
                    "stdio" -> {
                        val cmd = serverConf.command
                        if (!cmd.isNullOrBlank()) {
                            val transport = StdioRootMcpTransport(
                                serverName = serverId,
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
                            val transport = SseMcpTransport(serverName = serverId, sseUrl = url)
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

    suspend fun getCloudCodeToolsArray(): JsonArray {
        val allTools = listAllTools()
        return McpToolConverter.toCloudCodeToolsArray(allTools)
    }

    suspend fun hasTool(name: String): Boolean {
        if (name.startsWith("${MCP_PREFIX}${PREFIX_SEPARATOR}")) {
            val parts = name.split(PREFIX_SEPARATOR)
            if (parts.size >= 3) {
                val serverId = parts[1]
                val toolName = parts.subList(2, parts.size).joinToString(PREFIX_SEPARATOR)
                val server = servers[serverId] ?: return false
                val tools = try { server.listTools() } catch (_: Exception) { emptyList() }
                return tools.any { it.name == toolName }
            }
        }
        for (server in servers.values) {
            val tools = try { server.listTools() } catch (_: Exception) { emptyList() }
            if (tools.any { it.name == name }) return true
        }
        return false
    }

    suspend fun getPrefixedNameForTool(name: String): String? {
        for (server in servers.values) {
            val tools = try { server.listTools() } catch (_: Exception) { emptyList() }
            if (tools.any { it.name == name }) {
                return "${MCP_PREFIX}${PREFIX_SEPARATOR}${server.serverId}${PREFIX_SEPARATOR}$name"
            }
        }
        return null
    }

    suspend fun executeTool(
        name: String,
        arguments: JsonObject,
        timeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS
    ): McpToolResult {
        // 1. Prefixed route: mcp__<serverId>__<toolName>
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

        // 2. Direct route: search servers providing tool
        for (server in servers.values) {
            val tools = try { server.listTools() } catch (_: Exception) { emptyList() }
            if (tools.any { it.name == name }) {
                return executeWithTimeout(server, name, arguments, timeoutMs)
            }
        }

        // 3. Not found
        return McpToolResult(
            content = listOf(McpContent(type = "text", text = "No MCP server found handling tool '$name'")),
            isError = true
        )
    }

    suspend fun executeTool(
        name: String,
        argsJson: String,
        timeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS
    ): McpToolResult {
        val argsObj = try {
            JsonParser.parseString(argsJson).asJsonObject
        } catch (_: Exception) {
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
        } catch (_: TimeoutCancellationException) {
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

    fun close() {
        clearServers()
    }
}
