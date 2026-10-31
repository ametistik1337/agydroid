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
            transport.sendNotification("notifications/initialized", JsonObject())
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
            } catch (_: Exception) {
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
        } catch (_: Exception) {
            val contentList = mutableListOf<McpContent>()
            val contentArr = resObj.getAsJsonArray("content")
            if (contentArr != null) {
                for (item in contentArr) {
                    val txt = if (item.isJsonObject && item.asJsonObject.has("text")) {
                        item.asJsonObject.get("text").asString
                    } else {
                        item.toString()
                    }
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
