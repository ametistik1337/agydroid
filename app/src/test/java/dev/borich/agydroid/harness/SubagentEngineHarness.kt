package dev.borich.agydroid.harness

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.contract.*
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory test harness simulating Subagent Orchestration Engine (Features F20, F21, F22, F23).
 */
class SubagentEngineHarness(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val maxNestingDepth: Int = 3,
    private val maxConcurrentTasks: Int = 4
) : SubagentManagerContract {

    private val gson = Gson()
    private val registry = SubagentRegistryContract()

    private val _tasksFlow = MutableStateFlow<List<SubagentTask>>(emptyList())
    override val tasksFlow: StateFlow<List<SubagentTask>> = _tasksFlow.asStateFlow()

    private val _eventsFlow = MutableSharedFlow<WakeupEvent>(replay = 16, extraBufferCapacity = 64)
    val eventsFlow: SharedFlow<WakeupEvent> = _eventsFlow.asSharedFlow()

    private val activeTasks = ConcurrentHashMap<String, SubagentTask>()
    private val messageBoxes = ConcurrentHashMap<String, MutableList<String>>()

    override suspend fun invokeSubagent(parentConvId: String, entriesJson: String): String {
        val rootElement = try {
            JsonParser.parseString(entriesJson)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON for invoke_subagent: ${e.message}")
        }

        val specs = mutableListOf<SubagentSpec>()
        if (rootElement.isJsonArray) {
            val arr = rootElement.asJsonArray
            for (elem in arr) {
                specs.add(parseSpec(elem.asJsonObject))
            }
        } else if (rootElement.isJsonObject) {
            val obj = rootElement.asJsonObject
            if (obj.has("subagents") && obj.get("subagents").isJsonArray) {
                val arr = obj.getAsJsonArray("subagents")
                for (elem in arr) {
                    specs.add(parseSpec(elem.asJsonObject))
                }
            } else {
                specs.add(parseSpec(obj))
            }
        }

        if (specs.isEmpty()) {
            throw IllegalArgumentException("No subagents defined in invocation")
        }

        // Check nesting depth
        val currentDepth = calculateNestingDepth(parentConvId)
        if (currentDepth >= maxNestingDepth) {
            throw IllegalStateException("Maximum subagent nesting depth ($maxNestingDepth) exceeded")
        }

        val results = mutableListOf<String>()

        for (spec in specs) {
            // Check archetype registration
            if (!registry.isRegistered(spec.typeName)) {
                throw IllegalArgumentException("Unknown subagent archetype: ${spec.typeName}")
            }

            // Check concurrency limit
            val runningCount = activeTasks.values.count { it.isRunning }
            if (runningCount >= maxConcurrentTasks) {
                throw IllegalStateException("Max concurrent subagent limit reached ($maxConcurrentTasks)")
            }

            val taskId = "task-${UUID.randomUUID().toString().substring(0, 8)}"
            val childConvId = "subagent_${UUID.randomUUID()}"
            val task = SubagentTask(
                id = taskId,
                typeName = spec.typeName,
                role = spec.role,
                prompt = spec.prompt,
                parentConversationId = parentConvId,
                conversationId = childConvId,
                workspace = if (spec.workspace == "inherit") "workspace_${parentConvId}" else spec.workspace,
                model = spec.model,
                executionMode = spec.executionMode,
                status = SubagentStatus.RUNNING,
                isRunning = true,
                logs = listOf("Subagent [${spec.typeName}] started with conversationId: $childConvId")
            )

            activeTasks[taskId] = task
            updateTasksState()
            results.add("Launched ${spec.typeName} as $taskId (conversation: $childConvId)")

            // Simulate execution if runAsTask
            if (spec.runAsTask) {
                scope.launch {
                    simulateSubagentExecution(task)
                }
            }
        }

        return results.joinToString("\n")
    }

    private fun parseSpec(obj: JsonObject): SubagentSpec {
        val typeName = obj.get("typeName")?.asString ?: obj.get("type_name")?.asString
        require(!typeName.isNullOrBlank()) { "Missing required property 'typeName'" }

        val prompt = obj.get("prompt")?.asString ?: obj.get("initial_prompt")?.asString
        require(!prompt.isNullOrBlank()) { "Missing required property 'prompt'" }

        val role = obj.get("role")?.asString ?: "worker"
        val workspace = obj.get("workspace")?.asString ?: "inherit"
        val model = obj.get("model")?.asString
        val modeStr = obj.get("executionMode")?.asString ?: obj.get("execution_mode")?.asString ?: "auto"
        val executionMode = when (modeStr.lowercase()) {
            "plan" -> ExecutionMode.PLAN
            "accept-edits" -> ExecutionMode.ACCEPT_EDITS
            else -> ExecutionMode.AUTO
        }
        val runAsTask = obj.get("runAsTask")?.asBoolean ?: obj.get("run_as_task")?.asBoolean ?: true

        return SubagentSpec(
            typeName = typeName,
            role = role,
            prompt = prompt,
            workspace = workspace,
            model = model,
            executionMode = executionMode,
            runAsTask = runAsTask
        )
    }

    private fun calculateNestingDepth(convId: String): Int {
        var depth = 0
        var current = activeTasks.values.firstOrNull { it.conversationId == convId }
        while (current != null) {
            depth++
            val parentId = current.parentConversationId
            current = activeTasks.values.firstOrNull { it.conversationId == parentId }
        }
        return depth
    }

    private suspend fun simulateSubagentExecution(task: SubagentTask) {
        // Complete the task and dispatch wakeup event
        val completedTask = task.copy(
            status = SubagentStatus.COMPLETED,
            isRunning = false,
            logs = task.logs + listOf("Completed successfully.")
        )
        activeTasks[task.id] = completedTask
        updateTasksState()

        val report = "Subagent [${task.typeName}] completed task for prompt: ${task.prompt.take(40)}..."
        _eventsFlow.emit(
            WakeupEvent.SubagentFinished(
                taskId = task.id,
                typeName = task.typeName,
                parentConversationId = task.parentConversationId,
                status = SubagentStatus.COMPLETED,
                report = report
            )
        )
    }

    override suspend fun manageSubagents(
        parentConvId: String,
        action: String,
        conversationIds: List<String>
    ): String {
        return when (action.lowercase()) {
            "list" -> {
                val tasks = activeTasks.values.filter { it.parentConversationId == parentConvId }
                if (tasks.isEmpty()) "No active subagents for conversation $parentConvId"
                else tasks.joinToString("\n") { "[${it.status}] ${it.id} (${it.typeName}): ${it.prompt.take(30)}" }
            }
            "list_peers" -> {
                val allRunning = activeTasks.values.filter { it.isRunning }
                allRunning.joinToString("\n") { "[${it.status}] ${it.id} (${it.typeName})" }
            }
            "kill" -> {
                require(conversationIds.isNotEmpty()) { "ConversationIds required for kill action" }
                val killed = mutableListOf<String>()
                for (convId in conversationIds) {
                    val target = activeTasks.values.firstOrNull { it.conversationId == convId || it.id == convId }
                    if (target != null && target.isRunning) {
                        activeTasks[target.id] = target.copy(
                            status = SubagentStatus.CANCELLED,
                            isRunning = false,
                            logs = target.logs + listOf("Terminated by manage_subagents kill")
                        )
                        killed.add(target.id)
                    }
                }
                updateTasksState()
                "Terminated ${killed.size} subagents: ${killed.joinToString(", ")}"
            }
            "status" -> {
                require(conversationIds.isNotEmpty()) { "ConversationIds required for status action" }
                val statuses = conversationIds.mapNotNull { id ->
                    val t = activeTasks.values.firstOrNull { it.conversationId == id || it.id == id }
                    t?.let { "${it.id} status=${it.status} running=${it.isRunning}" }
                }
                statuses.joinToString("\n")
            }
            else -> throw IllegalArgumentException("Unknown manage_subagents action: $action")
        }
    }

    override suspend fun defineSubagent(
        name: String,
        description: String,
        prompt: String,
        toolGroups: List<String>
    ): String {
        require(name.isNotBlank()) { "Agent name cannot be blank" }
        require(description.isNotBlank()) { "Agent description cannot be blank" }
        require(prompt.isNotBlank()) { "Agent prompt cannot be blank" }

        val sanitized = registry.sanitizeBranchName(name)
        registry.register(
            sanitized,
            SubagentSpecInfo(
                archetype = sanitized,
                role = "custom",
                description = description,
                systemPromptTemplate = prompt
            )
        )
        return "Defined custom subagent '$sanitized' successfully"
    }

    override suspend fun sendMessage(
        senderConvId: String,
        recipientConvId: String,
        message: String
    ): String {
        require(recipientConvId.isNotBlank()) { "Recipient cannot be blank" }
        require(message.isNotBlank()) { "Message content cannot be blank" }

        if (recipientConvId == "@children") {
            val children = activeTasks.values.filter { it.parentConversationId == senderConvId }
            for (child in children) {
                deliverMessage(senderConvId, child.conversationId, message)
            }
            return "Broadcast message delivered to ${children.size} child subagents"
        }

        // Direct delivery
        deliverMessage(senderConvId, recipientConvId, message)
        return "Message delivered to $recipientConvId"
    }

    private suspend fun deliverMessage(sender: String, recipient: String, msg: String) {
        val box = messageBoxes.getOrPut(recipient) { mutableListOf() }
        box.add("From $sender: $msg")
        _eventsFlow.emit(
            WakeupEvent.MessageReceived(
                senderConversationId = sender,
                recipientConversationId = recipient,
                message = msg
            )
        )
    }

    override fun cancelSubagent(taskId: String) {
        val target = activeTasks[taskId]
        if (target != null && target.isRunning) {
            activeTasks[taskId] = target.copy(
                status = SubagentStatus.CANCELLED,
                isRunning = false,
                logs = target.logs + listOf("Cancelled manually")
            )
            updateTasksState()
        }
    }

    private fun updateTasksState() {
        _tasksFlow.value = activeTasks.values.toList()
    }

    fun getTask(taskId: String): SubagentTask? = activeTasks[taskId]
    fun getMessages(convId: String): List<String> = messageBoxes[convId] ?: emptyList()
}
