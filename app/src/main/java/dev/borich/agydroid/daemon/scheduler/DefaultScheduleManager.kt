package dev.borich.agydroid.daemon.scheduler

import kotlinx.coroutines.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Standard production implementation of ScheduleManager coordinating background timers
 * and recurring cron jobs with reactive condition evaluation and wakeup notifications.
 */
class DefaultScheduleManager(
    val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val cronEvaluator: CronEvaluator = CronEvaluator(),
    private val onTrigger: (suspend (ScheduledTask, String) -> Unit)? = null
) : ScheduleManager {

    private val tasks = ConcurrentHashMap<String, ScheduledTask>()
    private val activeJobs = ConcurrentHashMap<String, Job>()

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
            if (args.durationSeconds <= 0) {
                throw IllegalArgumentException("DurationSeconds must be greater than 0")
            }
            if (args.maxIterations != null) {
                throw IllegalArgumentException("MaxIterations cannot be used with DurationSeconds")
            }
            if (args.isDaemon) {
                throw IllegalArgumentException("IsDaemon cannot be true for one-shot timer")
            }
            val cond = args.timerCondition ?: "never"
            validateTimerCondition(cond, conversationId)

            val targetTime = System.currentTimeMillis() + (args.durationSeconds * 1000L)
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

            val job = scope.launch {
                try {
                    delay(args.durationSeconds * 1000L)
                    val current = tasks[taskId]
                    if (current != null && current.status == ScheduleTaskStatus.ACTIVE) {
                        current.status = ScheduleTaskStatus.COMPLETED
                        current.iterationCount = 1
                        val notification = formatNotification(current.prompt)
                        onTrigger?.invoke(current, notification)
                    }
                } catch (ce: CancellationException) {
                    // Task cancelled
                } finally {
                    activeJobs.remove(taskId)
                }
            }
            activeJobs[taskId] = job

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
                exactTiming = args.exactTiming,
                targetTimeEpochMs = targetTime,
                status = ScheduleTaskStatus.ACTIVE
            )
            tasks[taskId] = task

            val job = scope.launch {
                try {
                    var iterations = 0
                    while (isActive) {
                        val current = tasks[taskId] ?: break
                        if (current.status != ScheduleTaskStatus.ACTIVE) break

                        val delayMs = (current.targetTimeEpochMs - System.currentTimeMillis()).coerceAtLeast(100L)
                        delay(delayMs)

                        iterations++
                        current.iterationCount = iterations
                        val notification = formatNotification(current.prompt)
                        onTrigger?.invoke(current, notification)

                        if (current.maxIterations != null && iterations >= current.maxIterations) {
                            current.status = ScheduleTaskStatus.COMPLETED
                            break
                        }

                        // Schedule next run
                        current.targetTimeEpochMs = cronEvaluator.nextRunEpochMs(cronExpr, System.currentTimeMillis())
                    }
                } catch (ce: CancellationException) {
                    // Cron cancelled
                } finally {
                    activeJobs.remove(taskId)
                }
            }
            activeJobs[taskId] = job

            return "Scheduled cron '$cronExpr' (task \"$taskId\")."
        }
    }

    private fun validateTimerCondition(cond: String, conversationId: String) {
        if (cond == "never") return
        val activeTimers = tasks.values.filter {
            it.conversationId == conversationId &&
            it.status == ScheduleTaskStatus.ACTIVE &&
            it.type == ScheduleTaskType.ONE_SHOT_TIMER
        }
        for (t in activeTimers) {
            if (t.timerCondition == "any" || t.timerCondition == cond) {
                throw IllegalArgumentException("Conflict: Overlapping active timer already listening on condition '${t.timerCondition}'")
            }
        }
    }

    override suspend fun cancel(taskId: String): Boolean {
        val task = tasks[taskId] ?: return false
        if (task.status == ScheduleTaskStatus.ACTIVE) {
            task.status = ScheduleTaskStatus.CANCELLED
            task.cancellationReason = "Cancelled manually"
            activeJobs.remove(taskId)?.cancel()
            return true
        }
        return false
    }

    override fun listTasks(conversationId: String): List<ScheduledTask> {
        return tasks.values.filter { it.conversationId == conversationId }
    }

    override fun getTask(taskId: String): ScheduledTask? = tasks[taskId]

    override fun onMessageReceived(senderId: String): List<String> {
        val cancelledTaskIds = mutableListOf<String>()
        for (task in tasks.values) {
            if (task.status == ScheduleTaskStatus.ACTIVE && task.type == ScheduleTaskType.ONE_SHOT_TIMER) {
                if (task.timerCondition == "any" || task.timerCondition == senderId) {
                    task.status = ScheduleTaskStatus.CANCELLED
                    task.cancellationReason = "Early terminated: condition (${task.timerCondition}) met by message from $senderId"
                    activeJobs.remove(task.id)?.cancel()
                    cancelledTaskIds.add(task.id)
                }
            }
        }
        return cancelledTaskIds
    }

    fun formatNotification(prompt: String): String {
        return "[Schedule Notification] $prompt"
    }
}
