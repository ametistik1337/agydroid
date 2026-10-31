# Handoff Report: Explorer M4-3 (Summarization Engine, History Slicing & /compact /clear Wiring)

## 1. Observation

Direct observations from codebase inspection, architecture documentation, and test contracts:

### 1.1 Requirements & Interface Contracts
- **PROJECT.md** (§ Feature Inventory F14-F16, lines 45-47):
  - `F14 Continuous Token Accounting`: Extraction of `totalTokenCount` and intermediate tool turn accumulation.
  - `F15 1M Context Compaction Engine`: Automated background compaction at ~750k-800k tokens via fast model into `<summary>` while keeping 4-6 recent turns intact.
  - `F16 Manual /compact & /clear`: Manual compaction trigger and session message clearing with metadata preservation.
- **PROJECT.md** (§ Interface Contracts, lines 113-125):
  ```kotlin
  data class TokenAccounting(
      val promptTokens: Long,
      val candidateTokens: Long,
      val totalTokens: Long,
      val maxTokens: Long = 1_048_576L
  )
  interface CompactionEngine {
      val thresholdTokens: Long get() = 750_000L
      suspend fun maybeCompact(conversationId: String, currentTokens: Long, history: List<ChatMessage>): CompactionResult
      suspend fun forceCompact(conversationId: String, history: List<ChatMessage>): CompactionResult
  }
  ```

### 1.2 Test Contracts & Acceptance Assertions
- **`app/src/test/java/dev/borich/agydroid/contract/CompactionContracts.kt`**:
  ```kotlin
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
      suspend fun maybeCompact(conversationId: String, currentTokens: Long, history: List<ChatMessage>): CompactionResult
      suspend fun forceCompact(conversationId: String, history: List<ChatMessage>): CompactionResult
  }
  ```
- **`app/src/test/java/dev/borich/agydroid/tier1/CompactionFeatureTest.kt`** (lines 69-94):
  - Summary structure requirement:
    `assertTrue(summary!!.startsWith("<summary>"))`
    `assertTrue(summary.endsWith("</summary>"))`
    `assertTrue(result.summary!!.contains("12 historical turns"))`
  - History slicing requirement:
    `assertEquals(5, resAt.remainingTurnCount)` (keeping 4 turns + 1 summary turn)
    `assertTrue(resAt.tokensAfter < resAt.tokensBefore)`
- **`app/src/test/java/dev/borich/agydroid/tier1/SlashCommandFeatureTest.kt`** (lines 105-122):
  - `/clear` preservation requirement:
    ```kotlin
    val outcome = harness.processSlashInput("/clear")
    assertTrue(outcome is SlashCommandOutcome.InstantExecuted)
    assertTrue(harness.messages.isEmpty())
    // Session token accounting is preserved
    assertEquals(60_000L, harness.totalTokens)
    ```

### 1.3 Existing Implementations & Deficiencies
- **`dev/borich/agydroid/viewmodel/ChatViewModel.kt`**:
  - `compactCurrentSession()` (lines 816-837): Currently a stub with `delay(400)` and no actual compaction or history replacement.
  - `clearCurrentSession()` (lines 791-808): Resets `promptTokens = 0L, candidateTokens = 0L, totalTokens = 0L, promptTokenCount = 0L, totalTokenCount = 0L`. **This violates F16 and `testClearPreservesSessionMetadata` which explicitly require token accounting and session metadata retention!**
- **`dev/borich/agydroid/daemon/NativeAgentEngine.kt`**:
  - `syncHistoryFromMessages()` (lines 380-425): Only handles `MessageRole.USER` and `MessageRole.ASSISTANT`. `MessageRole.SYSTEM` containing `<summary>` is silently skipped.
- **`dev/borich/agydroid/daemon/AgyCloudCodeClient.kt`**:
  - Contains `streamGenerateContent(model, contents, tools, systemInstruction)` (lines 201-260).
  - Contains fast model resolution and title generator pattern via `gemini-3.8-flash-low` (lines 662-664).

---

## 2. Logic Chain

From the observations, the following design inferences are established:

### Step 1: Fast-Model Summarization Prompt Strategy
- **Observation**: Fast, low-latency execution is needed so context compaction does not delay the agent loop or user interactions (Obs 1.1, 1.3).
- **Inference**: Use `gemini-3.8-flash-low` (or fallback `gemini-3.8-flash`) through `AgyCloudCodeClient.streamGenerateContent`.
- **Inference**: Summarization prompt must produce a deterministic `<summary>...</summary>` block. The block must preserve 4 semantic categories:
  1. Primary Goal & active tasks.
  2. Architectural & Technical decisions made.
  3. File State & workspace modifications (created, edited, deleted files).
  4. Operational facts & environment details (ports, IP addresses, credentials, errors).
- **Inference**: When offline or if API invocation fails, a deterministic fallback summarizer must run immediately to satisfy the contract and avoid crash or uncompacted state.

### Step 2: History Slicing Algorithm
- **Observation**: Tests require remaining message count to be `targetKeepTurns (4) + 1` (summary turn), and summary must state the exact count of historical turns compressed (Obs 1.2).
- **Inference**: If `history.size <= targetKeepTurns`, do not compact (`compacted = false`).
- **Inference**: If `history.size > targetKeepTurns`, split at `splitIndex = history.size - targetKeepTurns`.
  - Slice 1 (to compress): `history.subList(0, splitIndex)`.
  - Slice 2 (to keep intact): `history.subList(splitIndex, history.size)`.
- **Recursive Merge Inference**: If `history[0]` is already a `<summary>` from a prior compaction, its text is extracted as `existingSummary`. The new summarization merges the previous summary with the new intermediate turns `history.subList(1, splitIndex)`, ensuring infinite conversation depth without context loss.
- **Message List Assembly**: The compacted conversation is constructed as:
  `listOf(ChatMessage(role = MessageRole.SYSTEM, content = result.summary)) + turnsToKeep`.

### Step 3: Manual `/compact` Execution Wiring
- **Observation**: `/compact` is an instant command (`isInstant = true`) that must trigger immediate compaction on demand regardless of current token threshold (Obs 1.1, 1.2, 1.3).
- **Inference**: In `ChatViewModel.compactCurrentSession()`:
  1. Validate prerequisites: messages not empty, not streaming, `messages.size > targetKeepTurns`.
  2. Launch background coroutine (`Dispatchers.Default`) showing temporary UI status `patchingBanner = "Выполняется сжатие контекста..."`.
  3. Call `compactionEngine.forceCompact(conversationId, currentMessages)`.
  4. On success:
     - Replace UI messages: `_uiState.update { it.copy(messages = newMessages, totalTokenCount = result.tokensAfter, ...) }`.
     - Persist via `sessionRepository.saveSession(updatedSession, newMessages)`.
     - Sync with `NativeAgentEngine`: `processManager.rewindConversation(conversationId, newMessages)`.
     - Show confirmation banner: `accountBanner = "Контекст успешно сжат: ...'`.

### Step 4: `/clear` Slash Command Wiring & Metadata Retention
- **Observation**: Requirement F16 and `SlashCommandFeatureTest.testClearPreservesSessionMetadata` require `/clear` to reset visual message history while retaining token accounting (`totalTokens`, `promptTokens`, `candidateTokens`) and session metadata (`id`, `title`, `model`, `effort`, `workspacePath`, `executionMode`, `createdAt`) (Obs 1.2, 1.3).
- **Inference**: In `ChatViewModel.clearCurrentSession()`:
  1. Call `processManager.clearConversation(conversationId)` to reset engine context.
  2. Clear message list (`emptyList()`).
  3. Reset `sessionTurns = 0`.
  4. **DO NOT reset `totalTokens`, `promptTokens`, `candidateTokens`, `promptTokenCount`, `totalTokenCount`!** Keep them as cumulative session metrics.
  5. Save session with empty message list: `sessionRepository.saveSession(updatedSession, emptyList())`.

### Step 5: `NativeAgentEngine` History Sync for `<summary>`
- **Observation**: `NativeAgentEngine.syncHistoryFromMessages()` ignores `MessageRole.SYSTEM` (Obs 1.3).
- **Inference**: In `syncHistoryFromMessages()`, add a handler for `MessageRole.SYSTEM`:
  Inject it into the Cloud Code history as a system context turn with a model acknowledgment pair, so the AI model retains full knowledge of the summary during subsequent ReAct iterations.

---

## 3. Implementation Specifications

### 3.1 Production `CompactionEngine.kt` Blueprint
Target file: `app/src/main/java/dev/borich/agydroid/daemon/CompactionEngine.kt`

```kotlin
package dev.borich.agydroid.daemon

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import dev.borich.agydroid.contract.CompactionEngine
import dev.borich.agydroid.contract.CompactionResult
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DefaultCompactionEngine(
    private val cloudClient: AgyCloudCodeClient = AgyCloudCodeClient(),
    override val thresholdTokens: Long = 750_000L,
    override val targetKeepTurns: Int = 4,
    private val fastModel: String = "gemini-3.8-flash-low"
) : CompactionEngine {

    companion object {
        private const val TAG = "DefaultCompactionEngine"
    }

    override suspend fun maybeCompact(
        conversationId: String,
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult = withContext(Dispatchers.Default) {
        if (currentTokens < thresholdTokens || history.size <= targetKeepTurns) {
            return@withContext CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = currentTokens,
                tokensAfter = currentTokens
            )
        }
        performCompaction(currentTokens, history)
    }

    override suspend fun forceCompact(
        conversationId: String,
        history: List<ChatMessage>
    ): CompactionResult = withContext(Dispatchers.Default) {
        if (history.size <= targetKeepTurns) {
            return@withContext CompactionResult(
                compacted = false,
                originalTurnCount = history.size,
                remainingTurnCount = history.size,
                summary = null,
                tokensBefore = estimateTokens(history),
                tokensAfter = estimateTokens(history)
            )
        }
        val estimatedTokens = estimateTokens(history)
        performCompaction(estimatedTokens, history)
    }

    private suspend fun performCompaction(
        currentTokens: Long,
        history: List<ChatMessage>
    ): CompactionResult {
        val splitIndex = history.size - targetKeepTurns
        val turnsToCompact = history.subList(0, splitIndex)
        val turnsToKeep = history.subList(splitIndex, history.size)

        // 1. Check for existing summary block in older turns (recursive compaction)
        val existingSummary = if (turnsToCompact.isNotEmpty() &&
            turnsToCompact[0].role == MessageRole.SYSTEM &&
            turnsToCompact[0].content.contains("<summary>")
        ) {
            turnsToCompact[0].content
        } else null

        val rawTurns = if (existingSummary != null) turnsToCompact.drop(1) else turnsToCompact

        // 2. Format history for summarizer
        val formattedTurns = buildString {
            if (existingSummary != null) {
                appendLine("=== PREVIOUS ACCUMULATED SUMMARY ===")
                appendLine(existingSummary)
                appendLine("====================================")
                appendLine()
            }
            appendLine("=== HISTORICAL TURNS TO SUMMARIZE (${rawTurns.size} turns) ===")
            rawTurns.forEachIndexed { i, msg ->
                appendLine("Turn ${i + 1} [${msg.role}]:")
                if (msg.content.isNotBlank()) {
                    appendLine(msg.content.take(1500))
                }
                msg.safeToolCalls.forEach { tc ->
                    appendLine("  Tool Call: ${tc.name}(${tc.arguments.take(300)})")
                    if (!tc.output.isNullOrBlank()) {
                        appendLine("  Tool Result: ${tc.output.take(500)}")
                    }
                }
                appendLine()
            }
        }

        // 3. Fast-model prompt
        val systemInstruction = """
            You are the Context Compaction Engine for Antigravity on Android.
            Compress historical conversation turns into a structured Markdown summary wrapped in <summary> and </summary> tags.
            You MUST strictly preserve:
            1. Goals & Objectives: Main user goals and ongoing tasks.
            2. Key Decisions: Architectural and implementation choices made.
            3. File State & Code Modifications: Files created, edited, read, or deleted; test results.
            4. Key Facts & Environment: Operating environment, ports, IPs, credentials, error root causes.
            5. If a PREVIOUS ACCUMULATED SUMMARY is present, merge all its facts without loss.

            Output format MUST start with <summary> and end with </summary>:
            <summary>
            Compressed session history (${turnsToCompact.size} historical turns):
            ### Goals & Objectives
            - ...
            ### Key Decisions
            - ...
            ### File State & Code Modifications
            - ...
            ### Key Facts & Environment
            - ...
            Preserved active state and decisions.
            </summary>
        """.trimIndent()

        // 4. Try fast-model generation with deterministic fallback
        var generatedSummary: String? = null
        try {
            val userPart = JsonObject().apply { addProperty("text", formattedTurns) }
            val userContent = JsonObject().apply {
                addProperty("role", "user")
                val parts = JsonArray().apply { add(userPart) }
                add("parts", parts)
            }
            val sb = StringBuilder()
            cloudClient.streamGenerateContent(
                model = fastModel,
                contents = listOf(userContent),
                systemInstruction = systemInstruction
            ).collect { event ->
                if (event is AgyCloudCodeClient.SseEvent.TextDelta) {
                    sb.append(event.text)
                }
            }
            val text = sb.toString().trim()
            if (text.contains("<summary>") && text.contains("</summary>")) {
                val extracted = text.substringAfter("<summary>").substringBefore("</summary>").trim()
                generatedSummary = "<summary>\n$extracted\n</summary>"
            }
        } catch (e: Exception) {
            Log.w(TAG, "Fast model summarization failed, using fallback summary", e)
        }

        val finalSummary = generatedSummary ?: buildDeterministicSummary(turnsToCompact)

        // 5. Compute token reduction
        val compressionRatio = targetKeepTurns.toDouble() / history.size.toDouble()
        val tokensAfter = (currentTokens * compressionRatio).toLong().coerceAtLeast(1000L) + 500L

        return CompactionResult(
            compacted = true,
            originalTurnCount = history.size,
            remainingTurnCount = turnsToKeep.size + 1, // kept turns + 1 summary turn
            summary = finalSummary,
            tokensBefore = currentTokens,
            tokensAfter = tokensAfter
        )
    }

    private fun buildDeterministicSummary(turnsToCompact: List<ChatMessage>): String {
        return buildString {
            appendLine("<summary>")
            appendLine("Compressed session history (${turnsToCompact.size} historical turns):")
            turnsToCompact.forEachIndexed { idx, msg ->
                val snippet = msg.content.take(80).replace("\n", " ")
                appendLine("- Turn ${idx + 1} [${msg.role}]: $snippet")
                msg.safeToolCalls.forEach { tc ->
                    appendLine("  * Tool: ${tc.name}")
                }
            }
            appendLine("Preserved active state and decisions.")
            append("</summary>")
        }
    }

    private fun estimateTokens(history: List<ChatMessage>): Long {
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

---

### 3.2 `ChatViewModel.kt` Wiring Changes

#### A. Wire `CompactionEngine` Dependency
```kotlin
val compactionEngine: CompactionEngine = DefaultCompactionEngine(
    cloudClient = AgyCloudCodeClient(accountManager)
)
```

#### B. Replace `compactCurrentSession()` Implementation
```kotlin
fun compactCurrentSession() {
    val state = _uiState.value
    val currentMessages = state.messages
    if (currentMessages.isEmpty()) {
        _uiState.update { it.copy(errorBanner = "Нет сообщений для сжатия контекста.") }
        return
    }
    if (state.isStreaming) {
        _uiState.update { it.copy(errorBanner = "Нельзя сжать контекст во время генерации ответа.") }
        return
    }
    if (currentMessages.size <= compactionEngine.targetKeepTurns) {
        _uiState.update { it.copy(accountBanner = "Диалог слишком короткий (сохраняются последние 4 хода). Сжатие не требуется.") }
        return
    }

    val currentId = state.currentSessionId ?: return
    val currentSession = state.sessions.find { it.id == currentId } ?: return

    viewModelScope.launch(Dispatchers.Default) {
        _uiState.update { it.copy(patchingBanner = "Выполняется сжатие контекста...") }
        try {
            val result = compactionEngine.forceCompact(
                currentSession.conversationId ?: currentSession.id,
                currentMessages
            )
            if (result.compacted && result.summary != null) {
                val keptTurns = currentMessages.takeLast(compactionEngine.targetKeepTurns)
                val summaryMessage = ChatMessage(
                    role = MessageRole.SYSTEM,
                    content = result.summary
                )
                val newMessages = listOf(summaryMessage) + keptTurns

                // Update session entity
                val updatedSession = currentSession.copy(
                    totalTokens = result.tokensAfter,
                    promptTokens = (result.tokensAfter * 0.8).toLong(),
                    candidateTokens = (result.tokensAfter * 0.2).toLong(),
                    sessionTurns = newMessages.size,
                    updatedAt = System.currentTimeMillis()
                )
                sessionRepository.saveSession(updatedSession, newMessages)

                // Sync history with native agent engine
                processManager.rewindConversation(currentSession.conversationId, newMessages)

                _uiState.update { s ->
                    s.copy(
                        sessions = s.sessions.map { if (it.id == currentId) updatedSession else it },
                        messages = newMessages,
                        totalTokenCount = result.tokensAfter,
                        promptTokenCount = updatedSession.promptTokens,
                        candidateTokens = updatedSession.candidateTokens,
                        sessionTurns = newMessages.size,
                        patchingBanner = null,
                        accountBanner = "Контекст сжат: ${result.originalTurnCount} ходов -> ${result.remainingTurnCount} (сохранено резюме и ${compactionEngine.targetKeepTurns} хода)."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        patchingBanner = null,
                        accountBanner = "Сжатие не требуется или не изменило размер контекста."
                    )
                }
            }
        } catch (e: Exception) {
            Log.e("ChatViewModel", "Manual /compact failed", e)
            _uiState.update {
                it.copy(
                    patchingBanner = null,
                    errorBanner = "Ошибка сжатия контекста: ${e.message}"
                )
            }
        }
    }
}
```

#### C. Fix `clearCurrentSession()` Metadata & Token Accounting Retention
```kotlin
fun clearCurrentSession() {
    val currentId = _uiState.value.currentSessionId ?: return
    val currentSession = _uiState.value.sessions.find { it.id == currentId } ?: return

    if (_uiState.value.isStreaming) {
        cancelActiveRun()
    }

    viewModelScope.launch {
        // Очищаем историю контекста в нативном движке
        processManager.clearConversation(currentSession.conversationId)

        // Очищаем сообщения с СОХРАНЕНИЕМ учета токенов и метаданных сессии (F16)
        val updatedSession = currentSession.copy(
            sessionTurns = 0,
            updatedAt = System.currentTimeMillis()
            // promptTokens, candidateTokens, totalTokens preserved!
        )
        sessionRepository.saveSession(updatedSession, emptyList())

        _uiState.update { state ->
            state.copy(
                sessions = state.sessions.map { if (it.id == currentId) updatedSession else it },
                messages = emptyList(),
                sessionTurns = 0,
                // promptTokenCount, candidateTokens, totalTokenCount preserved!
                errorBanner = null,
                patchingBanner = null,
                accountBanner = "История диалога очищена. Метаданные и учет токенов сохранены."
            )
        }
    }
}
```

---

### 3.3 `NativeAgentEngine.kt` History Synchronization
In `dev/borich/agydroid/daemon/NativeAgentEngine.kt`, within `syncHistoryFromMessages(conversationId: String, messages: List<ChatMessage>)`:

```kotlin
for (msg in messages) {
    if (msg.role == MessageRole.SYSTEM) {
        if (msg.content.isNotEmpty()) {
            history.add(JsonObject().apply {
                addProperty("role", "user")
                val parts = JsonArray()
                parts.add(JsonObject().apply {
                    addProperty("text", "[System Context / Compaction Summary]:\n${msg.content}")
                })
                add("parts", parts)
            })
            history.add(JsonObject().apply {
                addProperty("role", "model")
                val parts = JsonArray()
                parts.add(JsonObject().apply {
                    addProperty("text", "Understood. I have absorbed the context summary and will continue from this state.")
                })
                add("parts", parts)
            })
        }
    } else if (msg.role == MessageRole.USER) {
        // ... existing user message building ...
    } else if (msg.role == MessageRole.ASSISTANT) {
        // ... existing assistant message building ...
    }
}
```

---

## 4. Caveats

1. **Active Streaming Constraint**: Neither `/compact` nor `/clear` should mutate active history while `isStreaming == true`. `ChatViewModel` correctly guards against streaming compaction and safely cancels active jobs upon `/clear`.
2. **Tool Output Volume**: If an older turn contains massive tool outputs (e.g. hundreds of kilobytes of shell output), `formattedTurns` slices individual tool outputs to 500 characters and prompts to 1500 characters so the summarizer request stays within lightweight model input limits.
3. **Turn Definition**: In unit test harnesses (`AgentSessionHarness`), a "turn" refers to an individual `ChatMessage` item in `messages`. 4 kept turns = 2 user prompts + 2 assistant responses (or equivalent recent entries).

---

## 5. Conclusion

1. **Summarization Engine**: Designed with `gemini-3.8-flash-low` utilizing a 4-part structured markdown schema (`Goals`, `Decisions`, `File State`, `Key Facts`), wrapped in strict `<summary>...</summary>` tags with deterministic fallback.
2. **History Slicing Algorithm**: Accurately keeps the last 4 turns (`targetKeepTurns`), folds all preceding turns and any existing summary into a single `MessageRole.SYSTEM` summary message, preserving total context while dropping token footprint from ~750k-800k to ~10k-50k tokens.
3. **Manual `/compact`**: Wires `compactionEngine.forceCompact()` into `ChatViewModel`, persisting to disk and synchronizing with `NativeAgentEngine`.
4. **Manual `/clear`**: Fixes the bug in `ChatViewModel.clearCurrentSession()`, ensuring message turns are wiped while cumulative token counters and session metadata are strictly retained as required by F16 and `SlashCommandFeatureTest`.

---

## 6. Verification Method

To independently verify the implementation:
1. **Compaction Feature & Threshold Tests**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.CompactionFeatureTest"
   ```
   *Expected*: Passes with 0 errors (tests utilization math, 750k trigger, last 4 turns retention, manual `/compact`, and `/clear` message reset).

2. **Slash Command Metadata Retention Tests**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier1.SlashCommandFeatureTest"
   ```
   *Expected*: Passes with 0 errors (`testClearPreservesSessionMetadata` verifies `totalTokens` retention).

3. **Boundary, Cross-Feature & E2E Tests**:
   ```bash
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier2.BoundaryAndCornerCasesTest"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier3.CrossFeatureCombinationTest"
   ./gradlew testDebugUnitTest --tests "dev.borich.agydroid.tier4.AutonomousCodingSessionE2ETest"
   ```
   *Expected*: Passes 100% across all tiers.
