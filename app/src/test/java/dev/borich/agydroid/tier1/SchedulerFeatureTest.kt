package dev.borich.agydroid.tier1

import dev.borich.agydroid.contract.CronEvaluatorContract
import dev.borich.agydroid.contract.ScheduleArgs
import dev.borich.agydroid.contract.ScheduleTaskStatus
import dev.borich.agydroid.contract.ScheduleTaskType
import dev.borich.agydroid.harness.SchedulerHarness
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Tier 1: Feature Coverage Tests for Requirement R3 / Feature F24 (Scheduling & Background Timers).
 */
class SchedulerFeatureTest {

    private lateinit var scheduler: SchedulerHarness
    private lateinit var cronEvaluator: CronEvaluatorContract

    @Before
    fun setUp() {
        scheduler = SchedulerHarness()
        cronEvaluator = CronEvaluatorContract()
    }

    @Test
    fun testOneShotTimer_RegistrationCalculatesTargetTime() = runTest {
        val before = System.currentTimeMillis()
        val result = scheduler.schedule(
            conversationId = "conv_sched_1",
            args = ScheduleArgs(
                prompt = "Check background task status",
                durationSeconds = 600L,
                timerCondition = "never"
            )
        )
        val after = System.currentTimeMillis()

        assertTrue(result.contains("Scheduled timer for 600s"))
        val tasks = scheduler.listTasks("conv_sched_1")
        assertEquals(1, tasks.size)

        val task = tasks.first()
        assertEquals(ScheduleTaskType.ONE_SHOT_TIMER, task.type)
        assertEquals(ScheduleTaskStatus.ACTIVE, task.status)
        assertEquals(600L, task.durationSeconds)
        assertTrue(task.targetTimeEpochMs >= before + 600_000L)
        assertTrue(task.targetTimeEpochMs <= after + 600_000L)
    }

    @Test
    fun testCronParser_ValidatesStandard5FieldExpressions() {
        assertTrue(cronEvaluator.isValid("*/5 * * * *"))
        assertTrue(cronEvaluator.isValid("0 9 * * *"))
        assertTrue(cronEvaluator.isValid("0 0 1 1 *"))
        assertTrue(cronEvaluator.isValid("15,30,45 * * * *"))
        assertTrue(cronEvaluator.isValid("0 12 * * 1-5"))

        assertFalse(cronEvaluator.isValid("* * * *")) // only 4 fields
        assertFalse(cronEvaluator.isValid("* * * * * *")) // 6 fields
        assertFalse(cronEvaluator.isValid("60 * * * *")) // minute > 59
        assertFalse(cronEvaluator.isValid("* 25 * * *")) // hour > 23
        assertFalse(cronEvaluator.isValid("*/0 * * * *")) // step 0
    }

    @Test
    fun testTimerCondition_AnyCancelsOnAnyMessage() = runTest {
        scheduler.schedule(
            conversationId = "conv_cond_1",
            args = ScheduleArgs(
                prompt = "Wait for any agent",
                durationSeconds = 300L,
                timerCondition = "any"
            )
        )

        val task = scheduler.listTasks("conv_cond_1").first()
        assertEquals(ScheduleTaskStatus.ACTIVE, task.status)

        // Incoming message from any sender
        val cancelled = scheduler.onMessageReceived("subagent_random_123")
        assertEquals(listOf(task.id), cancelled)

        val updatedTask = scheduler.getTask(task.id)!!
        assertEquals(ScheduleTaskStatus.CANCELLED, updatedTask.status)
        assertTrue(updatedTask.cancellationReason!!.contains("condition (any) met"))
    }

    @Test
    fun testTimerCondition_SpecificSenderCancelsOnlyOnMatch() = runTest {
        scheduler.schedule(
            conversationId = "conv_cond_2",
            args = ScheduleArgs(
                prompt = "Wait for specific subagent",
                durationSeconds = 300L,
                timerCondition = "subagent_target_999"
            )
        )

        val task = scheduler.listTasks("conv_cond_2").first()

        // Message from another sender should NOT cancel
        val uncancelled = scheduler.onMessageReceived("subagent_other")
        assertTrue(uncancelled.isEmpty())
        assertEquals(ScheduleTaskStatus.ACTIVE, scheduler.getTask(task.id)!!.status)

        // Message from expected sender DOES cancel
        val cancelled = scheduler.onMessageReceived("subagent_target_999")
        assertEquals(listOf(task.id), cancelled)
        assertEquals(ScheduleTaskStatus.CANCELLED, scheduler.getTask(task.id)!!.status)
    }

    @Test
    fun testTimerCondition_NeverIgnoresAllMessages() = runTest {
        scheduler.schedule(
            conversationId = "conv_cond_3",
            args = ScheduleArgs(
                prompt = "Unconditional wait",
                durationSeconds = 120L,
                timerCondition = "never"
            )
        )
        val task = scheduler.listTasks("conv_cond_3").first()

        scheduler.onMessageReceived("subagent_1")
        scheduler.onMessageReceived("task_2")
        assertEquals(ScheduleTaskStatus.ACTIVE, scheduler.getTask(task.id)!!.status)
    }

    @Test
    fun testValidation_DurationAndCronAreMutuallyExclusive() = runTest {
        try {
            scheduler.schedule(
                conversationId = "conv_val_1",
                args = ScheduleArgs(
                    prompt = "Invalid mixed args",
                    durationSeconds = 60L,
                    cronExpression = "*/5 * * * *"
                )
            )
            fail("Must throw IllegalArgumentException when both duration and cron provided")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("mutually exclusive"))
        }
    }

    @Test
    fun testValidation_TimerConditionCannotBeUsedWithCron() = runTest {
        try {
            scheduler.schedule(
                conversationId = "conv_val_2",
                args = ScheduleArgs(
                    prompt = "Invalid cron condition",
                    cronExpression = "0 9 * * *",
                    timerCondition = "any"
                )
            )
            fail("Must throw IllegalArgumentException for TimerCondition on cron")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("TimerCondition cannot be used with CronExpression"))
        }
    }

    @Test
    fun testValidation_OverlappingTimerConflictDetection() = runTest {
        scheduler.schedule(
            conversationId = "conv_overlap",
            args = ScheduleArgs(
                prompt = "Timer 1",
                durationSeconds = 100L,
                timerCondition = "worker_alpha"
            )
        )

        try {
            scheduler.schedule(
                conversationId = "conv_overlap",
                args = ScheduleArgs(
                    prompt = "Timer 2 conflicting",
                    durationSeconds = 200L,
                    timerCondition = "worker_alpha"
                )
            )
            fail("Must reject overlapping timer with same condition")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("conflicting early termination condition"))
        }
    }

    @Test
    fun testCronRecurringExecution_MaxIterationsLimit() = runTest {
        val result = scheduler.schedule(
            conversationId = "conv_cron_iter",
            args = ScheduleArgs(
                prompt = "Health check",
                cronExpression = "*/5 * * * *",
                maxIterations = 2
            )
        )
        assertTrue(result.contains("Successfully scheduled cron job"))

        val task = scheduler.listTasks("conv_cron_iter").first()

        // Iteration 1
        val trig1 = scheduler.triggerTimer(task.id)
        assertNotNull(trig1)
        assertTrue(trig1!!.contains("iteration 1"))
        assertEquals(ScheduleTaskStatus.ACTIVE, scheduler.getTask(task.id)!!.status)

        // Iteration 2 (Final)
        val trig2 = scheduler.triggerTimer(task.id)
        assertNotNull(trig2)
        assertTrue(trig2!!.contains("completed after 2 iterations"))
        assertEquals(ScheduleTaskStatus.COMPLETED, scheduler.getTask(task.id)!!.status)
    }

    @Test
    fun testTimerTrigger_HighPriorityPromptInjectionFormatting() = runTest {
        scheduler.schedule(
            conversationId = "conv_inject",
            args = ScheduleArgs(
                prompt = "Wakeup agent and inspect deployment",
                durationSeconds = 45L
            )
        )
        val task = scheduler.listTasks("conv_inject").first()

        val prompt = scheduler.triggerTimer(task.id)!!
        assertTrue(prompt.contains("Scheduled timer of 45s"))
        assertTrue(prompt.contains(task.id))
        assertTrue(prompt.contains("Wakeup agent and inspect deployment"))
        assertEquals(1, scheduler.getInjectedPrompts().size)
    }
}
