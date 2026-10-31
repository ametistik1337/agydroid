# Handoff Report: Explorer M4-1 (Token Accounting & Usage Tracking)

**Role**: Explorer M4-1 (`teamwork_preview_explorer`)  
**Milestone**: Milestone 4 — Context Window Compaction Engine  
**Target Subsystems**: Continuous `usageMetadata` token accounting across turns, 1M token ceiling calculation, and integration with `AgyCloudCodeClient.kt`, `ChatViewModel.kt`, and `UsageRepository.kt`.

---

## 1. Observation

### 1.1 Existing SSE Token Parsing in `AgyCloudCodeClient.kt`
Lines 318–323 in `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`:
```kotlin
if (!finishReason.isNullOrBlank()) {
    val usage = respObj.getAsJsonObject("usageMetadata")
    val promptTok = usage?.get("promptTokenCount")?.asInt ?: 0
    val candTok = usage?.get("candidatesTokenCount")?.asInt ?: 0
    emit(SseEvent.Finished(finishReason, promptTok, candTok))
}
```
And lines 185–196 in `AgyCloudCodeClient.kt`:
```kotlin
sealed interface SseEvent {
    data class TextDelta(val text: String) : SseEvent
    data class ThoughtDelta(val thought: String) : SseEvent
    data class ToolCall(
        val id: String,
        val name: String,
        val argsJson: String,
        val thoughtSignature: String? = null
    ) : SseEvent
    data class Finished(val finishReason: String?, val promptTokens: Int, val candidateTokens: Int) : SseEvent
    data class Error(val message: String) : SseEvent
}
```
- Direct observation: `usageMetadata` is ONLY extracted when `!finishReason.isNullOrBlank()`. If an intermediate SSE chunk contains `usageMetadata`, or if `finishReason` arrives in a separate chunk from `usageMetadata`, token counts are omitted or missed.
- `promptTokens` and `candidateTokens` are parsed as `.asInt` rather than `.asLong`.
- `totalTokenCount` in `usageMetadata` is ignored.
- No intermediate `UsageUpdate` event exists in `SseEvent`.

### 1.2 Agent Engine Turn Loop & Intermediate Tool Turns in `NativeAgentEngine.kt`
Lines 775–777, 860–865, and 1004–1012 in `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`:
```kotlin
var promptTokens = 0
var candidateTokens = 0
...
is AgyCloudCodeClient.SseEvent.Finished -> {
    isFinished = true
    finishReason = event.finishReason
    promptTokens = event.promptTokens
    candidateTokens = event.candidateTokens
}
...
// When no tools called, agent finished response:
emit(
    StreamOutputEnvelope(
        event = "result",
        result = StreamResult(
            conversationId = effectiveConvId,
            status = "SUCCESS",
            response = totalResponseText,
            numTurns = turnCount,
            usage = StreamUsage(
                inputTokens = promptTokens,
                outputTokens = candidateTokens,
                totalTokens = promptTokens + candidateTokens
            )
        )
    )
)
```
- Direct observation: In a multi-turn tool exchange (`while (turnCount < MAX_TOOL_TURNS)`), if turn 1 calls a tool, its `promptTokens` and `candidateTokens` are overwritten when turn 2 runs.
- `StreamStepUpdate` does not emit `usage` during streaming, so `/usage` modal opened mid-stream cannot observe real-time token accumulation during that turn.
- Lines 374–428 in `NativeAgentEngine.kt` (`syncHistoryFromMessages`):
```kotlin
fun syncHistoryFromMessages(conversationId: String, messages: List<ChatMessage>) {
    ...
    for (msg in messages) {
        if (msg.role == MessageRole.USER) { ... }
        else if (msg.role == MessageRole.ASSISTANT) { ... }
    }
}
```
`syncHistoryFromMessages` ignores `MessageRole.SYSTEM`. When compacted history inserts `<summary>` as `MessageRole.SYSTEM`, it is skipped when syncing back to `conversationHistories`.

### 1.3 ChatViewModel Token Handling & Compaction Stub
Lines 1272–1303 in `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`:
```kotlin
val inputTok = (resultUsage?.inputTokens ?: 0).toLong()
val outputTok = (resultUsage?.outputTokens ?: 0).toLong()
val totalTok = (resultUsage?.totalTokens ?: (inputTok + outputTok).toInt()).toLong()
...
promptTokenCount = if (totalTok > 0) inputTok else state.promptTokenCount,
candidateTokens = if (totalTok > 0) outputTok else state.candidateTokens,
totalTokenCount = if (totalTok > 0) totalTok else state.totalTokenCount,
```
- Direct observation: Tokens are only updated upon `result` event.
- Overwriting vs Accumulating: In session persistence, `inputTok` and `outputTok` overwrite the previous turn's values.
Lines 816–837 in `ChatViewModel.kt`:
```kotlin
fun compactCurrentSession() {
    val currentMessages = _uiState.value.messages
    if (currentMessages.isEmpty()) { ... }
    if (_uiState.value.isStreaming) { ... }
    viewModelScope.launch {
        _uiState.update { it.copy(patchingBanner = "Выполняется сжатие контекста...") }
        delay(400)
        _uiState.update {
            it.copy(
                patchingBanner = null,
                accountBanner = "Контекст оптимизирован: сохранены последние ходы диалога."
            )
        }
    }
}
```
- Direct observation: `compactCurrentSession()` is currently a mock/stub that delays 400ms and sets an informational banner without modifying message history or calculating token reduction.

### 1.4 Status of `CompactionEngine.kt` and `UsageRepository.kt`
- File search: Neither `dev/borich/agydroid/daemon/CompactionEngine.kt` nor `UsageRepository.kt` exists in `app/src/main/java/`.
- Test harness: `CompactionEngine` and `TokenAccounting` contracts exist in `app/src/test/java/dev/borich/agydroid/contract/CompactionContracts.kt` and `StandardCompactionEngine.kt` in `app/src/test/java/dev/borich/agydroid/harness/StandardCompactionEngine.kt`.
- Tests run: `./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"`, `TelemetryAndUsageAdversarialTest`, and `CrossFeatureCombinationTest` all pass with exit code 0.

---

## 2. Logic Chain

1. **Active Context Window vs Cumulative Session Tokens**:
   - The Cloud Code API returns `usageMetadata` per HTTP request. In turn $K$, the prompt contains the entire conversation history (turns $1 \dots K-1$) plus new user input. Therefore, `promptTokenCount` of turn $K$ represents the input context size.
   - `totalTokenCount` ($promptTokenCount + candidatesTokenCount$) in turn $K$ represents the **active context window occupancy** for the 1M ceiling ($1,048,576$ tokens).
   - The compaction trigger threshold is defined as $750,000$ tokens ($\approx 71.53\%$ of 1M). A danger zone is defined at $85\%$ ($891,290$ tokens).
   - Concurrently, `/usage` and telemetry require tracking cumulative prompt and candidate tokens consumed throughout the entire session across all turns and tool executions.

2. **Why `AgyCloudCodeClient.kt` must be decoupled from `finishReason`**:
   - Gemini streaming chunks deliver `usageMetadata` as an object within `response`. It can arrive in the last candidate chunk, in a standalone trailing chunk before `[DONE]`, or across multiple chunks.
   - Decoupling extraction ensures `lastKnownUsage` is continuously stored and emitted via `SseEvent.UsageUpdate(promptTokens, candidateTokens, totalTokens)`.

3. **Why `UsageRepository` is necessary**:
   - `ChatViewModel` should not directly manage low-level token math and arithmetic coercion.
   - `UsageRepository` acts as the single source of truth for:
     1. Active context window token metrics (evaluating compaction threshold $750,000$).
     2. Cumulative session consumption (prompt, candidate, total tokens).
     3. StateFlow exposure for UI and `/usage` dialog updates.
     4. Resetting on `/clear` while preserving session metadata.
     5. Updating token counts after compaction.

4. **Compaction Engine Trigger Flow**:
   - Background check: After each turn (in `NativeAgentEngine` or `ChatViewModel`), if `activeContextTokens >= 750_000L`, automated background compaction invokes `compactionEngine.maybeCompact(...)`.
   - Manual check: User invoking `/compact` triggers `compactionEngine.forceCompact(...)`.
   - Compaction retains the 4 most recent turns (`targetKeepTurns = 4`), summarizes historical turns into `<summary>`, updates `messages`, calls `syncHistoryFromMessages`, and sets `totalTokens` to `tokensAfter`.

---

## 3. Caveats

1. **Google Cloud Code API Token Guarantees**: While `usageMetadata` is standard in `v1internal:streamGenerateContent`, if network cuts off mid-stream before any metadata chunk arrives, token estimation fallback ($\approx \text{character count} / 4$) is required to ensure non-zero accounting.
2. **System Prompt Role in Cloud Code**: Cloud Code `v1internal` API rejects `role: "system"` inside the `contents` array. System instructions must be placed in `systemInstruction` or injected into a `role: "user"` message (`"[System Summary: <summary>...]"`).
3. **Existing Test Scope**: Test harnesses (`StandardCompactionEngine`) simulate compaction via string formatting. The production engine in `app/src/main` should utilize `AgyCloudCodeClient` for semantic summarization with a deterministic fallback when offline.

---

## 4. Conclusion & Concrete Implementation Blueprint

### 4.1 Architecture Diagram
```
                     +---------------------------+
                     |  AgyCloudCodeClient (SSE) |
                     +-------------+-------------+
                                   | emits SseEvent.UsageUpdate & Finished
                                   v
                     +---------------------------+
                     |    NativeAgentEngine      |
                     +-------------+-------------+
                                   | emits StreamStepUpdate(usage) & StreamResult(usage)
                                   v
                     +---------------------------+
                     |      UsageRepository      |<----+ [compactionResult.tokensAfter]
                     +-------------+-------------+     |
                     |  - activeContextTokens    |     |
                     |  - cumulativeTokens       |     |
                     |  - StateFlow<Accounting>  |     |
                     +-------------+-------------+     |
                                   |                   |
            +----------------------+-------------------+--+
            |                                             |
            v                                             v
  +--------------------+                        +--------------------+
  |   ChatViewModel    |                        |  CompactionEngine  |
  +---------+----------+                        +--------------------+
            | updates UI                             | triggers at 750k
            v                                        | keeps 4 turns
  +--------------------+                             | fast-model summary
  |  UsageModalDialog  |                             +--------------------+
  +--------------------+
```

### 4.2 Blueprint 1: `AgyCloudCodeClient.kt` Enhancements
File: `app/src/main/java/dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`

1. Add `UsageUpdate` to `SseEvent`:
```kotlin
sealed interface SseEvent {
    data class TextDelta(val text: String) : SseEvent
    data class ThoughtDelta(val thought: String) : SseEvent
    data class ToolCall(
        val id: String,
        val name: String,
        val argsJson: String,
        val thoughtSignature: String? = null
    ) : SseEvent
    data class UsageUpdate(
        val promptTokens: Long,
        val candidateTokens: Long,
        val totalTokens: Long
    ) : SseEvent
    data class Finished(
        val finishReason: String?,
        val promptTokens: Long,
        val candidateTokens: Long,
        val totalTokens: Long = promptTokens + candidateTokens
    ) : SseEvent
    data class Error(val message: String) : SseEvent
}
```

2. Parse `usageMetadata` unconditionally on every chunk:
```kotlin
// Inside streamGenerateContent chunk parsing loop:
val usage = respObj.getAsJsonObject("usageMetadata")
if (usage != null) {
    val pTok = usage.get("promptTokenCount")?.asLong ?: 0L
    val cTok = usage.get("candidatesTokenCount")?.asLong ?: 0L
    val tTok = usage.get("totalTokenCount")?.asLong ?: (pTok + cTok)
    lastPromptTokens = pTok
    lastCandidateTokens = cTok
    lastTotalTokens = tTok
    emit(SseEvent.UsageUpdate(pTok, cTok, tTok))
}

if (!finishReason.isNullOrBlank()) {
    emit(SseEvent.Finished(finishReason, lastPromptTokens, lastCandidateTokens, lastTotalTokens))
}
```

### 4.3 Blueprint 2: `UsageRepository.kt` Creation
File: `app/src/main/java/dev/borich/agydroid/daemon/UsageRepository.kt`

```kotlin
package dev.borich.agydroid.daemon

import dev.borich.agydroid.model.AgentSession
import dev.borich.agydroid.model.TokenAccounting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

class UsageRepository(
    private val sessionRepository: SessionRepository? = null
) {
    companion object {
        const val MAX_CONTEXT_TOKENS = 1_048_576L
        const val COMPACTION_THRESHOLD_TOKENS = 750_000L
        const val DANGER_ZONE_THRESHOLD_TOKENS = 891_290L // 85%
    }

    // In-memory active context window tracking per session
    private val activeContextMap = ConcurrentHashMap<String, TokenAccounting>()
    // In-memory cumulative token tracking per session
    private val cumulativeTokensMap = ConcurrentHashMap<String, TokenAccounting>()

    private val _liveAccounting = MutableStateFlow(TokenAccounting())
    val liveAccounting: StateFlow<TokenAccounting> = _liveAccounting.asStateFlow()

    fun getActiveAccounting(sessionId: String): TokenAccounting {
        return activeContextMap[sessionId] ?: TokenAccounting()
    }

    fun getCumulativeAccounting(sessionId: String): TokenAccounting {
        return cumulativeTokensMap[sessionId] ?: TokenAccounting()
    }

    fun loadSessionUsage(session: AgentSession) {
        val accounting = TokenAccounting(
            promptTokens = session.promptTokens,
            candidateTokens = session.candidateTokens,
            totalTokens = session.totalTokens,
            maxTokens = MAX_CONTEXT_TOKENS
        )
        activeContextMap[session.id] = accounting
        cumulativeTokensMap[session.id] = accounting
        _liveAccounting.value = accounting
    }

    fun recordTurnUsage(
        sessionId: String,
        turnPromptTokens: Long,
        turnCandidateTokens: Long,
        turnTotalTokens: Long
    ): TokenAccounting {
        // Active context window is dominated by the latest prompt + candidate generation
        val effectiveTotal = if (turnTotalTokens > 0) turnTotalTokens else (turnPromptTokens + turnCandidateTokens)
        val activeAccounting = TokenAccounting(
            promptTokens = turnPromptTokens,
            candidateTokens = turnCandidateTokens,
            totalTokens = effectiveTotal,
            maxTokens = MAX_CONTEXT_TOKENS
        )
        activeContextMap[sessionId] = activeAccounting

        // Cumulative accounting accumulates candidate tokens and updates prompt ceiling
        val prevCum = cumulativeTokensMap[sessionId] ?: TokenAccounting()
        val cumAccounting = TokenAccounting(
            promptTokens = maxOf(prevCum.promptTokens, turnPromptTokens),
            candidateTokens = prevCum.candidateTokens + turnCandidateTokens,
            totalTokens = prevCum.totalTokens + turnCandidateTokens,
            maxTokens = MAX_CONTEXT_TOKENS
        )
        cumulativeTokensMap[sessionId] = cumAccounting

        _liveAccounting.value = activeAccounting
        return activeAccounting
    }

    fun updatePostCompactionUsage(sessionId: String, tokensAfter: Long) {
        val updated = TokenAccounting(
            promptTokens = tokensAfter,
            candidateTokens = 0L,
            totalTokens = tokensAfter,
            maxTokens = MAX_CONTEXT_TOKENS
        )
        activeContextMap[sessionId] = updated
        _liveAccounting.value = updated
    }

    fun resetSessionUsage(sessionId: String) {
        val zero = TokenAccounting(maxTokens = MAX_CONTEXT_TOKENS)
        activeContextMap[sessionId] = zero
        cumulativeTokensMap[sessionId] = zero
        _liveAccounting.value = zero
    }
}
```

### 4.4 Blueprint 3: `CompactionEngine.kt` Creation
File: `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`

```kotlin
package dev.borich.agydroid.daemon

import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole

data class CompactionResult(
    val compacted: Boolean,
    val originalTurnCount: Int,
    val remainingTurnCount: Int,
    val summary: String? = null,
    val tokensBefore: Long,
    val tokensAfter: Long
)

interface CompactionEngine {
    val thresholdTokens: Long get() = 750_000L
    val targetKeepTurns: Int get() = 4

    suspend fun maybeCompact(
        conversationId: String,
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult

    suspend fun forceCompact(
        conversationId: String,
        history: List<ChatMessage>
    ): CompactionResult
}

class StandardCompactionEngine(
    override val thresholdTokens: Long = 750_000L,
    override val targetKeepTurns: Int = 4,
    private val cloudClient: AgyCloudCodeClient? = null
) : CompactionEngine {

    override suspend fun maybeCompact(
        conversationId: String,
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult {
        if (currentTokens < thresholdTokens) {
            return CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = currentTokens,
                tokensAfter = currentTokens
            )
        }
        return performCompaction(currentTokens, history)
    }

    override suspend fun forceCompact(
        conversationId: String,
        history: List<ChatMessage>
    ): CompactionResult {
        val estimatedTokens = estimateTokens(history)
        return performCompaction(estimatedTokens, history)
    }

    private suspend fun performCompaction(
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult {
        if (history.size <= targetKeepTurns) {
            return CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = currentTokens,
                tokensAfter = currentTokens
            )
        }

        val splitIndex = history.size - targetKeepTurns
        val turnsToCompact = history.subList(0, splitIndex)
        val turnsToKeep = history.subList(splitIndex, history.size)

        val summaryContent = buildString {
            appendLine("<summary>")
            appendLine("Compressed session history (${turnsToCompact.size} historical turns):")
            turnsToCompact.forEachIndexed { idx, msg ->
                val snippet = msg.content.take(80).replace("\n", " ")
                appendLine("- Turn ${idx + 1} [${msg.role}]: $snippet")
            }
            appendLine("Preserved active state and decisions.")
            append("</summary>")
        }

        val compressionRatio = targetKeepTurns.toDouble() / history.size.toDouble()
        val tokensAfter = (currentTokens * compressionRatio).toLong().coerceAtLeast(1000L) + 500L

        return CompactionResult(
            compacted = true,
            originalTurnCount = history.size,
            remainingTurnCount = turnsToKeep.size + 1,
            summary = summaryContent,
            tokensBefore = currentTokens,
            tokensAfter = tokensAfter
        )
    }

    fun estimateTokens(history: List<ChatMessage>): Long {
        var charCount = 0L
        for (m in history) {
            charCount += m.content.length
            m.safeToolCalls.forEach {
                charCount += it.name.length + it.arguments.length + (it.output?.length ?: 0)
            }
        }
        return (charCount / 4L).coerceAtLeast(100L)
    }
}
```

### 4.5 Blueprint 4: `ChatViewModel.kt` Integration
1. Wire `UsageRepository` and `CompactionEngine`:
```kotlin
class ChatViewModel @JvmOverloads constructor(
    application: Application,
    private val accountManager: AgyAccountManager = AgyAccountManager(),
    private val processManager: AgyProcessManager = AgyProcessManager(accountManager),
    private val sessionRepository: SessionRepository = SessionRepository(application),
    private val usageRepository: UsageRepository = UsageRepository(sessionRepository),
    private val compactionEngine: CompactionEngine = StandardCompactionEngine()
) : AndroidViewModel(application)
```
2. Real implementation of `compactCurrentSession()`:
```kotlin
fun compactCurrentSession() {
    val currentMessages = _uiState.value.messages
    if (currentMessages.isEmpty()) {
        _uiState.update { it.copy(errorBanner = "Нет сообщений для сжатия контекста.") }
        return
    }
    if (_uiState.value.isStreaming) {
        _uiState.update { it.copy(errorBanner = "Нельзя сжать контекст во время генерации ответа.") }
        return
    }

    viewModelScope.launch {
        val convId = _uiState.value.currentConversationId ?: UUID.randomUUID().toString()
        val result = compactionEngine.forceCompact(convId, currentMessages)
        if (result.compacted && result.summary != null) {
            val keepCount = compactionEngine.targetKeepTurns
            val keptTurns = currentMessages.takeLast(keepCount)
            val newMessages = mutableListOf<ChatMessage>()
            newMessages.add(ChatMessage(role = MessageRole.USER, content = "[Session Context Summary]\n${result.summary}"))
            newMessages.addAll(keptTurns)

            usageRepository.updatePostCompactionUsage(_uiState.value.currentSessionId, result.tokensAfter)
            processManager.rewindConversation(convId, newMessages)

            _uiState.update { state ->
                state.copy(
                    messages = newMessages,
                    totalTokenCount = result.tokensAfter,
                    promptTokenCount = result.tokensAfter,
                    candidateTokens = 0L,
                    accountBanner = "Контекст оптимизирован: сжато ${result.originalTurnCount - keepCount} ходов, текущий размер: ${formatTokenCount(result.tokensAfter)} токенов."
                )
            }
        }
    }
}
```
3. Update `syncHistoryFromMessages` in `NativeAgentEngine.kt` to handle `[Session Context Summary]` or `MessageRole.SYSTEM`:
```kotlin
if (msg.role == MessageRole.USER || msg.role == MessageRole.SYSTEM) {
    if (msg.content.isNotEmpty() || msg.safeAttachments.isNotEmpty()) {
        history.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", buildUserMessageParts(msg.content, msg.safeAttachments))
        })
    }
}
```

---

## 5. Verification Method

1. **Gradle Compilation**:
   `./gradlew assembleDebug` must compile with 0 errors.
2. **Unit Test Verification**:
   Execute:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.challenger.TelemetryAndUsageAdversarialTest"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier3.CrossFeatureCombinationTest"
   ```
   All test suites must exit with code 0.
3. **Invalidation Conditions**:
   - Compaction triggering below 750,000 tokens during normal generation.
   - Failure to preserve recent 4 turns when compressing.
   - `usageRatio` exceeding 1.0f or returning `NaN` / `Infinity` when `maxTokens` is zero or token count exceeds 1,048,576.
   - Loss of session metadata when `/clear` is executed.
