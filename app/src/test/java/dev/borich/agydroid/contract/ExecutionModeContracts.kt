package dev.borich.agydroid.contract

import kotlinx.coroutines.CompletableDeferred

/**
 * Interface contract for Agent Execution Modes (PROJECT.md § Interface Contracts).
 */
enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
    AUTO("auto", "AUTO", "Авто"),
    PLAN("plan", "PLAN", "План"),
    ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
}

data class PendingApproval(
    val toolCallId: String,
    val toolName: String,
    val argsJson: String,
    val deferred: CompletableDeferred<Boolean>
)

interface ToolApprovalGate {
    suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
    fun approve(toolCallId: String)
    fun reject(toolCallId: String)
    fun getPendingCount(): Int
}

class ModeEnforcer {
    companion object {
        private val WRITE_TOOLS = setOf(
            "write_file",
            "edit_file",
            "delete_file",
            "replace_file_content"
        )

        private val DESTRUCTIVE_SHELL_PATTERNS = listOf(
            Regex("""\brm\b"""),
            Regex("""\bmv\b"""),
            Regex("""\bchmod\b"""),
            Regex("""\bchown\b"""),
            Regex("""\bdd\b"""),
            Regex(""">\s*"""),
            Regex(""">>\s*"""),
            Regex("""\bmkdir\b""")
        )

        fun isToolAllowedInPlanMode(toolName: String, argsJson: String): Boolean {
            if (WRITE_TOOLS.contains(toolName)) return false
            if (toolName == "run_command") {
                // If shell command contains destructive patterns, reject in plan mode
                val cmd = try {
                    val json = com.google.gson.JsonParser.parseString(argsJson).asJsonObject
                    json.get("command")?.asString ?: ""
                } catch (e: Exception) {
                    ""
                }
                for (pattern in DESTRUCTIVE_SHELL_PATTERNS) {
                    if (pattern.containsMatchIn(cmd)) return false
                }
            }
            return true
        }

        fun getSystemPromptInstruction(mode: ExecutionMode): String {
            return when (mode) {
                ExecutionMode.AUTO -> "Execution Mode: AUTO. You have full autonomy to execute tools and modify the filesystem."
                ExecutionMode.PLAN -> "Execution Mode: PLAN. You are in read-only architectural planning mode. Do NOT attempt to write, modify, or delete files. Output roadmaps and code designs only."
                ExecutionMode.ACCEPT_EDITS -> "Execution Mode: ACCEPT_EDITS. All tool calls and filesystem modifications require explicit user approval before execution."
            }
        }
    }
}
