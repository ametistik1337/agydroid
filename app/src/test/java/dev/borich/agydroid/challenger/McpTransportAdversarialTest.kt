package dev.borich.agydroid.challenger

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.mcp.JsonRpcError
import dev.borich.agydroid.mcp.JsonRpcNotification
import dev.borich.agydroid.mcp.JsonRpcRequest
import dev.borich.agydroid.mcp.JsonRpcResponse
import dev.borich.agydroid.mcp.McpContent
import dev.borich.agydroid.mcp.McpRpcException
import dev.borich.agydroid.mcp.McpTimeoutException
import dev.borich.agydroid.mcp.McpToolResult
import dev.borich.agydroid.mcp.McpTransportClosedException
import dev.borich.agydroid.mcp.McpTransportException
import dev.borich.agydroid.mcp.SseMcpTransport
import dev.borich.agydroid.mcp.StdioRootMcpTransport
import dev.borich.agydroid.mcp.TransportMcpServer
import dev.borich.agydroid.mcp.TransportState
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Empirical Adversarial Test Suite for Milestone 3 (Hybrid Model Context Protocol Transports).
 * Targets: StdioRootMcpTransport and SseMcpTransport
 *
 * Requirements:
 * 1. Stdio process timeout watchdog (unresponsive process times out after requestTimeoutMs).
 * 2. Stdio process sudden termination / SIGKILL recovery (pending requests completed exceptionally).
 * 3. Stdio malformed JSON-RPC lines on stdout (gracefully ignored without crashing reader).
 * 4. Concurrent multiplexed requests across the same Stdio transport (concurrent CompletableDeferred mapping).
 * 5. SSE endpoint discovery timeout (timing out if no endpoint event received).
 * 6. SSE message parsing error recovery.
 * 7. Transport close idempotency (calling close multiple times is safe).
 * 8. Additional edge cases: in-flight request cancellation on close, SSE HTTP error statuses, TransportMcpServer lifecycle.
 */
class McpTransportAdversarialTest {

    private val gson = Gson()
    private val cleanupActions = CopyOnWriteArrayList<() -> Unit>()

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<Throwable>()) } returns 0
        every { android.util.Log.w(any(), any<String>(), any()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0
    }

    @After
    fun tearDown() {
        cleanupActions.reversed().forEach { action ->
            try {
                action.invoke()
            } catch (_: Exception) {}
        }
        cleanupActions.clear()
        Thread.sleep(50)
        unmockkAll()
    }

    // -------------------------------------------------------------------------
    // 1. Stdio Process Timeout Watchdog
    // -------------------------------------------------------------------------
    @Test
    fun testStdioProcessTimeoutWatchdogTriggeredForUnresponsiveProcess() = runBlocking {
        // Spawn a process that ignores stdin and never responds
        val transport = StdioRootMcpTransport(
            serverName = "unresponsive-stdio",
            command = "sh",
            args = listOf("-c", "while true; do read line; done"),
            useRoot = false,
            requestTimeoutMs = 300L
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue("Transport must be connected after start()", transport.isConnected)
        assertEquals(TransportState.CONNECTED, transport.state.value)

        val startTime = System.currentTimeMillis()
        try {
            transport.sendRequest("test/unresponsive_method", JsonObject())
            fail("Expected McpTimeoutException was not thrown")
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - startTime
            assertTrue("Expected McpTimeoutException but got ${e::class.java.simpleName}: ${e.message}", e is McpTimeoutException)
            assertTrue("Exception message should report timeout: ${e.message}", e.message!!.contains("timed out after 300ms"))
            assertTrue("Elapsed time should be >= 250ms but was ${elapsed}ms", elapsed >= 250L)
        }

        // Transport should still be connected (timeout affects request, does not kill transport)
        assertTrue("Transport should remain CONNECTED after request timeout", transport.isConnected)
        assertEquals(TransportState.CONNECTED, transport.state.value)

        transport.close()
        assertEquals(TransportState.CLOSED, transport.state.value)
    }

    // -------------------------------------------------------------------------
    // 2. Stdio Process Sudden Termination / SIGKILL Recovery
    // -------------------------------------------------------------------------
    @Test
    fun testStdioProcessSuddenExitCompletesPendingRequestExceptionally() = runBlocking {
        // Python process terminates abruptly upon reading first request line with exit code 137 (SIGKILL simulation)
        val pythonScript = """
            import sys, os
            sys.stdin.readline()
            os._exit(137)
        """.trimIndent()

        val transport = StdioRootMcpTransport(
            serverName = "sigkill-stdio",
            command = "python3",
            args = listOf("-u", "-c", pythonScript),
            useRoot = false,
            requestTimeoutMs = 5000L
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        try {
            transport.sendRequest("test/fatal_method", JsonObject())
            fail("Expected McpTransportException due to sudden process exit")
        } catch (e: Exception) {
            assertTrue("Expected McpTransportException, got ${e::class.java.simpleName}: ${e.message}", e is McpTransportException)
            assertTrue("Message should report process termination: ${e.message}", e.message!!.contains("terminated"))
            assertTrue("Message should report exitCode: ${e.message}", e.message!!.contains("exitCode="))
        }

        assertEquals("State must transition to DISCONNECTED upon process exit", TransportState.DISCONNECTED, transport.state.value)
        assertFalse(transport.isConnected)
    }

    @Test
    fun testStdioMultipleConcurrentPendingRequestsFailOnSuddenTermination() = runBlocking {
        // Python process reads 3 lines from stdin, then abruptly terminates with exit code 9
        val pythonScript = """
            import sys, os
            for _ in range(3):
                sys.stdin.readline()
            os._exit(9)
        """.trimIndent()

        val transport = StdioRootMcpTransport(
            serverName = "multi-kill-stdio",
            command = "python3",
            args = listOf("-u", "-c", pythonScript),
            useRoot = false,
            requestTimeoutMs = 5000L
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        // Launch 3 requests concurrently
        val deferredList = (1..3).map { i ->
            async(Dispatchers.IO) {
                try {
                    transport.sendRequest("batch_method_$i", JsonObject().apply { addProperty("call", i) })
                    null
                } catch (e: Throwable) {
                    e
                }
            }
        }

        val errors = deferredList.awaitAll()
        assertEquals(3, errors.size)
        errors.forEach { err ->
            assertNotNull("All pending requests must complete exceptionally", err)
            assertTrue("Error should be McpTransportException: ${err?.message}", err is McpTransportException)
            assertTrue("Error should mention process termination: ${err?.message}", err!!.message!!.contains("terminated"))
        }

        assertEquals(TransportState.DISCONNECTED, transport.state.value)
    }

    // -------------------------------------------------------------------------
    // 3. Stdio Malformed JSON-RPC Lines Gracefully Ignored Without Crashing
    // -------------------------------------------------------------------------
    @Test
    fun testStdioMalformedJsonRpcLinesGracefullyIgnoredWithoutCrashingReader() = runBlocking {
        // Python MCP server emitting malformed noise, logs, invalid JSON before and after valid JSON-RPC
        val pythonScript = """
            import sys, json

            # 1. Emit malformed banner noise
            sys.stdout.write("--- MCP Server Booting ---\n")
            sys.stdout.write("DEBUG: [Init] logger ready\n")
            sys.stdout.write("{invalid json without closing bracket\n")
            sys.stdout.write("42\n")
            sys.stdout.write("\n")
            sys.stdout.flush()

            # 2. Process incoming requests
            while True:
                line = sys.stdin.readline()
                if not line: break
                try:
                    req = json.loads(line)
                    req_id = req.get("id")
                    
                    # Emit noise between requests
                    sys.stdout.write("WARN: Unstructured stderr-like text on stdout\n")
                    sys.stdout.write("{\"not_jsonrpc\": true}\n")
                    
                    # Emit valid JSON-RPC notification
                    notif = {"jsonrpc": "2.0", "method": "test/progress", "params": {"step": req_id}}
                    sys.stdout.write(json.dumps(notif) + "\n")
                    
                    # Emit valid JSON-RPC response
                    resp = {
                        "jsonrpc": "2.0",
                        "id": req_id,
                        "result": {
                            "content": [{"type": "text", "text": "Result for " + str(req_id)}],
                            "isError": False
                        }
                    }
                    sys.stdout.write(json.dumps(resp) + "\n")
                    
                    # Emit trailing noise
                    sys.stdout.write("CORRUPTED_TRAILER_12345\n")
                    sys.stdout.flush()
                except Exception as ex:
                    sys.stdout.write("ERR: " + str(ex) + "\n")
                    sys.stdout.flush()
        """.trimIndent()

        val transport = StdioRootMcpTransport(
            serverName = "malformed-tolerant-stdio",
            command = "python3",
            args = listOf("-u", "-c", pythonScript),
            useRoot = false,
            requestTimeoutMs = 5000L
        )
        cleanupActions.add { transport.close() }

        val receivedNotifications = CopyOnWriteArrayList<JsonRpcNotification>()
        val notifJob = launch(Dispatchers.Default) {
            transport.notifications.collect { notif ->
                receivedNotifications.add(notif)
            }
        }

        transport.start()
        assertTrue(transport.isConnected)

        // Send 3 sequential requests through the noisy transport
        for (i in 1..3) {
            val response = transport.sendRequest("do_work_$i", JsonObject().apply { addProperty("reqNum", i) })
            assertTrue("Response $i must be successful: ${response.error?.message}", response.isSuccess)
            assertNotNull(response.result)

            val toolResult = gson.fromJson(response.result, McpToolResult::class.java)
            assertEquals("Result for $i", toolResult.textOutput)
            assertFalse(toolResult.isError)
        }

        // Give notifications time to propagate
        delay(150)
        notifJob.cancel()

        // Verify notifications were delivered despite malformed lines surrounding them
        assertTrue("Notifications should have been received (found ${receivedNotifications.size})", receivedNotifications.size >= 1)
        val firstNotif = receivedNotifications.firstOrNull { it.method == "test/progress" }
        assertNotNull("Should receive test/progress notification", firstNotif)

        // Reader coroutine must still be alive and transport connected
        assertTrue("Transport must remain CONNECTED", transport.isConnected)
        assertEquals(TransportState.CONNECTED, transport.state.value)

        transport.close()
    }

    // -------------------------------------------------------------------------
    // 4. Concurrent Multiplexed Requests Across Same Stdio Transport
    // -------------------------------------------------------------------------
    @Test
    fun testStdioConcurrentMultiplexedRequestsWithOutOfOrderResponses() = runBlocking {
        // Python server reads 20 requests and replies in reverse/out-of-order sequence
        val pythonScript = """
            import sys, json, time

            requests = []
            for _ in range(20):
                line = sys.stdin.readline()
                if not line: break
                requests.append(json.loads(line))

            # Send responses in reverse order to rigorously verify CompletableDeferred mapping
            for req in reversed(requests):
                req_id = req.get("id")
                req_tag = req.get("params", {}).get("tag", "")
                resp = {
                    "jsonrpc": "2.0",
                    "id": req_id,
                    "result": {
                        "echo_id": str(req_id),
                        "echo_tag": req_tag
                    }
                }
                sys.stdout.write(json.dumps(resp) + "\n")
                sys.stdout.flush()
                time.sleep(0.01)

            # Keep process alive until test completes
            while True:
                line = sys.stdin.readline()
                if not line: break
        """.trimIndent()

        val transport = StdioRootMcpTransport(
            serverName = "concurrent-stdio",
            command = "python3",
            args = listOf("-u", "-c", pythonScript),
            useRoot = false,
            requestTimeoutMs = 10000L
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        val concurrencyCount = 20
        val results = withContext(Dispatchers.Default) {
            (1..concurrencyCount).map { i ->
                async {
                    val tag = "tag_$i"
                    val resp = transport.sendRequest(
                        method = "echo_method",
                        params = JsonObject().apply { addProperty("tag", tag) }
                    )
                    Pair(tag, resp)
                }
            }.awaitAll()
        }

        assertEquals(concurrencyCount, results.size)
        results.forEach { (expectedTag, response) ->
            assertTrue("Request with tag $expectedTag must be successful", response.isSuccess)
            assertNotNull(response.result)

            val resultObj = response.result!!.asJsonObject
            val returnedTag = resultObj.get("echo_tag").asString
            val returnedId = resultObj.get("echo_id").asString

            assertEquals("Response tag must match caller tag exactly (no cross-talk)", expectedTag, returnedTag)
            assertEquals("Response ID must match returned echo ID", response.id, returnedId)
        }

        transport.close()
    }

    // -------------------------------------------------------------------------
    // 5. SSE Endpoint Discovery Timeout
    // -------------------------------------------------------------------------
    @Test
    fun testSseEndpointDiscoveryTimeoutWhenNoEndpointEventSent() = runBlocking {
        // Local server accepts SSE connection but never emits 'endpoint' event
        val sseServer = TestSseServer(emitEndpoint = false)
        cleanupActions.add { sseServer.close() }

        val transport = SseMcpTransport(
            serverName = "timeout-sse",
            sseUrl = sseServer.sseUrl,
            connectTimeoutMs = 300L
        )
        cleanupActions.add { transport.close() }

        try {
            transport.start()
            fail("Expected McpTimeoutException waiting for endpoint event")
        } catch (e: Exception) {
            assertTrue("Expected McpTimeoutException, got ${e::class.java.simpleName}: ${e.message}", e is McpTimeoutException)
            assertTrue("Message must mention endpoint timeout: ${e.message}", e.message!!.contains("Timed out waiting for SSE endpoint event"))
        }

        assertEquals("State must be CLOSED after failed start()", TransportState.CLOSED, transport.state.value)
        assertFalse(transport.isConnected)
    }

    // -------------------------------------------------------------------------
    // 6. SSE Message Parsing Error Recovery
    // -------------------------------------------------------------------------
    @Test
    fun testSseMessageParsingErrorRecoveryAndStreamResponse() = runBlocking {
        // SSE server that responds to POST with 202 Accepted and delivers response over SSE stream
        val sseServer = TestSseServer(
            emitEndpoint = true,
            sendResponseViaSse = true
        )
        cleanupActions.add { sseServer.close() }

        val transport = SseMcpTransport(
            serverName = "resilient-sse",
            sseUrl = sseServer.sseUrl,
            connectTimeoutMs = 5000L,
            requestTimeoutMs = 5000L
        )
        cleanupActions.add { transport.close() }

        val receivedNotifications = CopyOnWriteArrayList<JsonRpcNotification>()
        val notifJob = launch(Dispatchers.Default) {
            transport.notifications.collect { notif ->
                receivedNotifications.add(notif)
            }
        }

        transport.start()
        assertTrue(transport.isConnected)
        assertEquals(TransportState.CONNECTED, transport.state.value)

        // Inject malformed and non-JSON SSE events into the stream
        sseServer.sendRawSse("event: message\ndata: {unclosed broken json\n\n")
        sseServer.sendRawSse("event: message\ndata: 123456\n\n")
        sseServer.sendRawSse("event: message\ndata: \"just a plain string\"\n\n")
        sseServer.sendRawSse("event: unknown_event_type\ndata: some data\n\n")
        sseServer.sendRawSse("event: message\ndata: \n\n")

        // Now perform a valid request which triggers a valid SSE event response
        val response = transport.sendRequest(
            method = "calculate",
            params = JsonObject().apply { addProperty("a", 10); addProperty("b", 20) }
        )

        assertTrue(response.isSuccess)
        assertNotNull(response.result)
        val status = response.result!!.asJsonObject.get("status").asString
        assertEquals("sse_stream_ok", status)

        // Send a valid notification over SSE stream after noise
        sseServer.sendRawSse("event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"sse/telemetry\",\"params\":{\"cpu\":45}}\n\n")

        delay(150)
        notifJob.cancel()

        val telemetryNotif = receivedNotifications.firstOrNull { it.method == "sse/telemetry" }
        assertNotNull("Should receive sse/telemetry notification through stream", telemetryNotif)
        assertEquals(45, telemetryNotif?.params?.asJsonObject?.get("cpu")?.asInt)

        assertTrue(transport.isConnected)
        transport.close()
    }

    // -------------------------------------------------------------------------
    // 7. Transport Close Idempotency (Stdio & SSE)
    // -------------------------------------------------------------------------
    @Test
    fun testStdioTransportCloseIdempotency() = runBlocking {
        val transport = StdioRootMcpTransport(
            serverName = "idempotent-stdio",
            command = "sh",
            args = listOf("-c", "while true; do read line; done"),
            useRoot = false
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        // First close
        transport.close()
        assertEquals(TransportState.CLOSED, transport.state.value)
        assertFalse(transport.isConnected)

        // Second close should be a no-op
        transport.close()
        assertEquals(TransportState.CLOSED, transport.state.value)

        // Concurrent close calls should execute safely without deadlock or exception
        val closeJobs = (1..10).map {
            async(Dispatchers.Default) {
                transport.close()
            }
        }
        closeJobs.awaitAll()
        assertEquals(TransportState.CLOSED, transport.state.value)

        // Subsequent requests should throw IllegalStateException
        try {
            transport.sendRequest("testAfterClose", JsonObject())
            fail("Expected IllegalStateException on closed transport")
        } catch (e: IllegalStateException) {
            assertTrue("Message indicates transport is not connected: ${e.message}", e.message!!.contains("not connected"))
        }

        // Subsequent notifications should throw IllegalStateException
        try {
            transport.sendNotification("notifyAfterClose", JsonObject())
            fail("Expected IllegalStateException on closed transport")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not connected"))
        }
    }

    @Test
    fun testSseTransportCloseIdempotency() = runBlocking {
        val sseServer = TestSseServer(emitEndpoint = true)
        cleanupActions.add { sseServer.close() }

        val transport = SseMcpTransport(
            serverName = "idempotent-sse",
            sseUrl = sseServer.sseUrl
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        // First close
        transport.close()
        assertEquals(TransportState.CLOSED, transport.state.value)
        assertFalse(transport.isConnected)

        // Second close
        transport.close()
        assertEquals(TransportState.CLOSED, transport.state.value)

        // Concurrent closes
        val closeJobs = (1..10).map {
            async(Dispatchers.Default) {
                transport.close()
            }
        }
        closeJobs.awaitAll()
        assertEquals(TransportState.CLOSED, transport.state.value)

        try {
            transport.sendRequest("testAfterClose", JsonObject())
            fail("Expected IllegalStateException on closed SSE transport")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not connected"))
        }
    }

    // -------------------------------------------------------------------------
    // 8. In-Flight Requests Completed Exceptionally on Explicit Close
    // -------------------------------------------------------------------------
    @Test
    fun testStdioInFlightRequestsCompletedExceptionallyWhenTransportClosed() = runBlocking {
        val transport = StdioRootMcpTransport(
            serverName = "slow-stdio",
            command = "sh",
            args = listOf("-c", "read line; sleep 10"),
            useRoot = false,
            requestTimeoutMs = 10000L
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        val inFlightRequest = async(Dispatchers.IO) {
            try {
                transport.sendRequest("slowMethod", JsonObject())
                null
            } catch (e: Throwable) {
                e
            }
        }

        // Allow request to be sent and recorded in pendingRequests
        delay(60)

        // Close transport while request is actively awaiting response
        transport.close()

        val error = inFlightRequest.await()
        assertNotNull("In-flight request must be aborted", error)
        assertTrue("Error must be McpTransportClosedException: ${error?.javaClass?.simpleName}", error is McpTransportClosedException)
        assertEquals("Transport closed", error?.message)
    }

    // -------------------------------------------------------------------------
    // 9. SSE HTTP POST Error Handling (404, 500)
    // -------------------------------------------------------------------------
    @Test
    fun testSseHttpPostErrorResponseThrowsMcpRpcException() = runBlocking {
        val sseServer = TestSseServer(
            emitEndpoint = true,
            postStatusCode = 500
        )
        cleanupActions.add { sseServer.close() }

        val transport = SseMcpTransport(
            serverName = "error-sse",
            sseUrl = sseServer.sseUrl
        )
        cleanupActions.add { transport.close() }

        transport.start()
        assertTrue(transport.isConnected)

        try {
            transport.sendRequest("failingPostMethod", JsonObject())
            fail("Expected McpRpcException for HTTP 500")
        } catch (e: Exception) {
            assertTrue("Expected McpRpcException, got ${e::class.java.simpleName}: ${e.message}", e is McpRpcException)
            val rpcEx = e as McpRpcException
            assertEquals(500, rpcEx.code)
            assertTrue(rpcEx.message!!.contains("500"))
        }

        transport.close()
    }

    // -------------------------------------------------------------------------
    // 10. TransportMcpServer Full Lifecycle with Stdio Transport
    // -------------------------------------------------------------------------
    @Test
    fun testTransportMcpServerFullLifecycleWithStdio() = runBlocking {
        // Python MCP server handling initialize, tools/list, and tools/call
        val pythonScript = """
            import sys, json

            while True:
                line = sys.stdin.readline()
                if not line: break
                try:
                    req = json.loads(line)
                    req_id = req.get("id")
                    method = req.get("method")
                    
                    if method == "initialize":
                        resp = {
                            "jsonrpc": "2.0",
                            "id": req_id,
                            "result": {
                                "protocolVersion": "2024-11-05",
                                "serverInfo": {"name": "test-py-mcp", "version": "1.0.0"},
                                "capabilities": {"tools": {}}
                            }
                        }
                    elif method == "notifications/initialized":
                        continue
                    elif method == "tools/list":
                        resp = {
                            "jsonrpc": "2.0",
                            "id": req_id,
                            "result": {
                                "tools": [
                                    {
                                        "name": "multiply",
                                        "description": "Multiply two numbers",
                                        "inputSchema": {
                                            "type": "object",
                                            "properties": {
                                                "a": {"type": "number"},
                                                "b": {"type": "number"}
                                            },
                                            "required": ["a", "b"]
                                        }
                                    }
                                ]
                            }
                        }
                    elif method == "tools/call":
                        params = req.get("params", {})
                        args = params.get("arguments", {})
                        a = args.get("a", 0)
                        b = args.get("b", 0)
                        product = a * b
                        resp = {
                            "jsonrpc": "2.0",
                            "id": req_id,
                            "result": {
                                "content": [{"type": "text", "text": str(product)}],
                                "isError": False
                            }
                        }
                    else:
                        resp = {
                            "jsonrpc": "2.0",
                            "id": req_id,
                            "error": {"code": -32601, "message": "Method not found"}
                        }
                    
                    sys.stdout.write(json.dumps(resp) + "\n")
                    sys.stdout.flush()
                except Exception as ex:
                    pass
        """.trimIndent()

        val transport = StdioRootMcpTransport(
            serverName = "mcp-server-stdio",
            command = "python3",
            args = listOf("-u", "-c", pythonScript),
            useRoot = false,
            requestTimeoutMs = 5000L
        )
        cleanupActions.add { transport.close() }

        val server = TransportMcpServer(
            serverId = "py_math",
            transport = transport,
            gson = gson
        )

        // 1. List tools (triggers initialize handshake automatically)
        val tools = server.listTools()
        assertEquals(1, tools.size)
        assertEquals("multiply", tools[0].name)
        assertEquals("Multiply two numbers", tools[0].description)

        // 2. Call tool
        val callArgs = JsonObject().apply {
            addProperty("a", 6)
            addProperty("b", 7)
        }
        val result = server.callTool("multiply", callArgs)
        assertFalse(result.isError)
        assertEquals("42", result.textOutput)

        // 3. Close server (closes underlying transport)
        server.close()
        assertEquals(TransportState.CLOSED, transport.state.value)
    }

    // -------------------------------------------------------------------------
    // Helper Test SSE Server using standard ServerSocket
    // -------------------------------------------------------------------------
    private class TestSseServer(
        val emitEndpoint: Boolean = true,
        val postStatusCode: Int = 200,
        val postResponseBody: String? = null,
        val sendResponseViaSse: Boolean = false
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0)
        val port: Int = serverSocket.localPort
        val sseUrl: String = "http://127.0.0.1:$port/sse"
        val postUrl: String = "http://127.0.0.1:$port/message"

        @Volatile
        private var sseOut: OutputStream? = null
        val postRequestsReceived = CopyOnWriteArrayList<String>()
        @Volatile
        private var isRunning = true
        private val threadPool = Executors.newCachedThreadPool()

        init {
            threadPool.submit {
                try {
                    while (isRunning && !serverSocket.isClosed) {
                        val socket = serverSocket.accept()
                        threadPool.submit { handleConnection(socket) }
                    }
                } catch (_: Exception) {}
            }
        }

        private fun handleConnection(socket: Socket) {
            try {
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))

                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                val method = parts[0]
                val path = if (parts.size > 1) parts[1] else "/"

                var contentLength = 0
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                    if (header.lowercase().startsWith("content-length:")) {
                        contentLength = header.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }

                if (method == "GET" && path == "/sse") {
                    val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n"
                    output.write(headers.toByteArray(Charsets.UTF_8))
                    output.flush()
                    sseOut = output

                    if (emitEndpoint) {
                        val endpointEvent = "event: endpoint\ndata: $postUrl\n\n"
                        output.write(endpointEvent.toByteArray(Charsets.UTF_8))
                        output.flush()
                    }

                    while (isRunning && !socket.isClosed) {
                        val b = input.read()
                        if (b == -1) break
                    }
                } else if (method == "POST") {
                    val bodyChars = CharArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val read = reader.read(bodyChars, readTotal, contentLength - readTotal)
                        if (read == -1) break
                        readTotal += read
                    }
                    val body = String(bodyChars, 0, readTotal)
                    postRequestsReceived.add(body)

                    if (postStatusCode != 200) {
                        val resp = "HTTP/1.1 $postStatusCode Error\r\nContent-Length: 0\r\n\r\n"
                        output.write(resp.toByteArray(Charsets.UTF_8))
                        output.flush()
                        socket.close()
                        return
                    }

                    if (sendResponseViaSse) {
                        val accepted = "HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n"
                        output.write(accepted.toByteArray(Charsets.UTF_8))
                        output.flush()
                        socket.close()

                        try {
                            val reqObj = JsonParser.parseString(body).asJsonObject
                            val reqId = reqObj.get("id").asString
                            val sseEvent = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"$reqId\",\"result\":{\"status\":\"sse_stream_ok\"}}\n\n"
                            sendRawSse(sseEvent)
                        } catch (_: Exception) {}
                    } else {
                        val respBody = postResponseBody ?: "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"result\":{\"status\":\"http_post_ok\"}}"
                        val respBytes = respBody.toByteArray(Charsets.UTF_8)
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respBytes.size}\r\n\r\n$respBody"
                        output.write(resp.toByteArray(Charsets.UTF_8))
                        output.flush()
                        socket.close()
                    }
                } else {
                    val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n"
                    output.write(notFound.toByteArray(Charsets.UTF_8))
                    output.flush()
                    socket.close()
                }
            } catch (_: Exception) {
                try { socket.close() } catch (_: Exception) {}
            }
        }

        fun sendRawSse(data: String) {
            val out = sseOut ?: return
            synchronized(out) {
                try {
                    out.write(data.toByteArray(Charsets.UTF_8))
                    out.flush()
                } catch (_: Exception) {}
            }
        }

        override fun close() {
            isRunning = false
            try { sseOut?.close() } catch (_: Exception) {}
            try { serverSocket.close() } catch (_: Exception) {}
            threadPool.shutdownNow()
        }
    }
}
