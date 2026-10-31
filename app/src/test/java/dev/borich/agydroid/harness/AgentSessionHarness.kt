package dev.borich.agydroid.harness

import com.google.gson.JsonObject
import dev.borich.agydroid.contract.CompactionResult
import dev.borich.agydroid.contract.ExecutionMode
import dev.borich.agydroid.contract.McpToolResult
import dev.borich.agydroid.contract.ModeEnforcer
import dev.borich.agydroid.contract.SlashCommand
import dev.borich.agydroid.contract.SlashCommandRegistry
import dev.borich.agydroid.contract.TokenAccounting
import dev.borich.agydroid.contract.UsageTelemetry
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import java.util.UUID

sealed interface ToolExecutionOutcome {
    data class Success(val output: String) : ToolExecutionOutcome
    data class BlockedByPolicy(val reason: String) : ToolExecutionOutcome
    data class RejectedByUser(val toolCallId: String) : ToolExecutionOutcome
    data class Error(val message: String) : ToolExecutionOutcome
}

sealed interface SlashCommandOutcome {
    data class InstantExecuted(val command: SlashCommand, val actionSummary: String) : SlashCommandOutcome
    data class ParameterPopulated(val command: SlashCommand, val populatedText: String) : SlashCommandOutcome
    data class Unknown(val rawInput: String) : SlashCommandOutcome
}

class AgentSessionHarness(
    val conversationId: String = UUID.randomUUID().toString(),
    var executionMode: ExecutionMode = ExecutionMode.AUTO,
    val approvalGate: InMemoryToolApprovalGate = InMemoryToolApprovalGate(),
    val mcpManager: McpClientManager = McpClientManager(),
    val compactionEngine: StandardCompactionEngine = StandardCompactionEngine(thresholdTokens = 750_000L),
    val slashRegistry: SlashCommandRegistry = SlashCommandRegistry()
) {
    val messages = mutableListOf<ChatMessage>()
    var promptTokens: Long = 0L
    var candidateTokens: Long = 0L
    var totalTokens: Long = 0L
    var turnCount: Int = 0

    fun getTokenAccounting(): TokenAccounting = TokenAccounting(
        promptTokens = promptTokens,
        candidateTokens = candidateTokens,
        totalTokens = totalTokens
    )

    fun getUsageTelemetry(accountEmail: String = "user@example.com"): UsageTelemetry = UsageTelemetry(
        activeAccount = accountEmail,
        promptTokens = promptTokens,
        candidateTokens = candidateTokens,
        totalTokens = totalTokens,
        turnCount = turnCount,
        geminiQuota = "100%",
        nonGeminiQuota = "95%"
    )

    fun processSlashInput(input: String): SlashCommandOutcome {
        val trimmed = input.trim()
        val parts = trimmed.split("\\s+".toRegex(), limit = 2)
        val cmdName = parts.firstOrNull() ?: ""
        val matched = slashRegistry.find(cmdName) ?: return SlashCommandOutcome.Unknown(trimmed)

        return if (matched.isInstant) {
            when (matched.command) {
                "/plan" -> {
                    executionMode = ExecutionMode.PLAN
                    SlashCommandOutcome.InstantExecuted(matched, "Switched execution mode to PLAN")
                }
                "/clear" -> {
                    messages.clear()
                    turnCount = 0
                    SlashCommandOutcome.InstantExecuted(matched, "Cleared conversation messages (preserved session metadata)")
                }
                "/compact" -> {
                    SlashCommandOutcome.InstantExecuted(matched, "Manual compaction triggered")
                }
                "/usage" -> {
                    SlashCommandOutcome.InstantExecuted(matched, "Displaying telemetry modal")
                }
                else -> SlashCommandOutcome.InstantExecuted(matched, "Executed ${matched.command}")
            }
        } else {
            val suffix = if (parts.size > 1) " ${parts[1]}" else " ${matched.syntaxHint ?: ""}"
            SlashCommandOutcome.ParameterPopulated(matched, "${matched.command}$suffix")
        }
    }

    suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionOutcome {
        val argsJson = args.toString()

        // 1. Plan Mode Enforcement (F7)
        if (executionMode == ExecutionMode.PLAN) {
            val allowed = ModeEnforcer.isToolAllowedInPlanMode(toolName, argsJson)
            if (!allowed) {
                return ToolExecutionOutcome.BlockedByPolicy(
                    "Blocked in PLAN mode: tool '$toolName' cannot modify system state or files."
                )
            }
        }

        // 2. Accept-Edits Approval Gate (F8)
        if (executionMode == ExecutionMode.ACCEPT_EDITS) {
            val callId = UUID.randomUUID().toString()
            val approved = approvalGate.awaitApproval(callId, toolName, argsJson)
            if (!approved) {
                return ToolExecutionOutcome.RejectedByUser(callId)
            }
        }

        // 3. Dispatch to MCP client manager (F13)
        val result = mcpManager.executeTool(toolName, args)
        return if (result.isError) {
            ToolExecutionOutcome.Error(result.textOutput)
        } else {
            ToolExecutionOutcome.Success(result.textOutput)
        }
    }

    suspend fun addTurnAndEvaluateCompaction(
        userPrompt: String,
        assistantResponse: String,
        addedPromptTokens: Long,
        addedCandidateTokens: Long,
        toolCalls: List<ToolCallInfo> = emptyList()
    ): CompactionResult {
        turnCount++
        promptTokens += addedPromptTokens
        candidateTokens += addedCandidateTokens
        totalTokens = promptTokens + candidateTokens

        val userMsg = ChatMessage(role = MessageRole.USER, content = userPrompt)
        val assistantMsg = ChatMessage(
            role = MessageRole.ASSISTANT,
            content = assistantResponse,
            toolCalls = toolCalls
        )
        messages.add(userMsg)
        messages.add(assistantMsg)

        val compactionResult = compactionEngine.maybeCompact(conversationId, totalTokens, messages)
        if (compactionResult.compacted && compactionResult.summary != null) {
            // Apply compaction to active message list:
            // Retain recent turns + summary block
            val keepCount = compactionEngine.targetKeepTurns
            val keptTurns = messages.takeLast(keepCount)
            messages.clear()
            messages.add(
                ChatMessage(
                    role = MessageRole.SYSTEM,
                    content = compactionResult.summary
                )
            )
            messages.addAll(keptTurns)
            totalTokens = compactionResult.tokensAfter
        }

        return compactionResult
    }
}
