package dev.borich.agydroid.mcp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Production Unit Test Suite for Milestone 3: Hybrid Model Context Protocol (MCP) Client.
 * Validates dev.borich.agydroid.mcp components directly:
 * - JSON-RPC 2.0 serialization/deserialization
 * - McpToolConverter (translating JSON Schema to Cloud Code format without $schema meta-fields)
 * - NativeMobileMcpServer (telemetry, clipboard, file read/write/list, shell exec, alias compatibility)
 * - TransportMcpServer (handshake, tools/list, tools/call)
 * - McpClientManager (config parsing, dynamic aggregation, prefix routing, direct routing, timeouts, error reporting)
 * - NativeAgentEngine integration (dynamic tool injection, plan mode guard expansion for MCP write tools)
 */
class McpProductionUnitTest {

    private val gson = Gson()
    private lateinit var manager: McpClientManager
    private lateinit var nativeServer: NativeMobileMcpServer
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        mockFs.clear()
        mockFs["/sdcard/main.py"] = "import sys\nprint('Production MCP running')"
        nativeServer = NativeMobileMcpServer(
            serverId = "mobile",
            mockFilesystem = mockFs
        )
        manager = McpClientManager(gson)
        manager.registerServer(nativeServer)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // 1. JSON-RPC 2.0 Serialization & Deserialization
    @Test
    fun testJsonRpcRequestAndResponseSerialization() {
        val req = JsonRpcRequest(
            id = "test-req-42",
            method = "tools/call",
            params = JsonObject().apply {
                addProperty("name", "device_info")
            }
        )
        val json = gson.toJson(req)
        assertTrue(json.contains("\"jsonrpc\":\"2.0\""))
        assertTrue(json.contains("\"id\":\"test-req-42\""))
        assertTrue(json.contains("\"method\":\"tools/call\""))

        val responseJson = """
            {
                "jsonrpc": "2.0",
                "id": "test-req-42",
                "result": {
                    "content": [
                        {"type": "text", "text": "Android Telemetry OK"}
                    ],
                    "isError": false
                }
            }
        """.trimIndent()
        val resp = gson.fromJson(responseJson, JsonRpcResponse::class.java)
        assertEquals("2.0", resp.jsonrpc)
        assertEquals("test-req-42", resp.id)
        assertTrue(resp.isSuccess)
        assertNotNull(resp.result)
        assertNull(resp.error)

        val toolResult = gson.fromJson(resp.result, McpToolResult::class.java)
        assertEquals("Android Telemetry OK", toolResult.textOutput)
        assertFalse(toolResult.isError)
    }

    @Test
    fun testJsonRpcErrorSerialization() {
        val err = JsonRpcError(
            code = JsonRpcError.METHOD_NOT_FOUND,
            message = "Method not found"
        )
        val resp = JsonRpcResponse(
            id = "err-1",
            error = err
        )
        assertFalse(resp.isSuccess)
        assertEquals(JsonRpcError.METHOD_NOT_FOUND, resp.error?.code)
        assertEquals("Method not found", resp.error?.message)
    }

    // 2. McpToolConverter Schema Translation
    @Test
    fun testMcpToolConverterTranslatesSchemaWithoutMetaFields() {
        val schemaWithMeta = JsonObject().apply {
            addProperty("\$schema", "http://json-schema.org/draft-07/schema#")
            addProperty("type", "object")
            val props = JsonObject().apply {
                add("\$schema", JsonObject().apply { addProperty("type", "string") })
                add("target_file", JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", "Path to file")
                })
            }
            add("properties", props)
            val req = com.google.gson.JsonArray().apply { add("target_file") }
            add("required", req)
        }

        val toolDef = McpToolDefinition(
            name = "custom_file_tool",
            description = "Custom file manipulator",
            inputSchema = schemaWithMeta
        )

        val cloudCodeDecl = McpToolConverter.toCloudCodeToolDeclaration(toolDef)
        assertEquals("custom_file_tool", cloudCodeDecl.get("name").asString)
        assertEquals("Custom file manipulator", cloudCodeDecl.get("description").asString)

        val parameters = cloudCodeDecl.getAsJsonObject("parameters")
        assertEquals("OBJECT", parameters.get("type").asString)

        val props = parameters.getAsJsonObject("properties")
        assertFalse("Must strip \$schema meta property", props.has("\$schema"))
        assertTrue("Must retain functional property", props.has("target_file"))

        val req = parameters.getAsJsonArray("required")
        assertEquals(1, req.size())
        assertEquals("target_file", req.get(0).asString)

        val toolsArray = McpToolConverter.toCloudCodeToolsArray(listOf(toolDef))
        assertEquals(1, toolsArray.size())
        val funcs = toolsArray[0].asJsonObject.getAsJsonArray("functionDeclarations")
        assertEquals(1, funcs.size())
        assertEquals("custom_file_tool", funcs[0].asJsonObject.get("name").asString)
    }

    // 3. NativeMobileMcpServer Operations & Aliases
    @Test
    fun testNativeMobileMcpServerExposesAllStandardAndAliasTools() = runTest {
        val tools = nativeServer.listTools()
        val names = tools.map { it.name }.toSet()

        // Standard specifications
        assertTrue(names.contains("device_info"))
        assertTrue(names.contains("clipboard_read"))
        assertTrue(names.contains("clipboard_write"))
        assertTrue(names.contains("file_read"))
        assertTrue(names.contains("file_write"))
        assertTrue(names.contains("file_list"))
        assertTrue(names.contains("shell_exec"))

        // Backward compatibility aliases
        assertTrue(names.contains("read_file"))
        assertTrue(names.contains("write_file"))
        assertTrue(names.contains("list_dir"))
        assertTrue(names.contains("run_command"))
    }

    @Test
    fun testNativeMobileMcpServerDeviceInfo() = runTest {
        val result = nativeServer.callTool("device_info", JsonObject())
        assertFalse(result.isError)
        assertTrue(result.textOutput.contains("Android Device Telemetry"))
        assertTrue(result.textOutput.contains("OS"))
        assertTrue(result.textOutput.contains("Model"))
    }

    @Test
    fun testNativeMobileMcpServerFileReadWriteAndAliases() = runTest {
        // Read existing file via standard name
        val readArgs = JsonObject().apply { addProperty("path", "/sdcard/main.py") }
        val readResult = nativeServer.callTool("file_read", readArgs)
        assertFalse(readResult.isError)
        assertTrue(readResult.textOutput.contains("Production MCP running"))

        // Read existing file via alias
        val aliasReadResult = nativeServer.callTool("read_file", readArgs)
        assertEquals(readResult.textOutput, aliasReadResult.textOutput)

        // Write file via standard name
        val writeArgs = JsonObject().apply {
            addProperty("path", "/sdcard/new_file.txt")
            addProperty("content", "Hello production MCP world")
        }
        val writeResult = nativeServer.callTool("file_write", writeArgs)
        assertFalse(writeResult.isError)
        assertEquals("Hello production MCP world", mockFs["/sdcard/new_file.txt"])

        // Write file with append
        val appendArgs = JsonObject().apply {
            addProperty("path", "/sdcard/new_file.txt")
            addProperty("content", " - appended")
            addProperty("append", true)
        }
        nativeServer.callTool("file_write", appendArgs)
        assertEquals("Hello production MCP world - appended", mockFs["/sdcard/new_file.txt"])
    }

    @Test
    fun testNativeMobileMcpServerMissingParameters() = runTest {
        val emptyArgs = JsonObject()
        val readErr = nativeServer.callTool("file_read", emptyArgs)
        assertTrue(readErr.isError)
        assertTrue(readErr.textOutput.contains("missing 'path'"))

        val writeErr = nativeServer.callTool("file_write", JsonObject().apply { addProperty("path", "/sdcard/f.txt") })
        assertTrue(writeErr.isError)
        assertTrue(writeErr.textOutput.contains("missing 'content'"))

        val shellErr = nativeServer.callTool("shell_exec", emptyArgs)
        assertTrue(shellErr.isError)
        assertTrue(shellErr.textOutput.contains("missing 'command'"))
    }

    @Test
    fun testNativeMobileMcpServerWriteToolClassifier() {
        assertTrue(NativeMobileMcpServer.isWriteTool("file_write"))
        assertTrue(NativeMobileMcpServer.isWriteTool("write_file"))
        assertTrue(NativeMobileMcpServer.isWriteTool("clipboard_write"))
        assertFalse(NativeMobileMcpServer.isWriteTool("file_read"))
        assertFalse(NativeMobileMcpServer.isWriteTool("device_info"))
        assertFalse(NativeMobileMcpServer.isWriteTool("shell_exec"))
    }

    // 4. TransportMcpServer Handshake & Tool Invocation
    @Test
    fun testTransportMcpServerHandshakeAndDispatch() = runTest {
        val mockTransport = object : McpTransport {
            private val _state = MutableStateFlow(TransportState.DISCONNECTED)
            override val state: StateFlow<TransportState> = _state.asStateFlow()
            override val notifications = MutableSharedFlow<JsonRpcNotification>().asSharedFlow()

            var initCalled = false
            var toolsListCalled = false
            var toolCallInvoked = false

            override suspend fun start() {
                _state.value = TransportState.CONNECTED
            }

            override suspend fun sendRequest(method: String, params: com.google.gson.JsonElement?): JsonRpcResponse {
                return when (method) {
                    "initialize" -> {
                        initCalled = true
                        JsonRpcResponse(
                            id = "1",
                            result = JsonObject().apply {
                                addProperty("protocolVersion", "2024-11-05")
                            }
                        )
                    }
                    "tools/list" -> {
                        toolsListCalled = true
                        JsonRpcResponse(
                            id = "2",
                            result = JsonObject().apply {
                                val tools = com.google.gson.JsonArray().apply {
                                    add(JsonObject().apply {
                                        addProperty("name", "remote_tool")
                                        addProperty("description", "Remote testing tool")
                                        add("inputSchema", JsonObject().apply {
                                            addProperty("type", "object")
                                            add("properties", JsonObject())
                                        })
                                    })
                                }
                                add("tools", tools)
                            }
                        )
                    }
                    "tools/call" -> {
                        toolCallInvoked = true
                        val res = McpToolResult(content = listOf(McpContent(type = "text", text = "Remote success")))
                        JsonRpcResponse(
                            id = "3",
                            result = gson.toJsonTree(res)
                        )
                    }
                    else -> JsonRpcResponse(id = "x", error = JsonRpcError(-32601, "Unknown method"))
                }
            }

            override suspend fun sendRequest(method: String, params: Any?): JsonRpcResponse {
                return sendRequest(method, gson.toJsonTree(params))
            }

            override suspend fun sendNotification(method: String, params: Any?) {}
            override fun close() {
                _state.value = TransportState.CLOSED
            }
        }

        val transportServer = TransportMcpServer(
            serverId = "remote-node",
            transport = mockTransport,
            gson = gson
        )

        val tools = transportServer.listTools()
        assertTrue(mockTransport.initCalled)
        assertTrue(mockTransport.toolsListCalled)
        assertEquals(1, tools.size)
        assertEquals("remote_tool", tools[0].name)

        val callRes = transportServer.callTool("remote_tool", JsonObject())
        assertTrue(mockTransport.toolCallInvoked)
        assertFalse(callRes.isError)
        assertEquals("Remote success", callRes.textOutput)

        transportServer.close()
        assertEquals(TransportState.CLOSED, mockTransport.state.value)
    }

    // 5. McpClientManager Routing & Aggregation
    @Test
    fun testMcpClientManagerRoutingDirectAndPrefixed() = runTest {
        // Direct routing
        val directResult = manager.executeTool(
            name = "file_read",
            arguments = JsonObject().apply { addProperty("path", "/sdcard/main.py") }
        )
        assertEquals("Should not be error: ${directResult.textOutput}", false, directResult.isError)
        assertTrue(directResult.textOutput.contains("Production MCP running"))

        // Prefixed routing: mcp__mobile__file_read
        val prefixedResult = manager.executeTool(
            name = "mcp__mobile__file_read",
            arguments = JsonObject().apply { addProperty("path", "/sdcard/main.py") }
        )
        assertFalse(prefixedResult.isError)
        assertEquals(directResult.textOutput, prefixedResult.textOutput)

        // Unregistered tool returns descriptive error
        val unreg = manager.executeTool("non_existent_tool", JsonObject())
        assertTrue(unreg.isError)
        assertTrue(unreg.textOutput.contains("No MCP server found"))
    }

    @Test
    fun testMcpClientManagerAggregation() = runTest {
        val allTools = manager.listAllTools()
        val names = allTools.map { it.name }
        assertTrue(names.contains("device_info"))
        assertTrue(names.contains("file_read"))

        val toolsArray = manager.getCloudCodeToolsArray()
        assertTrue(toolsArray.size() > 0)
        val funcs = toolsArray[0].asJsonObject.getAsJsonArray("functionDeclarations")
        assertTrue(funcs.size() >= 7)
    }

    // 6. NativeAgentEngine Plan Mode Guard for MCP write tools
    @Test
    fun testNativeAgentEngineBlocksMcpWriteToolsInPlanMode() {
        val planBlockedTools = listOf(
            "file_write",
            "write_file",
            "clipboard_write",
            "mcp__mobile__file_write",
            "mcp__mobile__clipboard_write"
        )
        for (tool in planBlockedTools) {
            val allowed = NativeAgentEngine.isToolAllowedInPlanMode(tool, "{}")
            assertFalse("Tool '$tool' must be blocked in PLAN mode", allowed)
        }

        // Destructive shell in shell_exec
        val destructiveShell = NativeAgentEngine.isToolAllowedInPlanMode("shell_exec", "{\"command\": \"rm -rf /\"}")
        assertFalse("Destructive command in shell_exec must be blocked in PLAN mode", destructiveShell)

        val prefixedDestructive = NativeAgentEngine.isToolAllowedInPlanMode("mcp__mobile__shell_exec", "{\"command\": \"rm -rf /sdcard\"}")
        assertFalse("Prefixed destructive command in shell_exec must be blocked in PLAN mode", prefixedDestructive)

        // Safe shell tool
        val safeShell = NativeAgentEngine.isToolAllowedInPlanMode("shell_exec", "{\"command\": \"ls -la\"}")
        assertTrue("Safe command in shell_exec must be allowed in PLAN mode", safeShell)

        // Read tools allowed
        assertTrue(NativeAgentEngine.isToolAllowedInPlanMode("file_read", "{}"))
        assertTrue(NativeAgentEngine.isToolAllowedInPlanMode("device_info", "{}"))
        assertTrue(NativeAgentEngine.isToolAllowedInPlanMode("mcp__mobile__file_read", "{}"))
    }

    @Test
    fun testNativeAgentEngineExecuteToolRoutesToMcpManager() = runTest {
        val engine = NativeAgentEngine(mcpClientManager = manager)

        // Execution of MCP tool via engine
        val output = engine.executeTool(
            name = "file_read",
            argsJson = "{\"path\": \"/sdcard/main.py\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.AUTO
        )
        assertTrue(output.contains("Production MCP running"))

        // Execution of MCP write tool blocked in PLAN mode
        val blockedOutput = engine.executeTool(
            name = "file_write",
            argsJson = "{\"path\": \"/sdcard/blocked.txt\", \"content\": \"data\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.PLAN
        )
        assertEquals(NativeAgentEngine.PLAN_BLOCKED_MESSAGE, blockedOutput)
    }
}
