package dev.borich.agydroid.daemon.subagents

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.model.ExecutionMode
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Primary coordinator interface for Subagent Lifecycle within the agydroid daemon.
 */
interface SubagentManager {
    val tasksFlow: StateFlow<List<SubagentTask>>
    val eventBus: SubagentEventBus
    val registry: SubagentRegistry
    val runner: SubagentTaskRunner

    suspend fun invokeSubagent(parentConvId: String, entriesJson: String): String
    suspend fun manageSubagents(parentConvId: String, action: String, conversationIds: List<String>): String
    suspend fun defineSubagent(
        name: String,
        description: String,
        prompt: String,
        toolGroups: List<String> = emptyList(),
        enableWriteTools: Boolean = false,
        enableSubagentTools: Boolean = false,
        enableMcpTools: Boolean = false
    ): String
    suspend fun sendMessage(senderConvId: String, recipientConvId: String, message: String): String
    fun cancelSubagent(taskId: String)

    fun getTask(taskId: String): SubagentTask?
    fun getMessages(conversationId: String): List<String>
}

/**
 * Standard production implementation of SubagentManager coordinating:
 * - SubagentRegistry (archetypes, validation, custom agent registration)
 * - SubagentEventBus (reactive events, StateFlow<List<SubagentTask>>)
 * - SubagentTaskRunner (coroutine execution, semaphore concurrency, nesting limits)
 */
class DefaultSubagentManager(
    override val eventBus: SubagentEventBus = SubagentEventBus(),
    override val registry: SubagentRegistry = SubagentRegistry(),
    override val runner: SubagentTaskRunner = SubagentTaskRunner(eventBus = eventBus)
) : SubagentManager {

    private val activeTasks = ConcurrentHashMap<String, SubagentTask>()
    private val messageBoxes = ConcurrentHashMap<String, MutableList<String>>()

    override val tasksFlow: StateFlow<List<SubagentTask>> = eventBus.tasksFlow

    /**
     * Launches one or more subagents concurrently from a JSON array or object string.
     */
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
                if (elem.isJsonObject) {
                    specs.add(parseSpec(elem.asJsonObject))
                }
            }
        } else if (rootElement.isJsonObject) {
            val obj = rootElement.asJsonObject
            val subagentsArray = when {
                obj.has("subagents") && obj.get("subagents").isJsonArray -> obj.getAsJsonArray("subagents")
                obj.has("Subagents") && obj.get("Subagents").isJsonArray -> obj.getAsJsonArray("Subagents")
                else -> null
            }
            if (subagentsArray != null) {
                for (elem in subagentsArray) {
                    if (elem.isJsonObject) {
                        specs.add(parseSpec(elem.asJsonObject))
                    }
                }
            } else {
                specs.add(parseSpec(obj))
            }
        }

        if (specs.isEmpty()) {
            throw IllegalArgumentException("No subagents defined in invocation")
        }

        // Validate nesting depth before creating any tasks
        val currentDepth = runner.calculateNestingDepth(parentConvId, activeTasks.values)
        if (currentDepth >= runner.maxNestingDepth) {
            throw IllegalStateException("Maximum subagent nesting depth (${runner.maxNestingDepth}) exceeded")
        }

        val results = mutableListOf<String>()

        for (spec in specs) {
            // Check archetype registration
            if (!registry.isRegistered(spec.typeName)) {
                throw IllegalArgumentException("Unknown subagent archetype: ${spec.typeName}")
            }

            // Check concurrency limit
            val runningCount = activeTasks.values.count { it.isRunning }
            if (runningCount >= runner.maxConcurrentTasks) {
                throw IllegalStateException("Max concurrent subagent limit reached (${runner.maxConcurrentTasks})")
            }

            val taskId = "task-${UUID.randomUUID().toString().substring(0, 8)}"
            val childConvId = "subagent_${UUID.randomUUID()}"
            val resolvedWorkspace = if (spec.workspace == "inherit") "workspace_${parentConvId}" else spec.workspace

            val task = SubagentTask(
                id = taskId,
                typeName = spec.typeName,
                role = spec.role,
                prompt = spec.prompt,
                parentConversationId = parentConvId,
                conversationId = childConvId,
                workspace = resolvedWorkspace,
                model = spec.model,
                executionMode = spec.executionMode,
                status = SubagentStatus.RUNNING,
                isRunning = true,
                logs = listOf("Subagent [${spec.typeName}] started with conversationId: $childConvId")
            )

            activeTasks[taskId] = task
            eventBus.updateTask(task)
            results.add("Launched ${spec.typeName} as $taskId (conversation: $childConvId)")

            if (spec.runAsTask) {
                runner.launchTask(task) { updatedTask ->
                    activeTasks[updatedTask.id] = updatedTask
                    eventBus.updateTask(updatedTask)
                }
            }
        }

        return results.joinToString("\n")
    }

    /**
     * Parses a SubagentSpec from a JsonObject supporting camelCase, PascalCase, and snake_case.
     */
    private fun parseSpec(obj: JsonObject): SubagentSpec {
        val typeName = obj.get("typeName")?.asString
            ?: obj.get("TypeName")?.asString
            ?: obj.get("type_name")?.asString
        require(!typeName.isNullOrBlank()) { "Missing required property 'typeName'" }

        val prompt = obj.get("prompt")?.asString
            ?: obj.get("Prompt")?.asString
            ?: obj.get("initial_prompt")?.asString
        require(!prompt.isNullOrBlank()) { "Missing required property 'prompt'" }

        val role = obj.get("role")?.asString
            ?: obj.get("Role")?.asString
            ?: "worker"

        val workspace = obj.get("workspace")?.asString
            ?: obj.get("Workspace")?.asString
            ?: "inherit"

        val model = obj.get("model")?.asString
            ?: obj.get("Model")?.asString

        val modeStr = obj.get("executionMode")?.asString
            ?: obj.get("ExecutionMode")?.asString
            ?: obj.get("execution_mode")?.asString
            ?: "auto"

        val executionMode = when (modeStr.lowercase()) {
            "plan" -> ExecutionMode.PLAN
            "accept-edits" -> ExecutionMode.ACCEPT_EDITS
            else -> ExecutionMode.AUTO
        }

        val runAsTask = obj.get("runAsTask")?.asBoolean
            ?: obj.get("RunAsTask")?.asBoolean
            ?: obj.get("run_as_task")?.asBoolean
            ?: true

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

    /**
     * Manages child subagents: list, list_peers, kill, kill_all, status.
     */
    override suspend fun manageSubagents(
        parentConvId: String,
        action: String,
        conversationIds: List<String>
    ): String {
        return when (action.lowercase()) {
            "list" -> {
                val tasks = activeTasks.values.filter { it.parentConversationId == parentConvId }
                if (tasks.isEmpty()) {
                    "No active subagents for conversation $parentConvId"
                } else {
                    tasks.joinToString("\n") { "[${it.status}] ${it.id} (${it.typeName}): ${it.prompt.take(30)}" }
                }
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
                        runner.cancelTask(target.id, "Terminated by manage_subagents kill")
                        val updated = target.copy(
                            status = SubagentStatus.CANCELLED,
                            isRunning = false,
                            logs = target.logs + listOf("Terminated by manage_subagents kill")
                        )
                        activeTasks[target.id] = updated
                        eventBus.updateTask(updated)
                        killed.add(target.id)
                    }
                }
                "Terminated ${killed.size} subagents: ${killed.joinToString(", ")}"
            }
            "kill_all" -> {
                val targets = activeTasks.values.filter { it.parentConversationId == parentConvId && it.isRunning }
                val killed = mutableListOf<String>()
                for (target in targets) {
                    runner.cancelTask(target.id, "Terminated by manage_subagents kill_all")
                    val updated = target.copy(
                        status = SubagentStatus.CANCELLED,
                        isRunning = false,
                        logs = target.logs + listOf("Terminated by manage_subagents kill_all")
                    )
                    activeTasks[target.id] = updated
                    eventBus.updateTask(updated)
                    killed.add(target.id)
                }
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

    /**
     * Defines a new custom subagent archetype persisted into the registry.
     */
    override suspend fun defineSubagent(
        name: String,
        description: String,
        prompt: String,
        toolGroups: List<String>,
        enableWriteTools: Boolean,
        enableSubagentTools: Boolean,
        enableMcpTools: Boolean
    ): String {
        return registry.defineSubagent(
            name = name,
            description = description,
            prompt = prompt,
            toolGroups = toolGroups,
            enableWriteTools = enableWriteTools,
            enableSubagentTools = enableSubagentTools,
            enableMcpTools = enableMcpTools
        )
    }

    /**
     * Sends an inter-agent message or broadcasts to @children with reactive wakeup.
     */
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
        synchronized(box) {
            box.add("From $sender: $msg")
        }
        eventBus.postMessage(sender, recipient, msg)
    }

    /**
     * Cancels a subagent task manually by task ID.
     */
    override fun cancelSubagent(taskId: String) {
        runner.cancelTask(taskId, "Cancelled manually")
        val target = activeTasks[taskId]
        if (target != null && target.isRunning) {
            val updated = target.copy(
                status = SubagentStatus.CANCELLED,
                isRunning = false,
                logs = target.logs + listOf("Cancelled manually")
            )
            activeTasks[taskId] = updated
            eventBus.updateTask(updated)
        }
    }

    override fun getTask(taskId: String): SubagentTask? = activeTasks[taskId]

    override fun getMessages(conversationId: String): List<String> {
        val box = messageBoxes[conversationId] ?: return emptyList()
        return synchronized(box) { box.toList() }
    }
}
