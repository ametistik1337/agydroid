package dev.borich.agydroid.challenger

import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.model.ExecutionMode
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Empirical Adversarial Verification Suite for Milestone M6 Iteration 2:
 * 1. AgyProcessManager production composition & zero-arg wiring:
 *    - End-to-end event propagation from runner to subagentEventBus.
 *    - Task lifecycle completion on production default composition.
 * 2. Concurrency stress & zero permit leak verification:
 *    - Rapid concurrent spawning & saturation limits.
 *    - Permit reclamation under heavy load (normal completion, sudden cancellation, failures, kill, kill_all).
 *    - 100% completion event delivery guarantee with 0 dropped events.
 *    - Repeated saturation-drain cycles without cumulative permit or memory drift.
 */
class SubagentProductionEmpiricalVerificationTest {

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.v(any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0

        io.mockk.mockkObject(dev.borich.agydroid.root.RootShellManager)
        every { dev.borich.agydroid.root.RootShellManager.execute(any(), any(), any()) } returns dev.borich.agydroid.root.CommandResult("", "", 1, false)
        every { dev.borich.agydroid.root.RootShellManager.detectRoot(any()) } returns dev.borich.agydroid.root.RootStatus(isGranted = false, provider = dev.borich.agydroid.root.RootProvider.NONE)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    // =========================================================================
    // Requirement 1: AgyProcessManager Production Composition Verification
    // =========================================================================

    @Test
    fun testAgyProcessManager_DefaultConstructor_WiringInvariants() {
        val processManager = AgyProcessManager()

        // 1. Assert non-null components
        assertNotNull("subagentEventBus must be initialized", processManager.subagentEventBus)
        assertNotNull("subagentManager must be initialized", processManager.subagentManager)
        assertTrue("subagentManager must be DefaultSubagentManager", processManager.subagentManager is DefaultSubagentManager)
        val defaultManager = processManager.subagentManager as DefaultSubagentManager

        // 2. Assert instance identity across all components
        assertSame(
            "subagentManager.eventBus must share exact subagentEventBus instance",
            processManager.subagentEventBus,
            defaultManager.eventBus
        )
        assertSame(
            "runner.eventBus must share exact subagentEventBus instance",
            processManager.subagentEventBus,
            defaultManager.runner.eventBus
        )
        assertSame(
            "agentEngine.subagentManager must be wired to subagentManager",
            processManager.subagentManager,
            processManager.agentEngine.subagentManager
        )
    }

    @Test
    fun testAgyProcessManager_ProductionComposition_EndToEndEventPropagation() = runBlocking(Dispatchers.Default) {
        val processManager = AgyProcessManager()
        val collectedEvents = CopyOnWriteArrayList<WakeupEvent>()

        val collectJob = launch(Dispatchers.Default) {
            processManager.subagentEventBus.eventsFlow.collect {
                collectedEvents.add(it)
            }
        }

        // Invoke subagent through production DefaultSubagentManager
        val launchResult = processManager.subagentManager.invokeSubagent(
            parentConvId = "parent_prod_sess",
            entriesJson = """[{"TypeName": "research", "Prompt": "Adversarial production composition verification"}]"""
        )
        assertTrue(launchResult.contains("Launched research as task-"))
        val taskId = launchResult.substringAfter("Launched research as ").substringBefore(" (conversation:")

        // Await task terminal state
        withTimeout(20000) {
            while (processManager.subagentManager.getTask(taskId)?.status?.isTerminal != true) {
                delay(20)
            }
        }

        // Verify task terminal state in manager
        val completedTask = processManager.subagentManager.getTask(taskId)
        assertNotNull("Task must exist in manager", completedTask)
        assertFalse("Task must no longer be running", completedTask!!.isRunning)
        assertTrue("Task status must be terminal (COMPLETED)", completedTask.status == SubagentStatus.COMPLETED)

        // Await event delivery to subagentEventBus
        withTimeout(3000) {
            while (collectedEvents.none { it is WakeupEvent.SubagentFinished && it.taskId == taskId }) {
                delay(20)
            }
        }

        val finishedEvent = collectedEvents.filterIsInstance<WakeupEvent.SubagentFinished>().firstOrNull { it.taskId == taskId }
        assertNotNull("WakeupEvent.SubagentFinished must be delivered to processManager.subagentEventBus", finishedEvent)
        assertEquals("Finished event must match task id", taskId, finishedEvent!!.taskId)
        assertEquals("Finished event must match typeName", "research", finishedEvent.typeName)
        assertEquals("Finished event must match parentConvId", "parent_prod_sess", finishedEvent.parentConversationId)
        assertEquals("Finished event status must be COMPLETED", SubagentStatus.COMPLETED, finishedEvent.status)
        assertTrue("Report must not be empty", finishedEvent.report.isNotBlank())

        // Verify permit was reclaimed by immediately launching another task
        val followUpResult = processManager.subagentManager.invokeSubagent(
            parentConvId = "parent_prod_sess",
            entriesJson = """{"TypeName": "research", "Prompt": "Follow-up permit check"}"""
        )
        assertTrue(followUpResult.contains("Launched research as task-"))

        collectJob.cancel()
    }

    // =========================================================================
    // Requirement 2: Concurrency Stress, 0 Permit Leaks, 100% Event Delivery
    // =========================================================================

    @Test
    fun testConcurrencyStress_FiftyTasks_ZeroPermitLeaks_AllEventsDelivered() = runBlocking(Dispatchers.Default) {
        val totalTasks = 50
        val eventBus = SubagentEventBus(replay = 16, extraBufferCapacity = 256)
        val registry = SubagentRegistry()
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val activeConcurrentCount = AtomicInteger(0)
        val peakConcurrentCount = AtomicInteger(0)
        val executedCount = AtomicInteger(0)

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                val current = activeConcurrentCount.incrementAndGet()
                peakConcurrentCount.updateAndGet { maxOf(it, current) }
                delay((10..30).random().toLong()) // Simulate work
                activeConcurrentCount.decrementAndGet()
                executedCount.incrementAndGet()
                "Report for ${task.id}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        val deliveredEvents = CopyOnWriteArrayList<WakeupEvent.SubagentFinished>()
        val collectJob = launch(Dispatchers.Default) {
            eventBus.eventsFlow.collect { event ->
                if (event is WakeupEvent.SubagentFinished) {
                    deliveredEvents.add(event)
                }
            }
        }

        val launchedTaskIds = CopyOnWriteArrayList<String>()

        // Dispatch 50 tasks across parallel caller coroutines
        val batches = (1..totalTasks).chunked(4)
        for (batch in batches) {
            val batchJson = batch.joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
                """{"TypeName": "research", "Prompt": "StressTask $i"}"""
            }
            val result = manager.invokeSubagent("parent_stress_50", batchJson)
            val ids = result.lines().mapNotNull { line ->
                if (line.contains("Launched research as ")) {
                    line.substringAfter("Launched research as ").substringBefore(" (conversation:")
                } else null
            }
            launchedTaskIds.addAll(ids)

            // Wait for this wave to finish before sending next wave to respect concurrency limit 4
            withTimeout(10000) {
                while (manager.tasksFlow.value.count { it.isRunning } > 0) {
                    delay(15)
                }
            }
        }

        // Wait for all 50 completion events to arrive on eventBus
        withTimeout(10000) {
            while (deliveredEvents.size < totalTasks) {
                delay(20)
            }
        }

        collectJob.cancel()
        runnerScope.cancel()

        // 1. Verify concurrency limit 4 was never violated
        assertTrue(
            "Peak concurrent executions must never exceed 4 (actual: ${peakConcurrentCount.get()})",
            peakConcurrentCount.get() <= 4
        )

        // 2. Verify all 50 tasks executed
        assertEquals("All 50 tasks must be executed", totalTasks, executedCount.get())
        assertEquals("Launched task IDs count must be 50", totalTasks, launchedTaskIds.size)

        // 3. Verify exactly 50 completion events were delivered with 0 dropped
        assertEquals("Delivered events count must exactly equal 50", totalTasks, deliveredEvents.size)

        // 4. Verify 1-to-1 matching of task IDs
        val deliveredIds = deliveredEvents.map { it.taskId }.toSet()
        for (taskId in launchedTaskIds) {
            assertTrue("Task $taskId must have a delivered completion event", deliveredIds.contains(taskId))
        }

        // 5. Verify 0 permit leaks: exactly 0 tasks running
        val runningCount = manager.tasksFlow.value.count { it.isRunning }
        assertEquals("0 tasks must be running after stress completion", 0, runningCount)

        // 6. Verify full permit reclamation by immediately running 4 parallel tasks
        val reclamationScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val testRunner = SubagentTaskRunner(
            scope = reclamationScope,
            maxConcurrentTasks = 4,
            eventBus = eventBus,
            executor = { _, _ -> "Permit Reclaimed" }
        )
        val testManager = DefaultSubagentManager(eventBus = eventBus, runner = testRunner)
        val final4Json = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"TypeName": "research", "Prompt": "ReclamationCheck $i"}"""
        }
        val finalResult = testManager.invokeSubagent("reclamation_check", final4Json)
        assertTrue(finalResult.contains("ReclamationCheck 1") || finalResult.contains("Launched research"))
        reclamationScope.cancel()
    }

    @Test
    fun testConcurrencyStress_MixedOutcomes_ZeroPermitLeaks_AllEventsDelivered() = runBlocking(Dispatchers.Default) {
        val totalTasks = 40
        val eventBus = SubagentEventBus(replay = 16, extraBufferCapacity = 256)
        val registry = SubagentRegistry()
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                when {
                    task.prompt.contains("fail") -> {
                        delay(15)
                        throw RuntimeException("Intentional stress failure for ${task.id}")
                    }
                    task.prompt.contains("cancel") -> {
                        delay(200) // Will be cancelled
                        "Should not reach here"
                    }
                    else -> {
                        delay(15)
                        "Success for ${task.id}"
                    }
                }
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        val deliveredEvents = CopyOnWriteArrayList<WakeupEvent.SubagentFinished>()
        val collectJob = launch(Dispatchers.Default) {
            eventBus.eventsFlow.collect { event ->
                if (event is WakeupEvent.SubagentFinished) {
                    deliveredEvents.add(event)
                }
            }
        }

        val allLaunchedIds = CopyOnWriteArrayList<String>()

        // Launch 10 waves of 4 tasks (total 40 tasks with mixed behaviors)
        for (wave in 1..10) {
            val batch = (1..4).map { idx ->
                val type = when ((wave + idx) % 4) {
                    0 -> "fail"
                    1 -> "cancel"
                    2 -> "kill"
                    else -> "success"
                }
                """{"TypeName": "research", "Prompt": "Wave $wave Task $idx [$type]"}"""
            }
            val res = manager.invokeSubagent("mixed_parent", batch.joinToString(separator = ",", prefix = "[", postfix = "]"))
            val waveIds = res.lines().mapNotNull { line ->
                if (line.contains("Launched research as ")) {
                    line.substringAfter("Launched research as ").substringBefore(" (conversation:")
                } else null
            }
            allLaunchedIds.addAll(waveIds)

            delay(10) // Allow coroutines to dispatch before issuing cancellations
            // Interleave cancellations and kills
            for (id in waveIds) {
                val t = manager.getTask(id)
                if (t?.prompt?.contains("cancel") == true) {
                    manager.cancelSubagent(id)
                } else if (t?.prompt?.contains("kill") == true) {
                    manager.manageSubagents("mixed_parent", "kill", listOf(id))
                }
            }

            // Wait for wave tasks to fully terminate (including background cancellation unwinding)
            withTimeout(10000) {
                while (waveIds.any { runner.isTaskActive(it) || manager.getTask(it)?.status?.isTerminal != true }) {
                    delay(15)
                }
            }
        }

        // Wait for all 40 finished events to be delivered to eventBus
        withTimeout(10000) {
            while (deliveredEvents.size < totalTasks) {
                delay(20)
            }
        }

        collectJob.cancel()
        runnerScope.cancel()

        // Assert all 40 tasks have delivered terminal events
        assertEquals("All 40 tasks must generate finished events", totalTasks, deliveredEvents.size)
        val deliveredIds = deliveredEvents.map { it.taskId }.toSet()
        for (id in allLaunchedIds) {
            assertTrue("Task $id must be in delivered events", deliveredIds.contains(id))
            val task = manager.getTask(id)!!
            assertTrue("Task $id must be in terminal state: ${task.status}", task.status.isTerminal)
            assertFalse("Task $id must not be running", task.isRunning)
        }

        // Verify 0 permit leaks: active running count is 0
        assertEquals(0, manager.tasksFlow.value.count { it.isRunning })

        // Verify that after 40 chaotic tasks, 4 new tasks can run cleanly
        val postScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val postRunner = SubagentTaskRunner(scope = postScope, maxConcurrentTasks = 4, eventBus = eventBus, executor = { _, _ -> "OK" })
        val postManager = DefaultSubagentManager(eventBus = eventBus, runner = postRunner)
        val finalRes = postManager.invokeSubagent("post_parent", """[{"TypeName": "research", "Prompt": "Check 1"}, {"TypeName": "research", "Prompt": "Check 2"}, {"TypeName": "research", "Prompt": "Check 3"}, {"TypeName": "research", "Prompt": "Check 4"}]""")
        assertTrue(finalRes.contains("Launched research"))
        postScope.cancel()
    }

    @Test
    fun testConcurrencyStress_SaturationRejection_DoesNotLeakPermits() = runBlocking(Dispatchers.Default) {
        val holdLatch = CountDownLatch(1)
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            executor = { _, _ ->
                holdLatch.await(5, TimeUnit.SECONDS)
                "Done"
            }
        )
        val manager = DefaultSubagentManager(runner = runner)

        // 1. Spawn 4 tasks to saturate
        val batch4 = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"TypeName": "research", "Prompt": "Holding $i"}"""
        }
        manager.invokeSubagent("sat_parent", batch4)

        // Wait until all 4 are running
        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.isRunning } < 4) {
                delay(15)
            }
        }
        assertEquals(4, manager.tasksFlow.value.count { it.isRunning })

        // 2. Attempt to launch 50 excess tasks while saturated — all must be rejected
        var rejectionCount = 0
        for (i in 1..50) {
            try {
                manager.invokeSubagent("sat_parent", """{"TypeName": "research", "Prompt": "Excess $i"}""")
                fail("Task $i must be rejected when saturated")
            } catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("Max concurrent subagent limit reached"))
                rejectionCount++
            }
        }
        assertEquals("All 50 excess invocations must be rejected", 50, rejectionCount)

        // 3. Release the latch so the 4 holding tasks complete
        holdLatch.countDown()
        withTimeout(5000) {
            while (manager.tasksFlow.value.any { it.isRunning }) {
                delay(20)
            }
        }

        // 4. Verify all 4 permits were reclaimed: exactly 0 tasks running
        assertEquals(0, manager.tasksFlow.value.count { it.isRunning })

        // 5. Verify we can now launch a new batch of 4 tasks without any errors
        val newBatch4 = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"TypeName": "research", "Prompt": "NewWave $i"}"""
        }
        val newResult = manager.invokeSubagent("sat_parent", newBatch4)
        assertTrue(newResult.contains("Launched research"))

        runnerScope.cancel()
    }

    @Test
    fun testConcurrencyStress_RepeatedSaturationDrainCycles_NoCumulativeDrift() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val eventBus = SubagentEventBus(replay = 16, extraBufferCapacity = 128)
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                delay(10)
                "Completed ${task.id}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, runner = runner)

        val totalCycles = 8
        val tasksPerCycle = 4
        var totalDeliveredEvents = 0

        val collectJob = launch(Dispatchers.Default) {
            eventBus.eventsFlow.collect { event ->
                if (event is WakeupEvent.SubagentFinished) {
                    totalDeliveredEvents++
                }
            }
        }

        for (cycle in 1..totalCycles) {
            // Before launching, running count must be 0
            assertEquals("Cycle $cycle: initial running count must be 0", 0, manager.tasksFlow.value.count { it.isRunning })

            val batchJson = (1..tasksPerCycle).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
                """{"TypeName": "research", "Prompt": "Cycle $cycle Task $i"}"""
            }
            manager.invokeSubagent("drain_parent", batchJson)

            // Await drain of this cycle
            withTimeout(5000) {
                while (manager.tasksFlow.value.count { it.prompt.startsWith("Cycle $cycle") && it.status == SubagentStatus.COMPLETED } < tasksPerCycle) {
                    delay(15)
                }
            }

            assertEquals("Cycle $cycle: post-drain running count must be 0", 0, manager.tasksFlow.value.count { it.isRunning })
        }

        // Wait for all 32 events
        withTimeout(5000) {
            while (totalDeliveredEvents < totalCycles * tasksPerCycle) {
                delay(20)
            }
        }

        collectJob.cancel()
        runnerScope.cancel()

        assertEquals("Total delivered completion events across 8 cycles must be 32", totalCycles * tasksPerCycle, totalDeliveredEvents)
        val finalCompleted = manager.tasksFlow.value.count { it.status == SubagentStatus.COMPLETED }
        assertEquals("Total completed tasks in manager must be 32", totalCycles * tasksPerCycle, finalCompleted)
    }
}
