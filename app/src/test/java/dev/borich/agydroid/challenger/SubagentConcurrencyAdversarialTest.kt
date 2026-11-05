package dev.borich.agydroid.challenger

import dev.borich.agydroid.daemon.subagents.*
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Empirical Adversarial Test Suite for Milestone M6:
 * Concurrency, Recursive Nesting Limits, Sudden Cancellation, Semaphore Permits, and Race Conditions.
 *
 * Targets:
 * - DefaultSubagentManager
 * - SubagentTaskRunner
 * - SubagentEventBus
 * - Concurrency Semaphore & Max Permitted Tasks (4)
 * - Max Nesting Depth (3)
 */
class SubagentConcurrencyAdversarialTest {

    private lateinit var eventBus: SubagentEventBus
    private lateinit var registry: SubagentRegistry

    @Before
    fun setUp() {
        eventBus = SubagentEventBus()
        registry = SubagentRegistry()
    }

    // =========================================================================
    // Area 1: Rapid Concurrent Spawning & Semaphore Concurrency Limits (Max 4)
    // =========================================================================

    @Test
    fun testRapidSpawning_BatchInvocation_RejectsExcessBeyond4() = runTest {
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Generate JSON with 12 subagents in a single batch
        val batchJson = (1..12).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"typeName": "research", "prompt": "Task $i", "runAsTask": false}"""
        }

        try {
            manager.invokeSubagent("parent_batch", batchJson)
            fail("Expected IllegalStateException due to concurrency limit exceeding 4")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Exception message should indicate max concurrent subagent limit reached: ${e.message}",
                e.message!!.contains("Max concurrent subagent limit reached")
            )
        }

        // Exactly 4 tasks must have been spawned before rejecting the 5th
        val runningTasks = manager.tasksFlow.value.filter { it.isRunning }
        assertEquals("Exactly 4 tasks should be registered as running", 4, runningTasks.size)
    }

    @Test
    fun testRapidSpawning_ParallelCoroutines_EnforcesMax4ConcurrentlyExecuting() = runBlocking(Dispatchers.Default) {
        val activeExecutions = AtomicInteger(0)
        val peakExecutions = AtomicInteger(0)
        val completedCount = AtomicInteger(0)
        val rejectedCount = AtomicInteger(0)

        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                val current = activeExecutions.incrementAndGet()
                peakExecutions.updateAndGet { maxOf(it, current) }
                delay(50) // simulate work
                activeExecutions.decrementAndGet()
                completedCount.incrementAndGet()
                "Result for ${task.id}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Launch 20 concurrent coroutines attempting to spawn subagents
        val jobs = (1..20).map { i ->
            launch {
                try {
                    manager.invokeSubagent("root_parallel", """{"typeName": "research", "prompt": "Parallel $i"}""")
                } catch (e: IllegalStateException) {
                    rejectedCount.incrementAndGet()
                }
            }
        }
        jobs.joinAll()

        // Wait for all spawned tasks to finish
        withTimeout(5000) {
            while (completedCount.get() + rejectedCount.get() < 20) {
                delay(20)
            }
        }

        runnerScope.cancel()

        assertTrue(
            "Peak concurrently executing tasks must never exceed 4! Peak was: ${peakExecutions.get()}",
            peakExecutions.get() <= 4
        )
        assertTrue("At least some tasks should have been rejected or queued", rejectedCount.get() > 0 || completedCount.get() == 20)
        assertEquals("Total accounted tasks must equal 20", 20, completedCount.get() + rejectedCount.get())
    }

    @Test
    fun testPermitReclamation_AfterBatchCompletion_PermitsAvailableForSubsequentBatches() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                delay(30)
                "Completed: ${task.prompt}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Run 3 sequential cycles of 4 concurrent tasks
        for (cycle in 1..3) {
            val batch = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
                """{"typeName": "research", "prompt": "Cycle $cycle Task $i"}"""
            }
            manager.invokeSubagent("parent_cycle_$cycle", batch)

            // Wait for all 4 in this cycle to complete
            withTimeout(3000) {
                while (manager.tasksFlow.value.count { it.parentConversationId == "parent_cycle_$cycle" && it.status == SubagentStatus.COMPLETED } < 4) {
                    delay(20)
                }
            }

            val runningCount = manager.tasksFlow.value.count { it.isRunning }
            assertEquals("Cycle $cycle: All tasks should be completed with 0 running", 0, runningCount)
        }

        val totalCompleted = manager.tasksFlow.value.count { it.status == SubagentStatus.COMPLETED }
        assertEquals("Total completed tasks across 3 cycles must be 12", 12, totalCompleted)
        runnerScope.cancel()
    }

    // =========================================================================
    // Area 2: Deep Recursive Nesting & Limit Enforcement (Max Depth 3)
    // =========================================================================

    @Test
    fun testRecursiveNesting_ExactDepthBoundaryEnforcement() = runTest {
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ -> "done" }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Depth 0: Root session -> spawn Level 1
        manager.invokeSubagent("root_sess", """[{"typeName": "research", "prompt": "L1", "runAsTask": false}]""")
        val l1Task = manager.tasksFlow.value.first { it.parentConversationId == "root_sess" }
        assertEquals(1, runner.calculateNestingDepth(l1Task.conversationId, manager.tasksFlow.value))

        // Depth 1: Level 1 -> spawn Level 2
        manager.invokeSubagent(l1Task.conversationId, """[{"typeName": "research", "prompt": "L2", "runAsTask": false}]""")
        val l2Task = manager.tasksFlow.value.first { it.parentConversationId == l1Task.conversationId }
        assertEquals(2, runner.calculateNestingDepth(l2Task.conversationId, manager.tasksFlow.value))

        // Depth 2: Level 2 -> spawn Level 3
        manager.invokeSubagent(l2Task.conversationId, """[{"typeName": "research", "prompt": "L3", "runAsTask": false}]""")
        val l3Task = manager.tasksFlow.value.first { it.parentConversationId == l2Task.conversationId }
        assertEquals(3, runner.calculateNestingDepth(l3Task.conversationId, manager.tasksFlow.value))

        // Depth 3: Level 3 -> spawn Level 4 must THROW IllegalStateException!
        try {
            manager.invokeSubagent(l3Task.conversationId, """[{"typeName": "research", "prompt": "L4", "runAsTask": false}]""")
            fail("Spawning at depth 3 (creating depth 4) must throw IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Exception message must mention nesting depth exceeded: ${e.message}",
                e.message!!.contains("Maximum subagent nesting depth (3) exceeded")
            )
        }

        // Verify task count is still 3 (Level 4 was not registered)
        assertEquals(3, manager.tasksFlow.value.size)
    }

    @Test
    fun testRecursiveNesting_AdversarialDepths_ConsistentlyBlocked() = runTest {
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Build a chain of 3
        manager.invokeSubagent("root", """[{"typeName": "research", "prompt": "1", "runAsTask": false}]""")
        val c1 = manager.tasksFlow.value.first { it.parentConversationId == "root" }.conversationId

        manager.invokeSubagent(c1, """[{"typeName": "research", "prompt": "2", "runAsTask": false}]""")
        val c2 = manager.tasksFlow.value.first { it.parentConversationId == c1 }.conversationId

        manager.invokeSubagent(c2, """[{"typeName": "research", "prompt": "3", "runAsTask": false}]""")
        val c3 = manager.tasksFlow.value.first { it.parentConversationId == c2 }.conversationId

        // Attempt multiple variations of depth > 3
        val variations = listOf(
            """{"typeName": "research", "prompt": "Depth 4 single object"}""",
            """[{"typeName": "research", "prompt": "Depth 4 array single"}]""",
            """{"subagents": [{"typeName": "research", "prompt": "Depth 4 wrapped"}]}"""
        )

        for ((idx, json) in variations.withIndex()) {
            try {
                manager.invokeSubagent(c3, json)
                fail("Variation $idx: Must throw IllegalStateException on depth violation")
            } catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("Maximum subagent nesting depth"))
            }
        }
    }

    @Test
    fun testRecursiveNesting_SiblingTrees_DoNotInheritDepthAcrossBranches() = runTest {
        val testScope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = SubagentTaskRunner(
            scope = testScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Branch A
        manager.invokeSubagent("root", """[{"typeName": "research", "prompt": "A1", "runAsTask": false}]""")
        val a1 = manager.tasksFlow.value.first { it.prompt == "A1" }.conversationId

        manager.invokeSubagent(a1, """[{"typeName": "research", "prompt": "A2", "runAsTask": false}]""")
        val a2 = manager.tasksFlow.value.first { it.prompt == "A2" }.conversationId

        // Depth of A2 is 2
        assertEquals(2, runner.calculateNestingDepth(a2, manager.tasksFlow.value))

        // Branch B from root
        manager.invokeSubagent("root", """[{"typeName": "research", "prompt": "B1", "runAsTask": false}]""")
        val b1 = manager.tasksFlow.value.first { it.prompt == "B1" }.conversationId

        // Depth of B1 is 1 (not 2 or 3, independent of A branch!)
        assertEquals(1, runner.calculateNestingDepth(b1, manager.tasksFlow.value))

        // B1 can spawn B2 (depth 2)
        val b2Res = manager.invokeSubagent(b1, """[{"typeName": "research", "prompt": "B2", "runAsTask": false}]""")
        assertTrue(b2Res.contains("Launched research"))
        val b2 = manager.tasksFlow.value.first { it.prompt == "B2" }.conversationId
        assertEquals(2, runner.calculateNestingDepth(b2, manager.tasksFlow.value))
    }

    // =========================================================================
    // Area 3: Sudden Task Cancellation & Semaphore Permit Reclamation
    // =========================================================================

    @Test
    fun testSuddenCancellation_ActiveTask_AbortsCleanlyAndFreesPermit() = runBlocking(Dispatchers.Default) {
        val holdLatches = List(4) { CountDownLatch(1) }
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                val index = task.prompt.filter { it.isDigit() }.toIntOrNull() ?: 0
                if (index in 0..3) {
                    holdLatches[index].await(10, TimeUnit.SECONDS)
                }
                "Finished ${task.id}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Spawn 4 tasks holding the permits
        val batchJson = (0..3).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"typeName": "research", "prompt": "BlockingTask $i"}"""
        }
        manager.invokeSubagent("root_cancel", batchJson)

        // Wait until all 4 tasks are active
        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.isRunning } < 4) {
                delay(20)
            }
        }
        assertEquals(4, manager.tasksFlow.value.count { it.isRunning })

        // Attempting to launch a 5th task must fail
        try {
            manager.invokeSubagent("root_cancel", """{"typeName": "research", "prompt": "Task 5"}""")
            fail("Expected IllegalStateException due to 4 tasks running")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Max concurrent subagent limit reached"))
        }

        // Cancel Task 0
        val task0 = manager.tasksFlow.value.first { it.prompt.contains("BlockingTask 0") }
        manager.cancelSubagent(task0.id)

        // Verify Task 0 transitions to CANCELLED
        withTimeout(2000) {
            while (manager.getTask(task0.id)?.status != SubagentStatus.CANCELLED) {
                delay(20)
            }
        }
        val cancelledTask = manager.getTask(task0.id)!!
        assertEquals(SubagentStatus.CANCELLED, cancelledTask.status)
        assertFalse(cancelledTask.isRunning)
        assertFalse(runner.isTaskActive(task0.id))

        // Permit is now freed: Spawning Task 5 should now succeed!
        val task5Result = manager.invokeSubagent("root_cancel", """{"typeName": "research", "prompt": "Task 5 (Freed slot)"}""")
        assertTrue(task5Result.contains("Launched research as task-"))

        // Unblock remaining latches
        holdLatches.forEach { it.countDown() }

        // Wait for remaining tasks to complete or finish
        withTimeout(3000) {
            while (manager.tasksFlow.value.any { it.isRunning && !it.prompt.contains("Task 5") }) {
                delay(20)
            }
        }

        runnerScope.cancel()
    }

    @Test
    fun testSuddenCancellation_ManageSubagentsKillAll_FreesAllPermits() = runBlocking(Dispatchers.Default) {
        val holdLatch = CountDownLatch(1)
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                holdLatch.await(10, TimeUnit.SECONDS)
                "Done"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Spawn 4 tasks
        val batchJson = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"typeName": "research", "prompt": "KillAllTask $i"}"""
        }
        manager.invokeSubagent("root_kill_all", batchJson)

        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.isRunning } < 4) {
                delay(20)
            }
        }

        // Issue kill_all
        val killOutput = manager.manageSubagents("root_kill_all", "kill_all", emptyList())
        assertTrue(killOutput.contains("Terminated 4 subagents"))

        // All 4 tasks must be CANCELLED and isRunning == false
        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.status == SubagentStatus.CANCELLED } < 4) {
                delay(20)
            }
        }
        assertEquals(0, manager.tasksFlow.value.count { it.isRunning })

        // Now all 4 permits must be reusable: launch 4 brand new tasks
        holdLatch.countDown() // release latch so new tasks don't hang
        val newBatch = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"typeName": "research", "prompt": "NewBatch $i"}"""
        }
        val launchResult = manager.invokeSubagent("root_kill_all", newBatch)
        assertTrue(launchResult.contains("NewBatch 1") || launchResult.contains("Launched research"))

        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.prompt.startsWith("NewBatch") && it.status == SubagentStatus.COMPLETED } < 4) {
                delay(20)
            }
        }
        assertEquals(4, manager.tasksFlow.value.count { it.prompt.startsWith("NewBatch") && it.status == SubagentStatus.COMPLETED })

        runnerScope.cancel()
    }

    // =========================================================================
    // Area 4: Race Conditions & Stress (Concurrent Cancel, KillAll, Completion)
    // =========================================================================

    @Test
    fun testRaceCondition_ConcurrentCancelAndNormalCompletion_NoDeadlockOrLeak() = runBlocking(Dispatchers.Default) {
        val iterations = 50
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { task, _ ->
                // Variable micro-delay to interleave with cancel
                delay((1..15).random().toLong())
                "Completed: ${task.id}"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        for (i in 1..iterations) {
            val res = manager.invokeSubagent("root_race", """{"typeName": "research", "prompt": "RaceTask $i"}""")
            val taskId = res.substringAfter("Launched research as ").substringBefore(" (conversation:")

            // Concurrently fire cancelSubagent
            val cancelJob = launch(Dispatchers.Default) {
                delay((1..15).random().toLong())
                manager.cancelSubagent(taskId)
            }
            cancelJob.join()

            // Wait for terminal state
            withTimeout(3000) {
                while (manager.getTask(taskId)?.status?.isTerminal != true) {
                    delay(10)
                }
            }

            val task = manager.getTask(taskId)!!
            assertTrue(
                "Task $taskId must reach terminal state (COMPLETED or CANCELLED), actual: ${task.status}",
                task.status == SubagentStatus.COMPLETED || task.status == SubagentStatus.CANCELLED
            )
            assertFalse("Task $taskId must not remain running", task.isRunning)
        }

        // After 50 raced tasks, verify Semaphore permits are 100% intact by running 4 tasks
        val finalBatch = (1..4).joinToString(separator = ",", prefix = "[", postfix = "]") { i ->
            """{"typeName": "research", "prompt": "FinalPermitCheck $i"}"""
        }
        manager.invokeSubagent("root_race", finalBatch)
        withTimeout(3000) {
            while (manager.tasksFlow.value.count { it.prompt.startsWith("FinalPermitCheck") && it.status == SubagentStatus.COMPLETED } < 4) {
                delay(20)
            }
        }
        assertEquals(4, manager.tasksFlow.value.count { it.prompt.startsWith("FinalPermitCheck") && it.status == SubagentStatus.COMPLETED })

        runnerScope.cancel()
    }

    @Test
    fun testRaceCondition_ConcurrentKillAllAndSpawn_MaintainsIntegrity() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val isRunning = AtomicBoolean(true)
        val spawnCount = AtomicInteger(0)
        val killCount = AtomicInteger(0)

        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                delay((5..20).random().toLong())
                "Simulated payload"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        // Thread 1: Rapid spawner
        val spawner = launch(Dispatchers.Default) {
            while (isRunning.get()) {
                try {
                    val count = spawnCount.incrementAndGet()
                    manager.invokeSubagent("stress_parent", """{"typeName": "research", "prompt": "Stress $count"}""")
                } catch (_: IllegalStateException) {
                    // Saturated, expected
                }
                delay(5)
            }
        }

        // Thread 2: Rapid killer
        val killer = launch(Dispatchers.Default) {
            while (isRunning.get()) {
                delay(15)
                manager.manageSubagents("stress_parent", "kill_all", emptyList())
                killCount.incrementAndGet()
            }
        }

        // Thread 3: State reader
        val reader = launch(Dispatchers.Default) {
            while (isRunning.get()) {
                assertNotNull(manager.tasksFlow.value)
                val listOut = manager.manageSubagents("stress_parent", "list", emptyList())
                assertNotNull(listOut)
                delay(10)
            }
        }

        // Run stress for 1500ms
        delay(1500)
        isRunning.set(false)
        spawner.join()
        killer.join()
        reader.join()

        // Clean up any remaining running tasks
        manager.manageSubagents("stress_parent", "kill_all", emptyList())
        withTimeout(3000) {
            while (manager.tasksFlow.value.any { it.isRunning }) {
                delay(20)
            }
        }

        // Invariants check: all tasks must be terminal, no corrupt statuses
        val allTasks = manager.tasksFlow.value
        assertTrue("Must have processed multiple tasks", allTasks.isNotEmpty())
        for (task in allTasks) {
            assertTrue("Task ${task.id} must be terminal, was ${task.status}", task.status.isTerminal)
            assertFalse("Task ${task.id} must not be running", task.isRunning)
        }

        runnerScope.cancel()
    }

    @Test
    fun testRaceCondition_DuplicateConcurrentCancels_AreIdempotent() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                delay(500)
                "Done"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        val res = manager.invokeSubagent("root_idempotent", """{"typeName": "research", "prompt": "CancelTarget"}""")
        val taskId = res.substringAfter("Launched research as ").substringBefore(" (conversation:")

        // Concurrently invoke cancelSubagent 20 times from 20 coroutines
        val cancels = (1..20).map {
            launch(Dispatchers.Default) {
                manager.cancelSubagent(taskId)
            }
        }
        cancels.joinAll()

        val task = manager.getTask(taskId)!!
        assertEquals(SubagentStatus.CANCELLED, task.status)
        assertFalse(task.isRunning)
        runnerScope.cancel()
    }

    @Test
    fun testRapidMessageSpam_DuringTaskExecution_DeliversAllWithoutCorruption() = runBlocking(Dispatchers.Default) {
        val runnerScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val runner = SubagentTaskRunner(
            scope = runnerScope,
            maxConcurrentTasks = 4,
            maxNestingDepth = 3,
            eventBus = eventBus,
            executor = { _, _ ->
                delay(200)
                "Done"
            }
        )
        val manager = DefaultSubagentManager(eventBus = eventBus, registry = registry, runner = runner)

        manager.invokeSubagent(
            "msg_parent",
            """[{"typeName": "research", "prompt": "Worker 1"}, {"typeName": "DeepCoder", "prompt": "Worker 2"}]"""
        )

        // Concurrently dispatch 200 messages to @children
        val msgJobs = (1..200).map { i ->
            launch(Dispatchers.Default) {
                manager.sendMessage("msg_parent", "@children", "Ping $i")
            }
        }
        msgJobs.joinAll()

        val children = manager.tasksFlow.value.filter { it.parentConversationId == "msg_parent" }
        assertEquals(2, children.size)

        for (child in children) {
            val msgs = manager.getMessages(child.conversationId)
            assertEquals("Child ${child.id} must receive all 200 broadcast messages", 200, msgs.size)
        }

        runnerScope.cancel()
    }
}
