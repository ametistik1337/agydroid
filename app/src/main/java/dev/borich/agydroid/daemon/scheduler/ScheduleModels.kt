package dev.borich.agydroid.daemon.scheduler

import java.util.UUID

enum class ScheduleTaskType {
    ONE_SHOT_TIMER,
    RECURRING_CRON
}

enum class ScheduleTaskStatus {
    ACTIVE,
    COMPLETED,
    CANCELLED,
    FAILED
}

data class ScheduleArgs(
    val prompt: String,
    val durationSeconds: Long? = null,
    val cronExpression: String? = null,
    val timerCondition: String? = null, // "never", "any", or <sender-id>
    val maxIterations: Int? = null,
    val isDaemon: Boolean = false,
    val exactTiming: Boolean = false
)

data class ScheduledTask(
    val id: String = "task-${UUID.randomUUID().toString().substring(0, 8)}",
    val conversationId: String,
    val type: ScheduleTaskType,
    val prompt: String,
    val durationSeconds: Long? = null,
    val cronExpression: String? = null,
    val timerCondition: String = "never",
    val maxIterations: Int? = null,
    val isDaemon: Boolean = false,
    val exactTiming: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    var targetTimeEpochMs: Long,
    var iterationCount: Int = 0,
    var status: ScheduleTaskStatus = ScheduleTaskStatus.ACTIVE,
    var cancellationReason: String? = null
)

interface ScheduleManager {
    suspend fun schedule(conversationId: String, args: ScheduleArgs): String
    suspend fun cancel(taskId: String): Boolean
    fun listTasks(conversationId: String): List<ScheduledTask>
    fun getTask(taskId: String): ScheduledTask?
    fun onMessageReceived(senderId: String): List<String>
}
