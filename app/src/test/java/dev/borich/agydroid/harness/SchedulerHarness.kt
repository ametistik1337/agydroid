package dev.borich.agydroid.harness

import dev.borich.agydroid.contract.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory test harness simulating Scheduling & Background Timers Subsystem (Feature F24).
 */
class SchedulerHarness : ScheduleManagerContract {

    private val tasks = ConcurrentHashMap<String, ScheduledTask>()
    private val cronEvaluator = CronEvaluatorContract()
    private val injectedPrompts = mutableListOf<String>()

    override suspend fun schedule(conversationId: String, args: ScheduleArgs): String {
        require(args.prompt.isNotBlank()) { "Prompt is required" }

        // Mutual exclusivity checks
        if (args.durationSeconds != null && args.cronExpression != null) {
            throw IllegalArgumentException("DurationSeconds and CronExpression are mutually exclusive")
        }
        if (args.durationSeconds == null && args.cronExpression == null) {
            throw IllegalArgumentException("Either DurationSeconds or CronExpression must be provided")
        }

        if (args.durationSeconds != null) {
            if (args.maxIterations != null) {
                throw IllegalArgumentException("MaxIterations cannot be used with DurationSeconds")
            }
            if (args.isDaemon) {
                throw IllegalArgumentException("IsDaemon cannot be true for one-shot timer")
            }
            val cond = args.timerCondition ?: "never"
            validateTimerCondition(cond, conversationId)

            val dur = args.durationSeconds ?: 0L
            val targetTime = System.currentTimeMillis() + (dur * 1000L)
            val taskId = "task-${UUID.randomUUID().toString().substring(0, 8)}"

            val task = ScheduledTask(
                id = taskId,
                conversationId = conversationId,
                type = ScheduleTaskType.ONE_SHOT_TIMER,
                prompt = args.prompt,
                durationSeconds = args.durationSeconds,
                timerCondition = cond,
                targetTimeEpochMs = targetTime,
                status = ScheduleTaskStatus.ACTIVE
            )
            tasks[taskId] = task
            return "Scheduled timer for ${args.durationSeconds}s (task \"$taskId\"). Condition: $cond."
        } else {
            // Cron schedule
            val cronExpr = args.cronExpression!!
            if (!cronEvaluator.isValid(cronExpr)) {
                throw IllegalArgumentException("Invalid CronExpression: $cronExpr")
            }
            if (args.timerCondition != null && args.timerCondition != "never") {
                throw IllegalArgumentException("TimerCondition cannot be used with CronExpression")
            }

            val targetTime = cronEvaluator.nextRunEpochMs(cronExpr, System.currentTimeMillis())
            val taskId = "task-${UUID.randomUUID().toString().substring(0, 8)}"

            val task = ScheduledTask(
                id = taskId,
                conversationId = conversationId,
                type = ScheduleTaskType.RECURRING_CRON,
                prompt = args.prompt,
                cronExpression = cronExpr,
                maxIterations = args.maxIterations,
                isDaemon = args.isDaemon,
                targetTimeEpochMs = targetTime,
                status = ScheduleTaskStatus.ACTIVE
            )
            tasks[taskId] = task
            return "Successfully scheduled cron job.\nTask ID: $taskId\nCron Expression: $cronExpr"
        }
    }

    private fun validateTimerCondition(cond: String, conversationId: String) {
        if (cond == "never" || cond == "any") return
        // Must check overlapping timers with identical condition
        val existingOverlapping = tasks.values.any {
            it.status == ScheduleTaskStatus.ACTIVE &&
                    it.conversationId == conversationId &&
                    it.timerCondition == cond
        }
        if (existingOverlapping) {
            throw IllegalStateException("Schedule task already has a conflicting early termination condition for '$cond'")
        }
    }

    override suspend fun cancel(taskId: String): Boolean {
        val task = tasks[taskId] ?: return false
        if (task.status == ScheduleTaskStatus.ACTIVE) {
            tasks[taskId] = task.copy(
                status = ScheduleTaskStatus.CANCELLED,
                cancellationReason = "Manually cancelled"
            )
            return true
        }
        return false
    }

    override fun listTasks(conversationId: String): List<ScheduledTask> {
        return tasks.values.filter { it.conversationId == conversationId }
    }

    override fun onMessageReceived(senderId: String): List<String> {
        val cancelledTaskIds = mutableListOf<String>()
        for ((id, task) in tasks) {
            if (task.status == ScheduleTaskStatus.ACTIVE && task.type == ScheduleTaskType.ONE_SHOT_TIMER) {
                if (task.timerCondition == "any" || task.timerCondition == senderId) {
                    tasks[id] = task.copy(
                        status = ScheduleTaskStatus.CANCELLED,
                        cancellationReason = "Timer cancelled early: condition (${task.timerCondition}) met by message from $senderId"
                    )
                    cancelledTaskIds.add(id)
                }
            }
        }
        return cancelledTaskIds
    }

    /**
     * Simulates alarm trigger / timer expiration.
     */
    fun triggerTimer(taskId: String): String? {
        val task = tasks[taskId] ?: return null
        if (task.status != ScheduleTaskStatus.ACTIVE) return null

        return if (task.type == ScheduleTaskType.ONE_SHOT_TIMER) {
            tasks[taskId] = task.copy(status = ScheduleTaskStatus.COMPLETED)
            val injection = "Scheduled timer of ${task.durationSeconds}s (task \"${task.id}\") has expired.\n\n${task.prompt}"
            injectedPrompts.add(injection)
            injection
        } else {
            val count = task.iterationCount + 1
            val maxIter = task.maxIterations
            if (maxIter != null && count >= maxIter) {
                tasks[taskId] = task.copy(iterationCount = count, status = ScheduleTaskStatus.COMPLETED)
                val injection = "[task-${task.id}] Cron schedule completed after $count iterations."
                injectedPrompts.add(injection)
                injection
            } else {
                val nextTarget = cronEvaluator.nextRunEpochMs(task.cronExpression!!, System.currentTimeMillis())
                tasks[taskId] = task.copy(iterationCount = count, targetTimeEpochMs = nextTarget)
                val injection = "[task-${task.id}] Cron triggered (iteration $count).\n\n${task.prompt}"
                injectedPrompts.add(injection)
                injection
            }
        }
    }

    override fun getTask(taskId: String): ScheduledTask? = tasks[taskId]
    fun getInjectedPrompts(): List<String> = injectedPrompts.toList()
}
