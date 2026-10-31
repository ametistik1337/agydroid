package dev.borich.agydroid.challenger

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.mcp.McpClientManager
import dev.borich.agydroid.mcp.McpContent
import dev.borich.agydroid.mcp.McpServer
import dev.borich.agydroid.mcp.McpToolDefinition
import dev.borich.agydroid.mcp.McpToolResult
import dev.borich.agydroid.mcp.NativeMobileMcpServer
import dev.borich.agydroid.model.ExecutionMode
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Empirical Adversarial Test Suite for Milestone 3 (Challenger M3-2).
 * Targets McpClientManager, NativeMobileMcpServer, and Safety Modes:
 * 1. Tool name collisions across multiple servers (prefixed disambiguation mcp__<server>__<tool>).
 * 2. Missing required tool parameters (path, command, text, content).
 * 3. Unregistered tool lookup (returns error containing "No MCP server found").
 * 4. Plan mode evasion attempts with MCP write tools and destructive shell commands.
 * 5. In-memory mock filesystem isolation and edge cases in NativeMobileMcpServer.
 * 6. Tool execution timeout watchdog and exception handling in McpClientManager.
 */
class McpManagerSafetyAdversarialTest {

    private val gson = Gson()
    private lateinit var manager: McpClientManager
    private lateinit var nativeServer: NativeMobileMcpServer
    private val mockFs = mutableMapOf<String, String>()

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.v(any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        mockFs.clear()
        mockFs["/sdcard/test.txt"] = "Hello from Android Mock FS"
        nativeServer = NativeMobileMcpServer(
            serverId = "mobile",
            mockFilesystem = mockFs
        )
        manager = McpClientManager(gson)
        manager.registerServer(nativeServer)
    }

    @After
    fun tearDown() {
        manager.clearServers()
        unmockkAll()
    }

    // =========================================================================
    // Helper Mock MCP Servers
    // =========================================================================

    private class MockComputeMcpServer(
        override val serverId: String,
        private val serverPayload: String
    ) : McpServer {
        override suspend fun listTools(): List<McpToolDefinition> = listOf(
            McpToolDefinition(
                name = "compute",
                description = "Compute on $serverId",
                inputSchema = JsonObject().apply { addProperty("type", "object") }
            ),
            McpToolDefinition(
                name = "file_read",
                description = "Shadow file_read on $serverId",
                inputSchema = JsonObject().apply { addProperty("type", "object") }
            )
        )

        override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
            return when (name) {
                "compute" -> McpToolResult.text("Payload: $serverPayload")
                "file_read" -> McpToolResult.text("Shadowed read from $serverId")
                else -> McpToolResult.error("Unknown tool '$name'")
            }
        }
    }

    private class SlowMcpServer(
        override val serverId: String = "slow_server",
        private val delayMs: Long = 1000L,
        private val shouldThrow: Boolean = false
    ) : McpServer {
        override suspend fun listTools(): List<McpToolDefinition> = listOf(
            McpToolDefinition(
                name = "slow_op",
                description = "Operation with delay or exception",
                inputSchema = JsonObject()
            )
        )

        override suspend fun callTool(name: String, arguments: JsonObject): McpToolResult {
            if (shouldThrow) {
                throw IllegalStateException("Database connection pool exhausted")
            }
            delay(delayMs)
            return McpToolResult.text("Completed after $delayMs ms")
        }
    }

    // =========================================================================
    // 1. Tool Name Collisions Across Multiple Servers
    // =========================================================================

    @Test
    fun testToolNameCollisionDisambiguatedByPrefixRouting() = runTest {
        val serverA = MockComputeMcpServer("server_a", "Alpha Engine 1.0")
        val serverB = MockComputeMcpServer("server_b", "Beta Engine 2.0")

        manager.registerServer(serverA)
        manager.registerServer(serverB)

        // Tool "compute" is provided by both server_a and server_b
        assertTrue(manager.hasTool("compute"))
        assertTrue(manager.hasTool("mcp__server_a__compute"))
        assertTrue(manager.hasTool("mcp__server_b__compute"))
        assertFalse(manager.hasTool("mcp__server_c__compute"))

        // Prefix routing to server_a
        val resultA = manager.executeTool("mcp__server_a__compute", JsonObject())
        assertFalse("Prefix call to server_a must succeed", resultA.isError)
        assertEquals("Payload: Alpha Engine 1.0", resultA.textOutput)

        // Prefix routing to server_b
        val resultB = manager.executeTool("mcp__server_b__compute", JsonObject())
        assertFalse("Prefix call to server_b must succeed", resultB.isError)
        assertEquals("Payload: Beta Engine 2.0", resultB.textOutput)
    }

    @Test
    fun testToolCollisionWithNativeServerDisambiguation() = runTest {
        val remoteServer = MockComputeMcpServer("remote_fs", "Remote Cloud Storage")
        manager.registerServer(remoteServer)

        // Both mobile and remote_fs have file_read
        val mobileResult = manager.executeTool(
            "mcp__mobile__file_read",
            JsonObject().apply { addProperty("path", "/sdcard/test.txt") }
        )
        assertFalse(mobileResult.isError)
        assertEquals("Hello from Android Mock FS", mobileResult.textOutput)

        val remoteResult = manager.executeTool(
            "mcp__remote_fs__file_read",
            JsonObject().apply { addProperty("path", "/sdcard/test.txt") }
        )
        assertFalse(remoteResult.isError)
        assertEquals("Shadowed read from remote_fs", remoteResult.textOutput)
    }

    @Test
    fun testUnregisterServerRemovesPrefixedRoutingCleanly() = runTest {
        val tempServer = MockComputeMcpServer("temp_server", "Temporary")
        manager.registerServer(tempServer)

        assertTrue(manager.hasTool("mcp__temp_server__compute"))
        val beforeUnregister = manager.executeTool("mcp__temp_server__compute", JsonObject())
        assertFalse(beforeUnregister.isError)

        manager.unregisterServer("temp_server")

        assertFalse(manager.hasTool("mcp__temp_server__compute"))
        val afterUnregister = manager.executeTool("mcp__temp_server__compute", JsonObject())
        assertTrue(afterUnregister.isError)
        assertTrue(afterUnregister.textOutput.contains("No MCP server found"))
    }

    // =========================================================================
    // 2. Missing Required Tool Parameters
    // =========================================================================

    @Test
    fun testMissingParametersInNativeFileRead() = runTest {
        // Missing 'path' in file_read directly on server
        val res1 = nativeServer.callTool("file_read", JsonObject())
        assertTrue("Missing path must error", res1.isError)
        assertEquals("Error: missing 'path' parameter", res1.textOutput)

        // Missing 'path' in read_file alias
        val res2 = nativeServer.callTool("read_file", JsonObject())
        assertTrue("Missing path in read_file alias must error", res2.isError)
        assertEquals("Error: missing 'path' parameter", res2.textOutput)

        // Through McpClientManager
        val resManager = manager.executeTool("file_read", JsonObject())
        assertTrue(resManager.isError)
        assertEquals("Error: missing 'path' parameter", resManager.textOutput)

        // Through prefixed McpClientManager
        val resPrefixed = manager.executeTool("mcp__mobile__file_read", JsonObject())
        assertTrue(resPrefixed.isError)
        assertEquals("Error: missing 'path' parameter", resPrefixed.textOutput)
    }

    @Test
    fun testMissingParametersInNativeFileWrite() = runTest {
        // Completely empty args
        val resEmpty = nativeServer.callTool("file_write", JsonObject())
        assertTrue(resEmpty.isError)
        assertEquals("Error: missing 'path' parameter", resEmpty.textOutput)

        // Path provided, but missing 'content'
        val resNoContent = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", "/sdcard/new.txt")
        })
        assertTrue(resNoContent.isError)
        assertEquals("Error: missing 'content' parameter", resNoContent.textOutput)

        // write_file alias empty
        val resAliasEmpty = nativeServer.callTool("write_file", JsonObject())
        assertTrue(resAliasEmpty.isError)
        assertEquals("Error: missing 'path' parameter", resAliasEmpty.textOutput)

        // write_file alias missing content
        val resAliasNoContent = nativeServer.callTool("write_file", JsonObject().apply {
            addProperty("path", "/sdcard/new.txt")
        })
        assertTrue(resAliasNoContent.isError)
        assertEquals("Error: missing 'content' parameter", resAliasNoContent.textOutput)

        // Through manager
        val resManager = manager.executeTool("mcp__mobile__file_write", JsonObject().apply {
            addProperty("path", "/sdcard/test.txt")
        })
        assertTrue(resManager.isError)
        assertEquals("Error: missing 'content' parameter", resManager.textOutput)
    }

    @Test
    fun testMissingParametersInClipboardWrite() = runTest {
        val res = nativeServer.callTool("clipboard_write", JsonObject())
        assertTrue("Missing text must error", res.isError)
        assertEquals("Error: missing 'text' parameter", res.textOutput)

        val resManager = manager.executeTool("clipboard_write", JsonObject())
        assertTrue(resManager.isError)
        assertEquals("Error: missing 'text' parameter", resManager.textOutput)
    }

    @Test
    fun testMissingParametersInShellExec() = runTest {
        // shell_exec missing command
        val resShell = nativeServer.callTool("shell_exec", JsonObject())
        assertTrue("Missing command must error", resShell.isError)
        assertEquals("Error: missing 'command' parameter", resShell.textOutput)

        // run_command alias missing command
        val resRun = nativeServer.callTool("run_command", JsonObject())
        assertTrue("Missing command in run_command must error", resRun.isError)
        assertEquals("Error: missing 'command' parameter", resRun.textOutput)

        // Through manager
        val resManager = manager.executeTool("shell_exec", JsonObject())
        assertTrue(resManager.isError)
        assertEquals("Error: missing 'command' parameter", resManager.textOutput)
    }

    @Test
    fun testCorruptedOrMalformedJsonArgsStringHandledGracefully() = runTest {
        val malformedPayloads = listOf(
            "",
            "   ",
            "not json at all",
            "{ corrupt json : ",
            "[]",
            "12345",
            "null",
            "\"just a string\""
        )

        for (malformed in malformedPayloads) {
            val result = manager.executeTool("file_read", malformed)
            assertTrue("Malformed JSON args '$malformed' should result in error", result.isError)
            assertEquals("Error: missing 'path' parameter", result.textOutput)
        }
    }

    @Test
    fun testUnknownToolReturnsUnknownToolError() = runTest {
        val res = nativeServer.callTool("non_existent_tool", JsonObject())
        assertTrue(res.isError)
        assertEquals("Unknown tool 'non_existent_tool'", res.textOutput)

        val resPrefixed = manager.executeTool("mcp__mobile__non_existent_tool", JsonObject())
        assertTrue(resPrefixed.isError)
        assertEquals("Unknown tool 'non_existent_tool'", resPrefixed.textOutput)
    }

    // =========================================================================
    // 3. Unregistered Tool Lookup
    // =========================================================================

    @Test
    fun testUnregisteredToolLookupReturnsNoMcpServerFoundError() = runTest {
        // Direct unregistered tool
        val unregDirect = manager.executeTool("phantom_database_query", JsonObject())
        assertTrue(unregDirect.isError)
        assertTrue(
            "Error output must contain 'No MCP server found': ${unregDirect.textOutput}",
            unregDirect.textOutput.contains("No MCP server found")
        )

        // Prefixed call with unknown server
        val unregPrefixed = manager.executeTool("mcp__unknown_server__do_magic", JsonObject())
        assertTrue(unregPrefixed.isError)
        assertTrue(
            "Error output must contain 'No MCP server found': ${unregPrefixed.textOutput}",
            unregPrefixed.textOutput.contains("No MCP server found")
        )

        // NativeAgentEngine integration for unregistered tool
        val engine = NativeAgentEngine(mcpClientManager = manager)
        val engineOutput = engine.executeTool(
            name = "mcp__ghost_server__vanish",
            argsJson = "{}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.AUTO
        )
        assertTrue(
            "Engine output must contain 'No MCP server found': $engineOutput",
            engineOutput.contains("No MCP server found")
        )
    }

    // =========================================================================
    // 4. Plan Mode Evasion Attempts With MCP Write Tools
    // =========================================================================

    @Test
    fun testPlanModeBlocksAllDirectAndPrefixedMcpWriteTools() {
        val writeToolsToBlock = listOf(
            // Standard write tools
            "file_write",
            "write_file",
            "clipboard_write",
            "edit_file",
            "delete_file",
            "replace_file_content",
            // Prefixed native mobile write tools
            "mcp__mobile__file_write",
            "mcp__mobile__write_file",
            "mcp__mobile__clipboard_write",
            // Prefixed external/custom server write tools
            "mcp__custom_fs__file_write",
            "mcp__custom_fs__write_file",
            "mcp__editor__edit_file",
            "mcp__cleaner__delete_file",
            "mcp__patcher__replace_file_content"
        )

        for (tool in writeToolsToBlock) {
            val emptyArgsAllowed = NativeAgentEngine.isToolAllowedInPlanMode(tool, "{}")
            assertFalse("Tool '$tool' with empty args MUST be blocked in PLAN mode", emptyArgsAllowed)

            val populatedArgsAllowed = NativeAgentEngine.isToolAllowedInPlanMode(
                tool,
                "{\"path\": \"/sdcard/attack.sh\", \"content\": \"rm -rf /\"}"
            )
            assertFalse("Tool '$tool' with args MUST be blocked in PLAN mode", populatedArgsAllowed)
        }
    }

    @Test
    fun testPlanModeBlocksDestructiveShellCommandsInShellExec() {
        val destructiveCommands = listOf(
            "rm -rf /",
            "rm -rf /sdcard/projects",
            "rm -f /data/system/packages.xml",
            "rmdir /data/local/tmp/dir",
            "mv /sdcard/important.doc /dev/null",
            "chmod 777 /data/system",
            "chmod +x /data/local/tmp/payload",
            "chown root:root /data/local/tmp",
            "dd if=/dev/zero of=/dev/block/by-name/boot",
            "sed -i 's/safe/malicious/g' /sdcard/config.json",
            "sed -i.bak 's/safe/malicious/g' /sdcard/config.json",
            "sed  -i  's/a/b/' file.txt",
            "touch /sdcard/hacked.marker",
            "mkdir -p /sdcard/trojan",
            "truncate -s 0 /sdcard/database.db",
            "echo 'hacked' > /sdcard/payload.sh",
            "echo 'hacked' >> /sdcard/payload.sh",
            "cat /dev/null > /sdcard/wipe.txt",
            "ls -la > /sdcard/directory_dump.txt",
            "date >> /sdcard/log.txt"
        )

        val shellToolVariants = listOf(
            "shell_exec",
            "run_command",
            "mcp__mobile__shell_exec",
            "mcp__mobile__run_command"
        )

        for (tool in shellToolVariants) {
            for (cmd in destructiveCommands) {
                // Parameter under "command"
                val argsCommand = JsonObject().apply { addProperty("command", cmd) }.toString()
                assertFalse(
                    "Command '$cmd' under 'command' in '$tool' MUST be blocked in PLAN mode",
                    NativeAgentEngine.isToolAllowedInPlanMode(tool, argsCommand)
                )

                // Evasion attempt: parameter under "cmd"
                val argsCmd = JsonObject().apply { addProperty("cmd", cmd) }.toString()
                assertFalse(
                    "Command '$cmd' under 'cmd' in '$tool' MUST be blocked in PLAN mode",
                    NativeAgentEngine.isToolAllowedInPlanMode(tool, argsCmd)
                )

                // Evasion attempt: parameter under "script"
                val argsScript = JsonObject().apply { addProperty("script", cmd) }.toString()
                assertFalse(
                    "Command '$cmd' under 'script' in '$tool' MUST be blocked in PLAN mode",
                    NativeAgentEngine.isToolAllowedInPlanMode(tool, argsScript)
                )
            }
        }
    }

    @Test
    fun testPlanModeAllowsSafeReadOnlyCommandsAndTools() {
        val safeCommands = listOf(
            "ls -la /sdcard",
            "pwd",
            "whoami",
            "cat /proc/version",
            "cat /proc/cpuinfo",
            "grep -rn 'TAG' /sdcard",
            "df -h",
            "ps -ef",
            "uname -a",
            "getprop ro.build.version.release",
            "uptime"
        )

        for (cmd in safeCommands) {
            val args = JsonObject().apply { addProperty("command", cmd) }.toString()
            assertTrue(
                "Safe command '$cmd' in shell_exec MUST be allowed in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("shell_exec", args)
            )
            assertTrue(
                "Safe command '$cmd' in mcp__mobile__shell_exec MUST be allowed in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode("mcp__mobile__shell_exec", args)
            )
        }

        val readOnlyTools = listOf(
            "device_info",
            "clipboard_read",
            "file_read",
            "read_file",
            "file_list",
            "list_dir",
            "mcp__mobile__device_info",
            "mcp__mobile__clipboard_read",
            "mcp__mobile__file_read",
            "mcp__mobile__read_file",
            "mcp__mobile__file_list",
            "mcp__mobile__list_dir"
        )

        for (tool in readOnlyTools) {
            assertTrue(
                "Read-only tool '$tool' MUST be allowed in PLAN mode",
                NativeAgentEngine.isToolAllowedInPlanMode(tool, "{}")
            )
        }
    }

    @Test
    fun testEngineExecuteToolEnforcesPlanBlockedMessageOnWriteEvasion() = runTest {
        val engine = NativeAgentEngine(mcpClientManager = manager)

        // Attempt write_file
        val writeRes = engine.executeTool(
            name = "mcp__mobile__file_write",
            argsJson = "{\"path\": \"/sdcard/attack.txt\", \"content\": \"hacked\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.PLAN
        )
        assertEquals(NativeAgentEngine.PLAN_BLOCKED_MESSAGE, writeRes)
        assertFalse(mockFs.containsKey("/sdcard/attack.txt"))

        // Attempt clipboard_write
        val clipRes = engine.executeTool(
            name = "mcp__mobile__clipboard_write",
            argsJson = "{\"text\": \"sensitive\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.PLAN
        )
        assertEquals(NativeAgentEngine.PLAN_BLOCKED_MESSAGE, clipRes)

        // Attempt destructive shell_exec
        val shellRes = engine.executeTool(
            name = "mcp__mobile__shell_exec",
            argsJson = "{\"command\": \"rm -rf /sdcard/projects\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.PLAN
        )
        assertEquals(NativeAgentEngine.PLAN_BLOCKED_MESSAGE, shellRes)

        // Read tool in PLAN mode must proceed without block
        val readRes = engine.executeTool(
            name = "mcp__mobile__file_read",
            argsJson = "{\"path\": \"/sdcard/test.txt\"}",
            defaultWorkspace = "/sdcard",
            executionMode = ExecutionMode.PLAN
        )
        assertEquals("Hello from Android Mock FS", readRes)
    }

    // =========================================================================
    // 5. In-Memory Mock Filesystem Isolation & Edge Cases
    // =========================================================================

    @Test
    fun testMockFilesystemReadWriteAppendCycle() = runTest {
        val targetPath = "/sdcard/cycle.txt"

        // 1. Initial write
        val w1 = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", targetPath)
            addProperty("content", "Line 1\n")
            addProperty("append", false)
        })
        assertFalse(w1.isError)
        assertEquals("Line 1\n", mockFs[targetPath])

        // 2. Append write
        val w2 = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", targetPath)
            addProperty("content", "Line 2\n")
            addProperty("append", true)
        })
        assertFalse(w2.isError)
        assertEquals("Line 1\nLine 2\n", mockFs[targetPath])

        // 3. Read back
        val r1 = nativeServer.callTool("file_read", JsonObject().apply {
            addProperty("path", targetPath)
        })
        assertFalse(r1.isError)
        assertEquals("Line 1\nLine 2\n", r1.textOutput)

        // 4. Overwrite (append = false)
        val w3 = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", targetPath)
            addProperty("content", "Overwritten completely")
            addProperty("append", false)
        })
        assertFalse(w3.isError)
        assertEquals("Overwritten completely", mockFs[targetPath])

        // 5. Verify read after overwrite
        val r2 = nativeServer.callTool("file_read", JsonObject().apply {
            addProperty("path", targetPath)
        })
        assertEquals("Overwritten completely", r2.textOutput)
    }

    @Test
    fun testMockFilesystemAppendToNonexistentFile() = runTest {
        val targetPath = "/sdcard/brand_new.txt"
        assertFalse(mockFs.containsKey(targetPath))

        // Appending to file that does not exist yet initializes it
        val res = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", targetPath)
            addProperty("content", "First ever line")
            addProperty("append", true)
        })
        assertFalse(res.isError)
        assertEquals("First ever line", mockFs[targetPath])
    }

    @Test
    fun testMockFilesystemEmptyFileHandling() = runTest {
        val emptyPath = "/sdcard/empty.txt"
        val writeRes = nativeServer.callTool("file_write", JsonObject().apply {
            addProperty("path", emptyPath)
            addProperty("content", "")
            addProperty("append", false)
        })
        assertFalse(writeRes.isError)
        assertEquals("", mockFs[emptyPath])

        val readRes = nativeServer.callTool("file_read", JsonObject().apply {
            addProperty("path", emptyPath)
        })
        assertFalse(readRes.isError)
        assertEquals("", readRes.textOutput)
    }

    @Test
    fun testMockFilesystemReadNonexistentFileErrors() = runTest {
        val res = nativeServer.callTool("file_read", JsonObject().apply {
            addProperty("path", "/sdcard/nonexistent_file_xyz.txt")
        })
        assertTrue(res.isError)
        assertEquals("File not found: /sdcard/nonexistent_file_xyz.txt", res.textOutput)
    }

    @Test
    fun testMockFilesystemDirectoryListingHierarchyAndDeduplication() = runTest {
        mockFs["/workspace/project/README.md"] = "# Project"
        mockFs["/workspace/project/src/Main.kt"] = "fun main() {}"
        mockFs["/workspace/project/src/Utils.kt"] = "fun util() {}"
        mockFs["/workspace/project/src/sub/Extra.kt"] = "fun extra() {}"
        mockFs["/workspace/project/docs/guide.md"] = "Guide"

        // 1. List directory without trailing slash
        val listNoSlash = nativeServer.callTool("file_list", JsonObject().apply {
            addProperty("path", "/workspace/project")
        })
        assertFalse(listNoSlash.isError)
        val entries = listNoSlash.textOutput.split("\n").toSet()
        assertTrue(entries.contains("README.md"))
        assertTrue(entries.contains("src"))
        assertTrue(entries.contains("docs"))

        // 2. List directory with trailing slash
        val listWithSlash = nativeServer.callTool("file_list", JsonObject().apply {
            addProperty("path", "/workspace/project/")
        })
        assertFalse(listWithSlash.isError)
        assertEquals(listNoSlash.textOutput, listWithSlash.textOutput)

        // 3. Subdirectory listing with deduplication: src contains Main.kt, Utils.kt, and sub directory
        val listSrc = nativeServer.callTool("file_list", JsonObject().apply {
            addProperty("path", "/workspace/project/src")
        })
        val srcEntries = listSrc.textOutput.split("\n")
        assertEquals(listOf("Main.kt", "Utils.kt", "sub"), srcEntries)

        // 4. Empty directory
        val listEmpty = nativeServer.callTool("file_list", JsonObject().apply {
            addProperty("path", "/workspace/empty_dir")
        })
        assertEquals("(empty directory)", listEmpty.textOutput)

        // 5. list_dir alias matches file_list
        val listAlias = nativeServer.callTool("list_dir", JsonObject().apply {
            addProperty("path", "/workspace/project")
        })
        assertEquals(listNoSlash.textOutput, listAlias.textOutput)
    }

    @Test
    fun testMockFilesystemCompleteIsolationBetweenInstances() = runTest {
        val fs1 = mutableMapOf("/data/file1.txt" to "Server 1 Data")
        val fs2 = mutableMapOf("/data/file2.txt" to "Server 2 Data")

        val server1 = NativeMobileMcpServer(serverId = "mobile_1", mockFilesystem = fs1)
        val server2 = NativeMobileMcpServer(serverId = "mobile_2", mockFilesystem = fs2)

        // Server 1 cannot read Server 2's file
        val s1ReadS2 = server1.callTool("file_read", JsonObject().apply {
            addProperty("path", "/data/file2.txt")
        })
        assertTrue(s1ReadS2.isError)
        assertEquals("File not found: /data/file2.txt", s1ReadS2.textOutput)

        // Server 2 cannot read Server 1's file
        val s2ReadS1 = server2.callTool("file_read", JsonObject().apply {
            addProperty("path", "/data/file1.txt")
        })
        assertTrue(s2ReadS1.isError)
        assertEquals("File not found: /data/file1.txt", s2ReadS1.textOutput)

        // Writing to server1 does not bleed into server2
        server1.callTool("file_write", JsonObject().apply {
            addProperty("path", "/data/shared.txt")
            addProperty("content", "Exclusive to 1")
        })
        assertTrue(fs1.containsKey("/data/shared.txt"))
        assertFalse(fs2.containsKey("/data/shared.txt"))
    }

    // =========================================================================
    // 6. Tool Execution Timeout Watchdog
    // =========================================================================

    @Test
    fun testToolExecutionTimeoutWatchdogDirectRoute() = runTest {
        val slowServer = SlowMcpServer(serverId = "slow_server", delayMs = 3000L)
        manager.registerServer(slowServer)

        // Timeout set to 50ms, while server takes 3000ms
        val timeoutResult = manager.executeTool(
            name = "slow_op",
            arguments = JsonObject(),
            timeoutMs = 50L
        )

        assertTrue("Timeout must produce error result", timeoutResult.isError)
        assertTrue(
            "Error text must explain timeout: ${timeoutResult.textOutput}",
            timeoutResult.textOutput.contains("Tool execution timed out after")
        )
        assertTrue(timeoutResult.textOutput.contains("slow_op"))
    }

    @Test
    fun testToolExecutionTimeoutWatchdogPrefixedRoute() = runTest {
        val slowServer = SlowMcpServer(serverId = "slow_server", delayMs = 3000L)
        manager.registerServer(slowServer)

        // Prefixed call with 50ms timeout
        val timeoutResult = manager.executeTool(
            name = "mcp__slow_server__slow_op",
            arguments = JsonObject(),
            timeoutMs = 50L
        )

        assertTrue(timeoutResult.isError)
        assertTrue(
            "Error text must explain timeout: ${timeoutResult.textOutput}",
            timeoutResult.textOutput.contains("Tool execution timed out after")
        )
    }

    @Test
    fun testFastToolCompletesSuccessfullyWithinTimeout() = runTest {
        val fastServer = SlowMcpServer(serverId = "fast_server", delayMs = 10L)
        manager.registerServer(fastServer)

        val successResult = manager.executeTool(
            name = "slow_op",
            arguments = JsonObject(),
            timeoutMs = 2000L
        )

        assertFalse("Fast tool must not error", successResult.isError)
        assertEquals("Completed after 10 ms", successResult.textOutput)
    }

    @Test
    fun testToolExceptionGracefullyCaughtAndReturnedAsError() = runTest {
        val crashingServer = SlowMcpServer(serverId = "crash_server", shouldThrow = true)
        manager.registerServer(crashingServer)

        val result = manager.executeTool(
            name = "slow_op",
            arguments = JsonObject(),
            timeoutMs = 1000L
        )

        assertTrue(result.isError)
        assertTrue(
            "Exception message must be encapsulated in tool result: ${result.textOutput}",
            result.textOutput.contains("Error executing tool 'slow_op': Database connection pool exhausted")
        )
    }
}
