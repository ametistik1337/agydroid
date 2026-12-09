package dev.borich.agydroid.model

import com.google.gson.annotations.SerializedName
import java.util.UUID

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM
}

enum class ToolStatus {
    RUNNING,
    COMPLETED,
    ERROR,
    AWAITING_APPROVAL,
    REJECTED
}

enum class BufferFileType {
    IMAGE,
    VIDEO,
    AUDIO,
    CODE,
    TEXT,
    DOCUMENT,
    PRESENTATION,
    SPREADSHEET,
    ARCHIVE,
    QUOTE,
    OTHER
}

data class BufferItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val path: String = "",
    val uriString: String? = null,
    val textContent: String? = null,
    val mimeType: String = "application/octet-stream",
    val fileType: BufferFileType = BufferFileType.OTHER,
    val sizeBytes: Long = 0L,
    val isUserAttachment: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class ToolCallInfo(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val arguments: String,
    val output: String? = null,
    val status: ToolStatus = ToolStatus.RUNNING,
    val toolSummary: String? = null,
    val contentOffset: Int = -1
) {
    val effectiveToolSummary: String?
        get() {
            if (!toolSummary.isNullOrBlank()) return toolSummary
            return try {
                val json = com.google.gson.JsonParser.parseString(arguments).asJsonObject
                json.get("toolSummary")?.asString
                    ?: json.get("toolAction")?.asString
                    ?: json.get("tool_summary")?.asString
                    ?: json.get("tool_action")?.asString
                    ?: json.get("summary")?.asString
                    ?: json.get("action")?.asString
            } catch (e: Exception) {
                null
            }
        }
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val content: String = "",
    val thinking: String? = null,
    val isThinkingCollapsed: Boolean = true,
    val toolCalls: List<ToolCallInfo> = emptyList(),
    val attachments: List<BufferItem> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isCompactionDivider: Boolean = false,
    val isCompacting: Boolean = false,
    val isCanceled: Boolean = false
) {
    val safeAttachments: List<BufferItem>
        get() = (attachments as List<BufferItem>?) ?: emptyList()
    val safeToolCalls: List<ToolCallInfo>
        get() = (toolCalls as List<ToolCallInfo>?) ?: emptyList()
}

data class ModelOption(
    val id: String,
    val displayName: String,
    val description: String,
    val supportsEffort: Boolean = false,
    val isNotice: Boolean = false,
    val isUnavailable: Boolean = false,
    val badgeText: String? = null,
    val supportedEfforts: List<String> = emptyList()
)

enum class EffortLevel(val flagValue: String, val label: String, val fraction: Float) {
    LOW("low", "Low", 0.25f),
    MEDIUM("medium", "Medium", 0.55f),
    HIGH("high", "High", 0.85f),
    XHIGH("xhigh", "XHigh", 1.0f)
}

fun stripEffortSuffix(modelId: String): String {
    return modelId
        .removeSuffix("-xhigh")
        .removeSuffix("-high")
        .removeSuffix("-medium")
        .removeSuffix("-low")
        .removeSuffix("-max")
}

fun isModelSelected(optionId: String, currentModelId: String): Boolean {
    val cleanCurrent = stripEffortSuffix(currentModelId)
    val cleanOption = stripEffortSuffix(optionId)
    if (cleanCurrent.equals(cleanOption, ignoreCase = true)) return true
    val normCurrent = cleanCurrent.replace('.', '-')
    val normOption = cleanOption.replace('.', '-')
    return normCurrent.equals(normOption, ignoreCase = true)
}

fun modelSupportsEffort(modelId: String): Boolean {
    val lower = modelId.lowercase()
    if (lower.contains("argon") || lower.contains("orchestrator")) return false
    return lower.startsWith("gemini-4") ||
            lower.startsWith("models/gemini-4") ||
            lower.startsWith("gemini-3.8") ||
            lower.startsWith("models/gemini-3.8") ||
            lower.startsWith("claude-opus-5") ||
            lower.startsWith("claude-sonnet-5") ||
            (lower.contains("gemini") && lower.contains("3.8")) ||
            lower.endsWith("-low") ||
            lower.endsWith("-medium") ||
            lower.endsWith("-high") ||
            lower.endsWith("-xhigh")
}

data class QuotaBucket(
    val name: String,
    val percentage: Int = 100,
    val resetTime: String = ""
)

data class QuotaDetails(
    val gemini5h: QuotaBucket = QuotaBucket("5 Hour", 100),
    val geminiWeekly: QuotaBucket = QuotaBucket("Weekly", 100),
    val other5h: QuotaBucket = QuotaBucket("5 Hour", 100),
    val otherWeekly: QuotaBucket = QuotaBucket("Weekly", 100)
)

data class GoogleAccount(
    val email: String,
    val isActive: Boolean = false,
    val hasCredentials: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val geminiQuota: String = "100%",
    val nonGeminiQuota: String = "100%",
    val quotaDetails: QuotaDetails = QuotaDetails()
)

data class AgentSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Session",
    val model: String = "gemini-4-hydrogen-medium",
    val effort: EffortLevel = EffortLevel.MEDIUM,
    val workspacePath: String = "/data/local/tmp",
    val conversationId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val promptTokens: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val sessionTurns: Int = 0,
    val executionMode: ExecutionMode = ExecutionMode.AUTO
)

enum class CompactionState {
    IDLE,
    EVALUATING,
    COMPACTING,
    COMPACTED,
    FAILED
}

data class TokenAccounting(
    val promptTokens: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val maxTokens: Long = 1_048_576L
) {
    val usageRatio: Float
        get() = if (maxTokens > 0) (totalTokens.toFloat() / maxTokens).coerceIn(0f, 1f) else 0f
    val percentage: Int
        get() = (usageRatio * 100).toInt()
    val utilizationPercent: Float
        get() = if (maxTokens > 0) (totalTokens.toFloat() / maxTokens.toFloat()) * 100f else 0f
    val isNearThreshold: Boolean
        get() = totalTokens >= 750_000L
    val isThresholdReached: Boolean
        get() = totalTokens >= 750_000L
}


enum class SearchMatchTier {
    TITLE,     // Priority 1: Match in session title
    USER,      // Priority 2: Match in user prompts
    ASSISTANT  // Priority 3: Match in assistant / model responses
}

data class SessionSearchResult(
    val sessionId: String,
    val sessionTitle: String,
    val tier: SearchMatchTier,
    val messageId: String? = null,
    val snippet: String,
    val matchStart: Int = -1,
    val matchEnd: Int = -1,
    val timestamp: Long = 0L
)

// NDJSON stream-json input protocol (antigravity --input-format stream-json)
// Required format: {"event": "user", "message": {"content": "<prompt>"}}
data class StreamInputMessageContent(
    @SerializedName("content") val content: String
)

data class StreamInputMessage(
    @SerializedName("event") val event: String = "user",
    @SerializedName("message") val message: StreamInputMessageContent
)

// Output NDJSON envelope from antigravity --output-format stream-json
// Events: "init", "step_update", "result"
data class StreamOutputEnvelope(
    @SerializedName("event") val event: String? = null,
    // "init" event
    @SerializedName("conversation_id") val conversationId: String? = null,
    @SerializedName("init") val init: StreamInitData? = null,
    // "step_update" event
    @SerializedName("step_update") val stepUpdate: StreamStepUpdate? = null,
    // "result" event
    @SerializedName("result") val result: StreamResult? = null
)

data class StreamInitData(
    @SerializedName("cwd") val cwd: String? = null,
    @SerializedName("tools") val tools: List<String>? = null,
    @SerializedName("permission_mode") val permissionMode: String? = null
)

data class StreamStepUpdate(
    @SerializedName("conversation_id") val conversationId: String? = null,
    @SerializedName("step_index") val stepIndex: Int? = null,
    @SerializedName("state") val state: String? = null,        // "ACTIVE", "DONE"
    @SerializedName("step_type") val stepType: String? = null, // "agent_response", "user_input", "tool_call", etc.
    @SerializedName("text_delta") val textDelta: String? = null,
    @SerializedName("thinking_delta") val thinkingDelta: String? = null,
    @SerializedName("tool_call_id") val toolCallId: String? = null,
    @SerializedName("tool_name") val toolName: String? = null,
    @SerializedName("tool_args") val toolArgs: String? = null,
    @SerializedName("tool_output") val toolOutput: String? = null,
    @SerializedName("tool_summary") val toolSummary: String? = null,
    @SerializedName("duration_seconds") val durationSeconds: Double? = null,
    @SerializedName("usage") val usage: StreamUsage? = null
)

data class StreamUsage(
    @SerializedName("input_tokens") val inputTokens: Int? = null,
    @SerializedName("output_tokens") val outputTokens: Int? = null,
    @SerializedName("thinking_tokens") val thinkingTokens: Int? = null,
    @SerializedName("total_tokens") val totalTokens: Int? = null
)

data class StreamResult(
    @SerializedName("conversation_id") val conversationId: String? = null,
    @SerializedName("status") val status: String? = null,      // "SUCCESS", "ERROR"
    @SerializedName("response") val response: String? = null,
    @SerializedName("error") val error: String? = null,
    @SerializedName("duration_seconds") val durationSeconds: Double? = null,
    @SerializedName("num_turns") val numTurns: Int? = null,
    @SerializedName("usage") val usage: StreamUsage? = null
)
