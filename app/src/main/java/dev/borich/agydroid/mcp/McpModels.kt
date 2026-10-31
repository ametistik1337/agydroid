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
        const val SERVER_NOT_INITIALIZED = -32002
        const val TIMEOUT = -32000
        const val CONNECTION_CLOSED = -32001
    }
}

data class JsonRpcResponse(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: String? = null,
    @SerializedName("result") val result: JsonElement? = null,
    @SerializedName("error") val error: JsonRpcError? = null
) {
    val isSuccess: Boolean get() = error == null && result != null
}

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
 * MCP Server Interface
 */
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
                        val cleanProps = JsonObject()
                        for ((key, value) in props.entrySet()) {
                            if (key != "\$schema") {
                                cleanProps.add(key, value)
                            }
                        }
                        add("properties", cleanProps)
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
