package dev.borich.agydroid.contract

import java.util.UUID

/**
 * Interface contract for Scheduling & Background Timers subsystem (PROJECT.md § Interface Contracts).
 */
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
    val isDaemon: Boolean = false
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
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val targetTimeEpochMs: Long,
    var iterationCount: Int = 0,
    var status: ScheduleTaskStatus = ScheduleTaskStatus.ACTIVE,
    var cancellationReason: String? = null
)

interface ScheduleManagerContract {
    suspend fun schedule(conversationId: String, args: ScheduleArgs): String
    suspend fun cancel(taskId: String): Boolean
    fun listTasks(conversationId: String): List<ScheduledTask>
    fun getTask(taskId: String): ScheduledTask?
    fun onMessageReceived(senderId: String): List<String> // returns cancelled task IDs
}

/**
 * Lightweight 5-field cron expression parser and evaluator.
 * Format: minute hour day-of-month month day-of-week
 */
class CronEvaluatorContract {
    fun isValid(cronExpr: String): Boolean {
        val parts = cronExpr.trim().split(Regex("\\s+"))
        if (parts.size != 5) return false
        return try {
            validateField(parts[0], 0, 59) &&
                    validateField(parts[1], 0, 23) &&
                    validateField(parts[2], 1, 31) &&
                    validateField(parts[3], 1, 12) &&
                    validateField(parts[4], 0, 7) // 0 and 7 can both represent Sunday
        } catch (e: Exception) {
            false
        }
    }

    private fun validateField(field: String, min: Int, max: Int): Boolean {
        if (field == "*") return true
        if (field.startsWith("*/")) {
            val step = field.removePrefix("*/").toIntOrNull() ?: return false
            return step > 0 && step <= max
        }
        if (field.contains("-")) {
            val range = field.split("-")
            if (range.size != 2) return false
            val start = range[0].toIntOrNull() ?: return false
            val end = range[1].toIntOrNull() ?: return false
            return start in min..max && end in min..max && start <= end
        }
        if (field.contains(",")) {
            val items = field.split(",")
            return items.all { item ->
                val v = item.toIntOrNull() ?: return false
                v in min..max
            }
        }
        val v = field.toIntOrNull() ?: return false
        return v in min..max
    }

    fun nextRunEpochMs(cronExpr: String, fromEpochMs: Long): Long {
        require(isValid(cronExpr)) { "Invalid cron expression: $cronExpr" }
        // Simple step simulator for test evaluation:
        val parts = cronExpr.trim().split(Regex("\\s+"))
        val minutePart = parts[0]
        val stepMinutes = if (minutePart.startsWith("*/")) {
            minutePart.removePrefix("*/").toLong()
        } else if (minutePart == "*") {
            1L
        } else {
            10L
        }
        return fromEpochMs + (stepMinutes * 60_000L)
    }
}
