package dev.borich.agydroid.tier1

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.contract.JsonRpcError
import dev.borich.agydroid.contract.JsonRpcRequest
import dev.borich.agydroid.contract.JsonRpcResponse
import dev.borich.agydroid.contract.McpContent
import dev.borich.agydroid.contract.McpServer
import dev.borich.agydroid.contract.McpToolConverter
import dev.borich.agydroid.contract.McpToolDefinition
import dev.borich.agydroid.contract.McpToolResult
import dev.borich.agydroid.harness.McpClientManager
import dev.borich.agydroid.harness.MockMcpTransport
import dev.borich.agydroid.harness.NativeMobileMcpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage for Hybrid Model Context Protocol (MCP) Client (F9, F10, F11, F12, F13).
 */
class McpClientFeatureTest {

    private val gson = Gson()
    private lateinit var manager: McpClientManager
    private lateinit var nativeServer: NativeMobileMcpServer
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockFs.clear()
        mockFs["/sdcard/test.py"] = "print('Hello MCP')"
        nativeServer = NativeMobileMcpServer(mockFilesystem = mockFs)
        manager = McpClientManager()
        manager.registerServer(nativeServer)
    }

    @Test
    fun testJsonRpcSerializationAndDeserialization() {
        // F9: Verify JSON-RPC 2.0 request and response compliance
        val req = JsonRpcRequest(
            id = "req-1",
            method = "tools/call",
            params = JsonObject().apply {
                addProperty("name", "read_file")
            }
        )
        val jsonStr = gson.toJson(req)
        assertTrue(jsonStr.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(jsonStr.contains("\"id\":\"req-1\""))
        assertTrue(jsonStr.contains("\"method\":\"tools/call\""))

        // Deserialization of response
        val respJson = """
            {
                "jsonrpc": "2.0",
                "id": "req-1",
                "result": {
                    "content": [{"type": "text", "text": "File content"}]
                }
            }
        """.trimIndent()
        val parsedResp = gson.fromJson(respJson, JsonRpcResponse::class.java)
        assertEquals("2.0", parsedResp.jsonrpc)
        assertEquals("req-1", parsedResp.id)
        assertNotNull(parsedResp.result)
    }

    @Test
    fun testNativeMobileMcpServerToolListing() = runTest {
        // F10: Built-in Kotlin tools for file explorer, buffer, shell
        val tools = nativeServer.listTools()
        val toolNames = tools.map { it.name }.toSet()
        assertTrue(toolNames.contains("read_file"))
        assertTrue(toolNames.contains("write_file"))
        assertTrue(toolNames.contains("list_dir"))
        assertTrue(toolNames.contains("run_command"))
    }

    @Test
    fun testMcpToolSchemaTranslationToCloudCodeFormat() {
        // F9, F13: McpToolDefinition is converted into Cloud Code functionDeclaration
        val def = McpToolDefinition(
            name = "custom_tool",
            description = "Custom test tool",
            inputSchema = JsonObject().apply {
                addProperty("type", "object")
                add("properties", JsonObject().apply {
                    add("param1", JsonObject().apply {
                        addProperty("type", "string")
                    })
                })
            }
        )

        val cloudCodeFunc = McpToolConverter.toCloudCodeToolDeclaration(def)
        assertEquals("custom_tool", cloudCodeFunc.get("name").asString)
        assertEquals("Custom test tool", cloudCodeFunc.get("description").asString)
        val params = cloudCodeFunc.getAsJsonObject("parameters")
        assertEquals("OBJECT", params.get("type").asString)
        assertTrue(params.has("properties"))
    }

    @Test
    fun testDynamicToolRegistrationAggregatesAcrossServers() = runTest {
        // F13: McpClientManager aggregates tools across native and external servers
        val externalServer = object : McpServer {
            override val serverId: String = "external-python"
            override suspend fun listTools(): List<McpToolDefinition> = listOf(
                McpToolDefinition(
                    name = "python_eval",
                    description = "Execute python script",
                    inputSchema = JsonObject()
                )
            )
            override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
                return McpToolResult(content = listOf(McpContent(text = "Eval result: 42")))
            }
        }

        manager.registerServer(externalServer)
        val allTools = manager.listAllTools()
        val names = allTools.map { it.name }
        assertTrue(names.contains("read_file"))
        assertTrue(names.contains("python_eval"))

        // Check Cloud Code tools array generation
        val toolsArray = manager.getCloudCodeToolsArray()
        assertTrue(toolsArray.size() > 0)
        val funcs = toolsArray[0].asJsonObject.getAsJsonArray("functionDeclarations")
        assertTrue(funcs.size() >= 5)
    }

    @Test
    fun testMcpToolExecutionDispatchAndResultHandling() = runTest {
        // F13: Calling executeTool routes to the appropriate server and returns McpToolResult
        val readArgs = JsonObject().apply {
            addProperty("path", "/sdcard/test.py")
        }
        val result = manager.executeTool("read_file", readArgs)
        assertFalse(result.isError)
        assertEquals("print('Hello MCP')", result.textOutput)

        // Write file tool
        val writeArgs = JsonObject().apply {
            addProperty("path", "/sdcard/output.txt")
            addProperty("content", "Generated by MCP")
        }
        val writeResult = manager.executeTool("write_file", writeArgs)
        assertFalse(writeResult.isError)
        assertEquals("Generated by MCP", mockFs["/sdcard/output.txt"])
    }

    @Test
    fun testMcpTransportLifecycle() = runTest {
        // F11, F12: Transport connect, request, close
        var echoCalled = false
        val transport = MockMcpTransport { method, _ ->
            if (method == "ping") {
                echoCalled = true
                JsonObject().apply { addProperty("pong", true) }
            } else {
                JsonObject()
            }
        }

        assertFalse(transport.isConnected)
        transport.start()
        assertTrue(transport.isConnected)

        val res = transport.sendRequest("ping", null)
        assertTrue(echoCalled)
        assertTrue(res.asJsonObject.get("pong").asBoolean)

        transport.close()
        assertFalse(transport.isConnected)
    }
}
