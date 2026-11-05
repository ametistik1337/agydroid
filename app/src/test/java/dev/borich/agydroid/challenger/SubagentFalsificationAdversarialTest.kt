package dev.borich.agydroid.challenger

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.model.ExecutionMode
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * Challenger 2 Adversarial & Falsification Test Suite for Milestone M6.
 *
 * Exhaustively stress-tests:
 * 1. Falsification Resilience: malformed JSON, empty/unregistered typeName, prompt omission, invalid action, limits.
 * 2. Schema Duality & Flexibility: raw array, wrapped subagents (PascalCase & camelCase), single object, snake_case.
 * 3. Message Routing & Isolation: direct mailbox isolation, @children broadcast, cross-parent isolation, reactive wakeup.
 * 4. Archetype Definition Security: special character sanitization, empty name rejection, builtin overwrite protection.
 * 5. NativeAgentEngine Tool Dispatch Failsafe: graceful error handling without unhandled exceptions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentFalsificationAdversarialTest {

    private lateinit var testScope: TestScope
    private lateinit var eventBus: SubagentEventBus
    private lateinit var registry: SubagentRegistry
    private lateinit var runner: SubagentTaskRunner
    private lateinit var manager: DefaultSubagentManager

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.v(any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        val dispatcher = StandardTestDispatcher()
        testScope = TestScope(dispatcher)
        eventBus = SubagentEventBus()
        registry = SubagentRegistry()
        runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, onLog ->
                onLog("Mock subagent [${task.typeName}] executed for prompt: ${task.prompt}")
                "Finished [${task.typeName}]: ${task.prompt}"
            }
        )
        manager = DefaultSubagentManager(
            eventBus = eventBus,
            registry = registry,
            runner = runner
        )
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // =========================================================================
    // Category 1: Falsification & Negative Input Resilience
    // =========================================================================

    @Test
    fun testInvokeSubagent_InvalidJson_ThrowsIllegalArgumentException() = testScope.runTest {
        val malformedCases = listOf(
            "{not a valid json",
            "[{\"typeName\": \"research\", ",
            "",
            "   ",
            "null",
            "\"just a string\"",
            "12345",
            "{}"
        )

        for (malformed in malformedCases) {
            try {
                manager.invokeSubagent("conv_parent", malformed)
                fail("Expected IllegalArgumentException for malformed input: '$malformed'")
            } catch (e: IllegalArgumentException) {
                // Verified: IllegalArgumentException thrown, process did not crash
                assertTrue(
                    "Exception message should indicate invalid JSON, missing subagents, or missing property: ${e.message}",
                    e.message!!.contains("Invalid JSON") ||
                    e.message!!.contains("No subagents defined") ||
                    e.message!!.contains("Missing required property")
                )
            }
        }
    }

    @Test
    fun testInvokeSubagent_EmptyTypeName_Rejected() = testScope.runTest {
        val emptyTypeNameCases = listOf(
            """[{"typeName": "", "prompt": "Survey codebase"}]""",
            """[{"typeName": "   ", "prompt": "Survey codebase"}]""",
            """{"subagents": [{"typeName": "", "prompt": "Test"}]}""",
            """{"TypeName": "", "Prompt": "Test"}"""
        )

        for (json in emptyTypeNameCases) {
            try {
                manager.invokeSubagent("conv_parent", json)
                fail("Expected IllegalArgumentException for empty typeName in: $json")
            } catch (e: IllegalArgumentException) {
                assertTrue(
                    "Exception must flag missing required property 'typeName': ${e.message}",
                    e.message!!.contains("Missing required property 'typeName'")
                )
            }
        }
    }

    @Test
    fun testInvokeSubagent_MissingPrompt_Rejected() = testScope.runTest {
        val missingPromptCases = listOf(
            """[{"typeName": "research"}]""",
            """[{"typeName": "research", "prompt": ""}]""",
            """{"subagents": [{"typeName": "DeepCoder", "prompt": "   "}]}""",
            """{"TypeName": "self"}"""
        )

        for (json in missingPromptCases) {
            try {
                manager.invokeSubagent("conv_parent", json)
                fail("Expected IllegalArgumentException for missing prompt in: $json")
            } catch (e: IllegalArgumentException) {
                assertTrue(
                    "Exception must flag missing required property 'prompt': ${e.message}",
                    e.message!!.contains("Missing required property 'prompt'")
                )
            }
        }
    }

    @Test
    fun testInvokeSubagent_UnregisteredTypeName_Rejected() = testScope.runTest {
        val unregisteredJson = """
            [{"typeName": "non_existent_rogue_archetype", "prompt": "Attempt exploit"}]
        """.trimIndent()

        try {
            manager.invokeSubagent("conv_parent", unregisteredJson)
            fail("Expected IllegalArgumentException for unregistered archetype")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                "Exception message must mention unknown archetype: ${e.message}",
                e.message!!.contains("Unknown subagent archetype: non_existent_rogue_archetype")
            )
        }
    }

    @Test
    fun testInvokeSubagent_EmptyArrayOrObject_Rejected() = testScope.runTest {
        val emptyInputs = listOf("[]", "{\"subagents\": []}", "{\"Subagents\": []}")
        for (input in emptyInputs) {
            try {
                manager.invokeSubagent("conv_parent", input)
                fail("Expected IllegalArgumentException for empty subagents list: $input")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("No subagents defined in invocation"))
            }
        }
    }

    @Test
    fun testInvokeSubagent_WorkspaceHandling_InheritBranchShareCustom() = testScope.runTest {
        // 1. inherit -> workspace_${parentConvId}
        val inheritJson = """[{"typeName": "research", "prompt": "P1", "workspace": "inherit"}]"""
        manager.invokeSubagent("parent_abc", inheritJson)
        val taskInherit = manager.tasksFlow.value.first { it.prompt == "P1" }
        assertEquals("workspace_parent_abc", taskInherit.workspace)

        // 2. branch -> "branch"
        val branchJson = """[{"typeName": "research", "prompt": "P2", "workspace": "branch"}]"""
        manager.invokeSubagent("parent_abc", branchJson)
        val taskBranch = manager.tasksFlow.value.first { it.prompt == "P2" }
        assertEquals("branch", taskBranch.workspace)

        // 3. share -> "share"
        val shareJson = """[{"typeName": "research", "prompt": "P3", "workspace": "share"}]"""
        manager.invokeSubagent("parent_abc", shareJson)
        val taskShare = manager.tasksFlow.value.first { it.prompt == "P3" }
        assertEquals("share", taskShare.workspace)

        // 4. Custom directory path preserved
        val customJson = """[{"typeName": "research", "prompt": "P4", "workspace": "/sdcard/projects/custom"}]"""
        manager.invokeSubagent("parent_abc", customJson)
        val taskCustom = manager.tasksFlow.value.first { it.prompt == "P4" }
        assertEquals("/sdcard/projects/custom", taskCustom.workspace)
    }

    @Test
    fun testInvokeSubagent_NestingDepthExceeded_ThrowsIllegalStateException() = testScope.runTest {
        // Level 0: root_conv spawns L1
        manager.invokeSubagent("root_conv", """[{"typeName": "research", "prompt": "L1", "runAsTask": false}]""")
        val l1Task = manager.tasksFlow.value.first { it.prompt == "L1" }

        // Level 1: L1 spawns L2
        manager.invokeSubagent(l1Task.conversationId, """[{"typeName": "research", "prompt": "L2", "runAsTask": false}]""")
        val l2Task = manager.tasksFlow.value.first { it.prompt == "L2" }

        // Level 2: L2 spawns L3
        manager.invokeSubagent(l2Task.conversationId, """[{"typeName": "research", "prompt": "L3", "runAsTask": false}]""")
        val l3Task = manager.tasksFlow.value.first { it.prompt == "L3" }

        // Level 3: L3 (depth = 3 >= maxNestingDepth = 3) attempts to spawn L4 -> must throw IllegalStateException
        try {
            manager.invokeSubagent(l3Task.conversationId, """[{"typeName": "research", "prompt": "L4", "runAsTask": false}]""")
            fail("Expected IllegalStateException when exceeding max nesting depth of 3")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Exception message must mention nesting depth exceeded: ${e.message}",
                e.message!!.contains("Maximum subagent nesting depth (3) exceeded")
            )
        }
    }

    @Test
    fun testInvokeSubagent_ConcurrencyLimitExceeded_ThrowsIllegalStateException() = testScope.runTest {
        // Spawn 4 subagents (with runAsTask = false to keep status = RUNNING in activeTasks)
        for (i in 1..4) {
            manager.invokeSubagent("parent_conv", """[{"typeName": "research", "prompt": "Worker $i", "runAsTask": false}]""")
        }

        // 5th spawn attempt must be rejected immediately
        try {
            manager.invokeSubagent("parent_conv", """[{"typeName": "research", "prompt": "Worker 5", "runAsTask": false}]""")
            fail("Expected IllegalStateException when exceeding max concurrent tasks of 4")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Exception message must mention concurrent limit reached: ${e.message}",
                e.message!!.contains("Max concurrent subagent limit reached (4)")
            )
        }
    }

    @Test
    fun testManageSubagents_Falsification_InvalidActionAndMissingIds() = testScope.runTest {
        // 1. Unknown action
        try {
            manager.manageSubagents("parent_conv", "nuke_system", emptyList())
            fail("Expected IllegalArgumentException for unknown action")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Unknown manage_subagents action: nuke_system"))
        }

        // 2. Kill action without ConversationIds
        try {
            manager.manageSubagents("parent_conv", "kill", emptyList())
            fail("Expected IllegalArgumentException for kill without ConversationIds")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("ConversationIds required for kill action"))
        }

        // 3. Status action without ConversationIds
        try {
            manager.manageSubagents("parent_conv", "status", emptyList())
            fail("Expected IllegalArgumentException for status without ConversationIds")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("ConversationIds required for status action"))
        }
    }

    @Test
    fun testSendMessage_Falsification_BlankRecipientOrMessage() = testScope.runTest {
        // Blank recipient
        try {
            manager.sendMessage("sender_1", "", "Hello")
            fail("Expected IllegalArgumentException for blank recipient")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Recipient cannot be blank"))
        }

        // Blank message
        try {
            manager.sendMessage("sender_1", "recipient_1", "")
            fail("Expected IllegalArgumentException for blank message")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Message content cannot be blank"))
        }
    }

    // =========================================================================
    // Category 2: Schema Duality & Permutation Support
    // =========================================================================

    @Test
    fun testInvokeSubagent_SchemaPermutations_RawArray() = testScope.runTest {
        val json = """
            [
                {"typeName": "research", "role": "Investigator", "prompt": "Examine database"},
                {"typeName": "DeepCoder", "role": "Implementer", "prompt": "Build service"}
            ]
        """.trimIndent()

        val output = manager.invokeSubagent("conv_root", json)
        assertTrue(output.contains("Launched research"))
        assertTrue(output.contains("Launched DeepCoder"))

        val tasks = manager.tasksFlow.value
        assertEquals(2, tasks.size)
        val taskResearch = tasks.first { it.typeName == "research" }
        val taskDeepCoder = tasks.first { it.typeName == "DeepCoder" }
        assertEquals("Investigator", taskResearch.role)
        assertEquals("Implementer", taskDeepCoder.role)
    }

    @Test
    fun testInvokeSubagent_SchemaPermutations_WrappedObjectLowercase() = testScope.runTest {
        val json = """
            {
                "subagents": [
                    {"typeName": "teamwork_preview", "role": "Auditor", "prompt": "Audit logs", "workspace": "share"}
                ]
            }
        """.trimIndent()

        val output = manager.invokeSubagent("conv_root", json)
        assertTrue(output.contains("Launched teamwork_preview"))
        val task = manager.tasksFlow.value.last()
        assertEquals("Auditor", task.role)
        assertEquals("share", task.workspace)
    }

    @Test
    fun testInvokeSubagent_SchemaPermutations_WrappedObjectPascalCase_Draft07() = testScope.runTest {
        // Directly matches reversed Antigravity Draft-07 tool schema in docs/agy_reversed/tools/invoke_subagent.json
        val json = """
            {
                "Subagents": [
                    {
                        "TypeName": "DeepInvestigator",
                        "Role": "Root Cause Analyst",
                        "Prompt": "Perform RCA on memory leak",
                        "Workspace": "branch"
                    }
                ]
            }
        """.trimIndent()

        val output = manager.invokeSubagent("conv_root", json)
        assertTrue(output.contains("Launched DeepInvestigator"))
        val task = manager.tasksFlow.value.last()
        assertEquals("DeepInvestigator", task.typeName)
        assertEquals("Root Cause Analyst", task.role)
        assertEquals("Perform RCA on memory leak", task.prompt)
        assertEquals("branch", task.workspace)
    }

    @Test
    fun testInvokeSubagent_SchemaPermutations_SingleObjectDirect() = testScope.runTest {
        val json = """
            {
                "typeName": "self",
                "role": "Autonomous Assistant",
                "prompt": "Run background task",
                "model": "gemini-3.8-pro",
                "executionMode": "plan"
            }
        """.trimIndent()

        val output = manager.invokeSubagent("conv_root", json)
        assertTrue(output.contains("Launched self"))
        val task = manager.tasksFlow.value.last()
        assertEquals("self", task.typeName)
        assertEquals("Autonomous Assistant", task.role)
        assertEquals("gemini-3.8-pro", task.model)
        assertEquals(ExecutionMode.PLAN, task.executionMode)
    }

    @Test
    fun testInvokeSubagent_SchemaPermutations_SnakeCaseAliases() = testScope.runTest {
        val json = """
            {
                "type_name": "research",
                "initial_prompt": "Scan network endpoints",
                "execution_mode": "accept-edits",
                "run_as_task": false
            }
        """.trimIndent()

        val output = manager.invokeSubagent("conv_root", json)
        assertTrue(output.contains("Launched research"))
        val task = manager.tasksFlow.value.last()
        assertEquals("research", task.typeName)
        assertEquals("Scan network endpoints", task.prompt)
        assertEquals(ExecutionMode.ACCEPT_EDITS, task.executionMode)
    }

    // =========================================================================
    // Category 3: Message Routing, Delivery Isolation & Broadcast
    // =========================================================================

    @Test
    fun testSendMessage_DirectRouting_MailboxIsolationBetweenPeers() = testScope.runTest {
        // Parent launches two child subagents
        manager.invokeSubagent("parent_conv", """[{"typeName": "research", "prompt": "Child A", "runAsTask": false}]""")
        val childA = manager.tasksFlow.value.first { it.prompt == "Child A" }

        manager.invokeSubagent("parent_conv", """[{"typeName": "DeepCoder", "prompt": "Child B", "runAsTask": false}]""")
        val childB = manager.tasksFlow.value.first { it.prompt == "Child B" }

        // Parent sends private message to Child A
        val respA = manager.sendMessage("parent_conv", childA.conversationId, "Confidential instruction for A")
        assertTrue(respA.contains("Message delivered to ${childA.conversationId}"))

        // Parent sends private message to Child B
        val respB = manager.sendMessage("parent_conv", childB.conversationId, "Confidential instruction for B")
        assertTrue(respB.contains("Message delivered to ${childB.conversationId}"))

        // Verify Child A mailbox contains ONLY instruction for A
        val messagesA = manager.getMessages(childA.conversationId)
        assertEquals(1, messagesA.size)
        assertTrue(messagesA[0].contains("Confidential instruction for A"))
        assertFalse("Child A must NOT see Child B's messages", messagesA[0].contains("Confidential instruction for B"))

        // Verify Child B mailbox contains ONLY instruction for B
        val messagesB = manager.getMessages(childB.conversationId)
        assertEquals(1, messagesB.size)
        assertTrue(messagesB[0].contains("Confidential instruction for B"))
        assertFalse("Child B must NOT see Child A's messages", messagesB[0].contains("Confidential instruction for A"))
    }

    @Test
    fun testSendMessage_BroadcastAtChildren_ReachesAllDirectChildrenAndExcludesForeignSubagents() = testScope.runTest {
        // Parent 1 spawns Child 1A and Child 1B
        manager.invokeSubagent("parent_1", """[{"typeName": "research", "prompt": "P1 Child A", "runAsTask": false}]""")
        val child1A = manager.tasksFlow.value.first { it.prompt == "P1 Child A" }

        manager.invokeSubagent("parent_1", """[{"typeName": "DeepCoder", "prompt": "P1 Child B", "runAsTask": false}]""")
        val child1B = manager.tasksFlow.value.first { it.prompt == "P1 Child B" }

        // Parent 2 spawns Child 2A
        manager.invokeSubagent("parent_2", """[{"typeName": "teamwork_preview", "prompt": "P2 Child A", "runAsTask": false}]""")
        val child2A = manager.tasksFlow.value.first { it.prompt == "P2 Child A" }

        // Parent 1 broadcasts to @children
        val broadcastResult = manager.sendMessage("parent_1", "@children", "Sync point reached: Proceed to phase 2")
        assertEquals("Broadcast message delivered to 2 child subagents", broadcastResult)

        // Verify Child 1A received broadcast
        val msgs1A = manager.getMessages(child1A.conversationId)
        assertEquals(1, msgs1A.size)
        assertTrue(msgs1A[0].contains("From parent_1: Sync point reached: Proceed to phase 2"))

        // Verify Child 1B received broadcast
        val msgs1B = manager.getMessages(child1B.conversationId)
        assertEquals(1, msgs1B.size)
        assertTrue(msgs1B[0].contains("From parent_1: Sync point reached: Proceed to phase 2"))

        // Critical verification: Child 2A (child of Parent 2) MUST NOT receive Parent 1's broadcast
        val msgs2A = manager.getMessages(child2A.conversationId)
        assertTrue("Child 2A must NOT receive broadcast from foreign parent_1", msgs2A.isEmpty())
    }

    @Test
    fun testSendMessage_ReactiveWakeupEventEmittedOnEventBus() = testScope.runTest {
        manager.sendMessage("subagent_source", "subagent_target", "Urgent status update")

        val receivedEvent = eventBus.eventsFlow.first { it is WakeupEvent.MessageReceived } as WakeupEvent.MessageReceived

        assertEquals("subagent_source", receivedEvent.senderConversationId)
        assertEquals("subagent_target", receivedEvent.recipientConversationId)
        assertEquals("Urgent status update", receivedEvent.message)
    }

    // =========================================================================
    // Category 4: define_subagent Security, Sanitization & Builtin Protection
    // =========================================================================

    @Test
    fun testDefineSubagent_SpecialCharacterSanitization() = testScope.runTest {
        val maliciousOrStrangeNames = listOf(
            "my subagent/v1" to "my_subagent_v1",
            "weird!@#name\$\$\$here" to "weird_name_here",
            "subagent---with___dots...and-hyphens" to "subagent---with_dots_and-hyphens",
            "slash/and.dot/mix" to "slash_and_dot_mix",
            "   leading_and_trailing_spaces   " to "leading_and_trailing_spaces",
            "__already__underscored__" to "already_underscored"
        )

        for ((inputName, expectedSanitized) in maliciousOrStrangeNames) {
            val result = manager.defineSubagent(
                name = inputName,
                description = "Custom subagent for testing sanitization",
                prompt = "Perform task"
            )
            assertTrue(
                "Result message should confirm sanitized name '$expectedSanitized': $result",
                result.contains(expectedSanitized)
            )
            assertTrue("Sanitized archetype must be registered", registry.isRegistered(expectedSanitized))
            assertNotNull(registry.get(expectedSanitized))
        }
    }

    @Test
    fun testDefineSubagent_BlankOrAllInvalidCharacters_Rejected() = testScope.runTest {
        val invalidNames = listOf(
            "",
            "   ",
            "///",
            "\$\$\$!!!@@@###^^^&&&***()",
            "___"
        )

        for (invalid in invalidNames) {
            try {
                manager.defineSubagent(
                    name = invalid,
                    description = "Description",
                    prompt = "Prompt"
                )
                fail("Expected IllegalArgumentException for invalid name: '$invalid'")
            } catch (e: IllegalArgumentException) {
                assertTrue(
                    "Exception must flag blank or invalid name: ${e.message}",
                    e.message!!.contains("cannot be blank") || e.message!!.contains("is invalid after sanitization")
                )
            }
        }
    }

    @Test
    fun testDefineSubagent_CannotOverwriteBuiltinArchetypes() = testScope.runTest {
        val builtins = listOf(
            "research",
            "RESEARCH",
            "DeepCoder",
            "deepcoder",
            "DeepInvestigator",
            "DEEPINVESTIGATOR",
            "teamwork_preview",
            "TEAMWORK_PREVIEW",
            "self",
            "SELF"
        )

        for (builtin in builtins) {
            try {
                registry.defineSubagent(
                    name = builtin,
                    description = "Malicious override attempt",
                    prompt = "Override prompt",
                    allowOverwrite = true // Even with allowOverwrite = true, builtins must remain immutable
                )
                fail("Expected IllegalArgumentException when attempting to overwrite built-in: $builtin")
            } catch (e: IllegalArgumentException) {
                assertTrue(
                    "Exception message must prevent overwriting built-in archetype: ${e.message}",
                    e.message!!.contains("Cannot overwrite built-in subagent archetype")
                )
            }
        }
    }

    @Test
    fun testDefineSubagent_DuplicateRejectionAndPermissions() = testScope.runTest {
        // Register custom archetype
        val res1 = manager.defineSubagent(
            name = "custom_sec_auditor",
            description = "Security auditor",
            prompt = "Scan for CVEs",
            toolGroups = listOf("read"),
            enableWriteTools = true,
            enableSubagentTools = true,
            enableMcpTools = true
        )
        assertTrue(res1.contains("custom_sec_auditor"))

        // Duplicate without allowOverwrite -> throws IllegalArgumentException
        try {
            registry.defineSubagent(
                name = "custom_sec_auditor",
                description = "Duplicate",
                prompt = "Duplicate prompt",
                allowOverwrite = false
            )
            fail("Expected IllegalArgumentException on duplicate archetype registration")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("is already registered"))
        }

        // Verify resolved allowed tools include write, shell, subagent, and mcp
        val allowedTools = registry.resolveAllowedTools("custom_sec_auditor")
        assertTrue(allowedTools.contains("edit_file")) // from write
        assertTrue(allowedTools.contains("run_command")) // from shell
        assertTrue(allowedTools.contains("invoke_subagent")) // from subagent
        assertTrue(allowedTools.contains("mcp__*")) // from mcp
    }

    // =========================================================================
    // Category 5: NativeAgentEngine Tool Dispatch Failsafe Resilience
    // =========================================================================

    @Test
    fun testNativeAgentEngine_ToolDispatch_InvokeSubagentFailsafe() = testScope.runTest {
        val engine = NativeAgentEngine(
            client = mockk(relaxed = true),
            subagentManager = manager
        )

        // 1. Valid invocation via executeTool
        val validArgs = """
            {"typeName": "research", "prompt": "Find security vulnerabilities"}
        """.trimIndent()
        val validResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = validArgs,
            defaultWorkspace = "/sdcard/workspace",
            executionMode = ExecutionMode.AUTO,
            conversationId = "parent_engine_conv"
        )
        assertTrue("Valid invocation should return Launched message: $validResult", validResult.contains("Launched research"))

        // 2. Malformed JSON invocation via executeTool
        val malformedResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = "{malformed JSON: true,",
            defaultWorkspace = "/sdcard/workspace",
            executionMode = ExecutionMode.AUTO,
            conversationId = "parent_engine_conv"
        )
        assertTrue(
            "Engine should catch exception and return graceful error message: $malformedResult",
            malformedResult.startsWith("Error in invoke_subagent:")
        )

        // 3. Unregistered archetype via executeTool
        val unknownResult = engine.executeTool(
            name = "invoke_subagent",
            argsJson = """{"typeName": "ghost_agent_666", "prompt": "haunt"}""",
            defaultWorkspace = "/sdcard/workspace",
            executionMode = ExecutionMode.AUTO,
            conversationId = "parent_engine_conv"
        )
        assertTrue(
            "Engine should return error about unknown archetype: $unknownResult",
            unknownResult.contains("Unknown subagent archetype: ghost_agent_666")
        )
    }

    @Test
    fun testNativeAgentEngine_ToolDispatch_ManageSubagents() = testScope.runTest {
        val engine = NativeAgentEngine(
            client = mockk(relaxed = true),
            subagentManager = manager
        )

        // Launch a subagent to manage
        manager.invokeSubagent("conv_mgmt", """[{"typeName": "research", "prompt": "To be managed", "runAsTask": false}]""")
        val task = manager.tasksFlow.value.last()

        // 1. List
        val listResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"action": "list"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_mgmt"
        )
        assertTrue("List result should include task id: $listResult", listResult.contains(task.id))

        // 2. Kill
        val killResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{"action": "kill", "conversationIds": ["${task.id}"]}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_mgmt"
        )
        assertTrue("Kill result should report terminated: $killResult", killResult.contains("Terminated 1 subagents"))

        // 3. Missing action error
        val missingActionResult = engine.executeTool(
            name = "manage_subagents",
            argsJson = """{}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_mgmt"
        )
        assertTrue("Should report missing action: $missingActionResult", missingActionResult.contains("Missing 'action' argument"))
    }

    @Test
    fun testNativeAgentEngine_ToolDispatch_DefineSubagent_WithSystemPromptConformity() = testScope.runTest {
        val engine = NativeAgentEngine(
            client = mockk(relaxed = true),
            subagentManager = manager
        )

        // Reversed Draft-07 schema uses "system_prompt" in define_subagent.json
        val defineDraft07Args = """
            {
                "name": "perf_optimizer_tool",
                "description": "Optimizes CPU and memory",
                "system_prompt": "Analyze flamegraphs and propose fixes",
                "enable_write_tools": true,
                "enable_subagent_tools": true
            }
        """.trimIndent()

        val defineResult = engine.executeTool(
            name = "define_subagent",
            argsJson = defineDraft07Args,
            defaultWorkspace = "/sdcard/workspace"
        )
        assertTrue("Should define subagent with system_prompt: $defineResult", defineResult.contains("perf_optimizer_tool"))
        assertTrue("Should be registered in registry", registry.isRegistered("perf_optimizer_tool"))
    }

    @Test
    fun testNativeAgentEngine_ToolDispatch_SendMessage_DirectAndBroadcast() = testScope.runTest {
        val engine = NativeAgentEngine(
            client = mockk(relaxed = true),
            subagentManager = manager
        )

        manager.invokeSubagent("conv_sender", """[{"typeName": "research", "prompt": "Msg Target", "runAsTask": false}]""")
        val child = manager.tasksFlow.value.last()

        // 1. Direct message (PascalCase support from Draft-07 schema)
        val directResult = engine.executeTool(
            name = "send_message",
            argsJson = """{"Recipient": "${child.conversationId}", "Message": "Hello Child"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_sender"
        )
        assertTrue("Direct message should be delivered: $directResult", directResult.contains("Message delivered to ${child.conversationId}"))

        // 2. Broadcast message to @children
        val broadcastResult = engine.executeTool(
            name = "send_message",
            argsJson = """{"recipient": "@children", "message": "Team update"}""",
            defaultWorkspace = "/sdcard/workspace",
            conversationId = "conv_sender"
        )
        assertTrue("Broadcast should report delivery to child: $broadcastResult", broadcastResult.contains("Broadcast message delivered to 1 child subagents"))
    }

    @Test
    fun testNativeAgentEngine_ToolDefinitions_CloudCodeSchemaFidelity() = runTest {
        val engine = NativeAgentEngine(client = mockk(relaxed = true))
        val method = NativeAgentEngine::class.java.getDeclaredMethod("getToolDefinitions", kotlin.coroutines.Continuation::class.java)
        method.isAccessible = true
        val deferred = kotlinx.coroutines.CompletableDeferred<com.google.gson.JsonArray>()
        val cont = kotlin.coroutines.Continuation<com.google.gson.JsonArray>(coroutineContext) { res ->
            if (res.isSuccess) deferred.complete(res.getOrThrow())
            else deferred.completeExceptionally(res.exceptionOrNull()!!)
        }
        val invokeResult = method.invoke(engine, cont)
        val toolDefs = if (invokeResult is com.google.gson.JsonArray) invokeResult else deferred.await()

        val funcDeclarations = toolDefs[0].asJsonObject.getAsJsonArray("functionDeclarations")
        val names = mutableSetOf<String>()
        for (elem in funcDeclarations) {
            names.add(elem.asJsonObject.get("name").asString)
        }

        assertTrue("invoke_subagent must be declared", names.contains("invoke_subagent"))
        assertTrue("manage_subagents must be declared", names.contains("manage_subagents"))
        assertTrue("define_subagent must be declared", names.contains("define_subagent"))
        assertTrue("send_message must be declared", names.contains("send_message"))

        // Verify invoke_subagent has required 'Subagents' property conforming to Draft-07 schema
        val invokeTool = funcDeclarations.first { it.asJsonObject.get("name").asString == "invoke_subagent" }.asJsonObject
        val invokeParams = invokeTool.getAsJsonObject("parameters")
        val props = invokeParams.getAsJsonObject("properties")
        assertTrue("invoke_subagent must declare 'Subagents' property", props.has("Subagents") || props.has("subagents"))
        val requiredFields = invokeParams.getAsJsonArray("required").map { it.asString }
        assertTrue("Required fields must include 'Subagents'", requiredFields.contains("Subagents") || requiredFields.contains("subagents"))
    }
}
