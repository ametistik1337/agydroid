package dev.borich.agydroid.contract

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName

/**
 * Interface contract for Hybrid Model Context Protocol (MCP) subsystem (PROJECT.md § Interface Contracts).
 */
data class JsonRpcRequest(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: String,
    @SerializedName("method") val method: String,
    @SerializedName("params") val params: JsonElement? = null
)

data class JsonRpcError(
    @SerializedName("code") val code: Int,
    @SerializedName("message") val message: String,
    @SerializedName("data") val data: JsonElement? = null
)

data class JsonRpcResponse(
    @SerializedName("jsonrpc") val jsonrpc: String = "2.0",
    @SerializedName("id") val id: String,
    @SerializedName("result") val result: JsonElement? = null,
    @SerializedName("error") val error: JsonRpcError? = null
)

data class McpToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject
)

data class McpContent(
    val type: String = "text",
    val text: String? = null,
    val data: String? = null,
    val mimeType: String? = null
)

data class McpToolResult(
    val content: List<McpContent>,
    val isError: Boolean = false
) {
    val textOutput: String
        get() = content.filter { it.type == "text" }.mapNotNull { it.text }.joinToString("\n")
}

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

class McpToolConverter {
    companion object {
        fun toCloudCodeToolDeclaration(mcpTool: McpToolDefinition): JsonObject {
            val funcObj = JsonObject().apply {
                addProperty("name", mcpTool.name)
                addProperty("description", mcpTool.description)

                // Convert JSON Schema type to Cloud Code uppercase format if needed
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
