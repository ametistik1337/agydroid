package dev.borich.agydroid.harness

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.borich.agydroid.contract.McpContent
import dev.borich.agydroid.contract.McpServer
import dev.borich.agydroid.contract.McpToolConverter
import dev.borich.agydroid.contract.McpToolDefinition
import dev.borich.agydroid.contract.McpToolResult
import java.util.concurrent.ConcurrentHashMap

class McpClientManager {
    private val servers = ConcurrentHashMap<String, McpServer>()

    fun registerServer(server: McpServer) {
        servers[server.serverId] = server
    }

    fun unregisterServer(serverId: String) {
        servers.remove(serverId)
    }

    suspend fun listAllTools(): List<McpToolDefinition> {
        val result = mutableListOf<McpToolDefinition>()
        for (server in servers.values) {
            result.addAll(server.listTools())
        }
        return result
    }

    suspend fun getCloudCodeToolsArray(): JsonArray {
        val allTools = listAllTools()
        return McpToolConverter.toCloudCodeToolsArray(allTools)
    }

    suspend fun executeTool(name: String, arguments: JsonObject): McpToolResult {
        for (server in servers.values) {
            val tools = server.listTools()
            if (tools.any { it.name == name }) {
                return server.callTool(name, arguments)
            }
        }
        return McpToolResult(
            content = listOf(McpContent(text = "No MCP server found handling tool '$name'")),
            isError = true
        )
    }
}
