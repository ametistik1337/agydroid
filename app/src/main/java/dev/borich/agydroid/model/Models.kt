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
    ERROR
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
    OTHER
}

data class BufferItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val path: String,
    val uriString: String? = null,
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
    val status: ToolStatus = ToolStatus.RUNNING
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val content: String = "",
    val thinking: String? = null,
    val isThinkingCollapsed: Boolean = true,
    val toolCalls: List<ToolCallInfo> = emptyList(),
    val attachments: List<BufferItem> = emptyList(),
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false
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
    val supportsEffort: Boolean = false
)

enum class EffortLevel(val flagValue: String, val label: String, val fraction: Float) {
    LOW("low", "Low", 0.33f),
    MEDIUM("medium", "Medium", 0.66f),
    HIGH("high", "High", 1.0f)
}

data class GoogleAccount(
    val email: String,
    val isActive: Boolean = false,
    val hasCredentials: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val geminiQuota: String = "100%",
    val nonGeminiQuota: String = "100%"
)

data class AgentSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Session",
    val model: String = "gemini-3.8-flash-high",
    val effort: EffortLevel = EffortLevel.MEDIUM,
    val workspacePath: String = "/data/local/tmp",
    val conversationId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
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
    @SerializedName("tool_name") val toolName: String? = null,
    @SerializedName("tool_args") val toolArgs: String? = null,
    @SerializedName("tool_output") val toolOutput: String? = null,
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
