package dev.borich.agydroid.daemon.subagents

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe event bus and task state coordinator for the Subagent Engine.
 * Provides SharedFlow<WakeupEvent> for reactive parent wakeups without busy polling
 * and StateFlow<List<SubagentTask>> for real-time UI task monitoring.
 */
class SubagentEventBus(
    replay: Int = 16,
    extraBufferCapacity: Int = 64
) {
    private val _eventsFlow = MutableSharedFlow<WakeupEvent>(
        replay = replay,
        extraBufferCapacity = extraBufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val eventsFlow: SharedFlow<WakeupEvent> = _eventsFlow.asSharedFlow()

    private val _tasksFlow = MutableStateFlow<List<SubagentTask>>(emptyList())
    val tasksFlow: StateFlow<List<SubagentTask>> = _tasksFlow.asStateFlow()

    private val activeTasks = ConcurrentHashMap<String, SubagentTask>()
    private val messageBoxes = ConcurrentHashMap<String, CopyOnWriteArrayList<String>>()
    private val taskLock = Any()

    /**
     * Emits a reactive wakeup event to resuming coroutines.
     */
    suspend fun emitEvent(event: WakeupEvent) {
        _eventsFlow.emit(event)
    }

    /**
     * Non-suspending atomic emission of a wakeup event.
     */
    fun tryEmitEvent(event: WakeupEvent): Boolean {
        return _eventsFlow.tryEmit(event)
    }

    /**
     * Updates an active task and notifies state flow subscribers.
     */
    fun updateTask(task: SubagentTask) {
        synchronized(taskLock) {
            activeTasks[task.id] = task
            publishTasksState()
        }
    }

    /**
     * Batch updates multiple tasks and notifies state flow subscribers.
     */
    fun updateTasks(tasks: List<SubagentTask>) {
        synchronized(taskLock) {
            for (task in tasks) {
                activeTasks[task.id] = task
            }
            publishTasksState()
        }
    }

    /**
     * Records task completion and dispatches WakeupEvent.SubagentFinished.
     */
    suspend fun emitSubagentFinished(
        taskId: String,
        typeName: String,
        parentConversationId: String,
        status: SubagentStatus,
        report: String
    ) {
        synchronized(taskLock) {
            val existing = activeTasks[taskId]
            if (existing != null) {
                activeTasks[taskId] = existing.copy(
                    status = status,
                    isRunning = false,
                    logs = existing.logs + listOf("Finished with status: $status"),
                    completedAt = System.currentTimeMillis()
                )
                publishTasksState()
            }
        }

        emitEvent(
            WakeupEvent.SubagentFinished(
                taskId = taskId,
                typeName = typeName,
                parentConversationId = parentConversationId,
                status = status,
                report = report
            )
        )
    }

    /**
     * Delivers an inter-agent message into the recipient's mailbox and emits WakeupEvent.MessageReceived.
     */
    suspend fun postMessage(
        senderConversationId: String,
        recipientConversationId: String,
        message: String
    ): WakeupEvent.MessageReceived {
        val box = messageBoxes.getOrPut(recipientConversationId) { CopyOnWriteArrayList() }
        box.add("From $senderConversationId: $message")

        val event = WakeupEvent.MessageReceived(
            senderConversationId = senderConversationId,
            recipientConversationId = recipientConversationId,
            message = message
        )
        emitEvent(event)
        return event
    }

    /**
     * Manually terminates an active task and emits state update.
     */
    fun cancelTask(taskId: String, reason: String = "Cancelled manually"): SubagentTask? {
        synchronized(taskLock) {
            val target = activeTasks[taskId] ?: return null
            if (target.isRunning) {
                val cancelled = target.copy(
                    status = SubagentStatus.CANCELLED,
                    isRunning = false,
                    logs = target.logs + listOf(reason),
                    completedAt = System.currentTimeMillis()
                )
                activeTasks[taskId] = cancelled
                publishTasksState()
                return cancelled
            }
            return target
        }
    }

    fun getTask(taskId: String): SubagentTask? = activeTasks[taskId]

    fun getTaskByConversationId(conversationId: String): SubagentTask? {
        return activeTasks.values.firstOrNull { it.conversationId == conversationId }
    }

    fun getTasksForParent(parentConversationId: String): List<SubagentTask> {
        return activeTasks.values.filter { it.parentConversationId == parentConversationId }
    }

    fun getActiveTasks(): List<SubagentTask> {
        return activeTasks.values.filter { it.isRunning }
    }

    fun getRunningCount(): Int {
        return activeTasks.values.count { it.isRunning }
    }

    fun getMessages(conversationId: String): List<String> {
        return messageBoxes[conversationId]?.toList() ?: emptyList()
    }

    fun clearMessages(conversationId: String) {
        messageBoxes.remove(conversationId)
    }

    fun clearAll() {
        synchronized(taskLock) {
            activeTasks.clear()
            messageBoxes.clear()
            publishTasksState()
        }
    }

    private fun publishTasksState() {
        _tasksFlow.value = activeTasks.values.toList()
    }
}
