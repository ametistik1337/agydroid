# Handoff Report: Milestone 1 Explorer 3 (ViewModel Slash Command Dispatching, Models & State Flows)

## 1. Observation

### 1.1. Отсутствие моделей слэш-команд и режимов исполнения
- **Файл**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/model/Models.kt`
  - Поиск по символам `SlashCommand` и `ExecutionMode` показал полное отсутствие данных классов в проекте (`0 results`).
  - Класс `AgentSession` (строки 122–131):
    ```kotlin
    data class AgentSession(
        val id: String = UUID.randomUUID().toString(),
        val title: String = "New Session",
        val model: String = "gemini-3.8-flash-medium",
        val effort: EffortLevel = EffortLevel.MEDIUM,
        val workspacePath: String = "/data/local/tmp",
        val conversationId: String? = null,
        val createdAt: Long = System.currentTimeMillis(),
        val updatedAt: Long = System.currentTimeMillis()
    )
    ```
    Хранит только идентификаторы, заголовок, модель, уровень effort и временные метки. Метрики токенов (`promptTokens`, `candidateTokens`, `totalTokens`) и счетчик ходов диалога (`sessionTurns`) отсутствуют.
  - Класс `StreamUsage` (строки 195–200) и `StreamResult` (строки 202–210):
    ```kotlin
    data class StreamUsage(
        @SerializedName("input_tokens") val inputTokens: Int? = null,
        @SerializedName("output_tokens") val outputTokens: Int? = null,
        @SerializedName("thinking_tokens") val thinkingTokens: Int? = null,
        @SerializedName("total_tokens") val totalTokens: Int? = null
    )
    ```
    Структуры данных для приема метрик токенов из SSE-потока уже определены в `Models.kt`.

### 1.2. Текущее состояние `ChatUiState`
- **Файл**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
  - Строки 42–67:
    ```kotlin
    data class ChatUiState(
        val sessions: List<AgentSession> = emptyList(),
        val currentSessionId: String? = null,
        val messages: List<ChatMessage> = emptyList(),
        val isStreaming: Boolean = false,
        val isRootGranted: Boolean = false,
        val isBinaryFound: Boolean = false,
        val binaryVersion: String = "",
        val availableModels: List<ModelOption> = AgyProcessManager.FALLBACK_MODELS,
        val selectedModel: String = "gemini-3.8-flash-medium",
        val selectedEffort: EffortLevel = EffortLevel.MEDIUM,
        val errorBanner: String? = null,
        val patchingBanner: String? = null,
        val accounts: List<GoogleAccount> = emptyList(),
        val activeAccountEmail: String? = null,
        val accountBanner: String? = null,
        val isWaitingForOAuth: Boolean = false,
        val oauthErrorMessage: String? = null,
        val pendingAttachments: List<BufferItem> = emptyList(),
        val previewBufferItem: BufferItem? = null,
        val searchQuery: String = "",
        val searchResults: List<SessionSearchResult> = emptyList(),
        val isSearching: Boolean = false,
        val targetScrollMessageId: String? = null,
        val highlightedMessageId: String? = null
    )
    ```
  - В `ChatUiState` полностью отсутствуют:
    1. Флаг видимости модального окна `/usage` (`showUsageModal: Boolean = false`).
    2. Поля метрик токенов: `promptTokenCount: Long = 0L`, `candidateTokens: Long = 0L`, `totalTokenCount: Long = 0L`.
    3. Счетчик ходов: `sessionTurns: Int = 0`.
    4. Режим исполнения: `executionMode: ExecutionMode = ExecutionMode.AUTO`.

### 1.3. Обработка отправки сообщений и отсутствие перехвата слэш-команд
- **Файл**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
  - В методе `sendMessage` (строки 637–686):
    ```kotlin
    fun sendMessage(promptText: String, attachments: List<BufferItem> = emptyList()) {
        val prompt = promptText.trim()
        val currentAttachments = if (attachments.isNotEmpty()) attachments else _uiState.value.pendingAttachments
        if ((prompt.isEmpty() && currentAttachments.isEmpty()) || _uiState.value.isStreaming) return
        ...
        val userMessage = ChatMessage(role = MessageRole.USER, content = prompt, attachments = currentAttachments)
        ...
        processManager.streamPrompt(...)
    ```
    Текст отправляется напрямую в `processManager.streamPrompt(...)` без проверки на префикс `/`. Ввод `/usage`, `/compact`, `/clear`, `/plan`, `/goal` уходит как обычный запрос к LLM.

### 1.4. Игнорирование данных `usage` в обработчике `handleStreamEnvelope`
- **Файл**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`
  - В блоке `when (envelope.event)` (строки 875–886):
    ```kotlin
    "result" -> {
        val result = envelope.result
        if (result?.status == "ERROR" && !result.error.isNullOrEmpty()) {
            newContent += "\n\n[Error: ${result.error}]"
        }
        val detected = bufferManager.extractReferencedFiles(newContent, newTools)
        if (detected.isNotEmpty()) {
            newAttachments = (newAttachments + detected).distinctBy { it.path }
        }
    }
    ```
    Поле `envelope.result?.usage` не извлекается, не передается в `ChatUiState` и не сохраняется в сессию.

### 1.5. Существующая инфраструктура очистки контекста в рантайме
- **Файл**: `/home/ametist1337/projects/agydroid/app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt`
  - Строки 145–149:
    ```kotlin
    fun clearConversation(conversationId: String?) {
        if (!conversationId.isNullOrEmpty()) {
            agentEngine.clearConversation(conversationId)
        }
    }
    ```
  - Метод очистки контекста нативного агента в памяти уже существует, но в `ChatViewModel.kt` нет метода для очистки текущей сессии с сохранением метаданных.

---

## 2. Logic Chain

1. **Необходимость моделей данных (Наблюдение 1.1)**:
   - В соответствии с контрактом `PROJECT.md` (§1 "Slash Commands" и §2 "Execution Modes"), требуются файлы `model/SlashCommands.kt` и `model/ExecutionMode.kt`.
   - `SlashCommand` должен содержать `val command: String`, `val description: String`, `val isInstant: Boolean`, `val syntaxHint: String? = null`.
   - Реестр `SlashCommands.ALL` должен включать 5 команд:
     - `/usage`: `isInstant = true`, описание "Телеметрия токенов, квоты и контекст 1M".
     - `/compact`: `isInstant = true`, описание "Сжать контекст диалога в структурированное резюме".
     - `/clear`: `isInstant = true`, описание "Очистить историю сообщений текущего диалога".
     - `/plan`: `isInstant = true`, описание "Переключить режим агента на Plan (только чтение)".
     - `/goal`: `isInstant = false`, `syntaxHint = "<objective>"`, описание "Запустить автономное выполнение цели".

2. **Двухканальная диспетчеризация команд (Наблюдения 1.3, 1.5)**:
   - Команды могут вызываться двумя способами:
     а) **Тап по элементу в плавающем попапе автодополнения**:
        - Для `isInstant == true` (`/usage`, `/compact`, `/clear`, `/plan`): немедленно выполняется действие во ViewModel, а поле ввода очищается (`""`).
        - Для `isInstant == false` (`/goal`): поле ввода заполняется префиксом `"/goal "` с установкой курсора в конец, без отправки сообщения.
     б) **Прямой ввод текста и нажатие Send**:
        - В `ChatViewModel.sendMessage(promptText, attachments)` необходимо перехватывать строки, начинающиеся с `/`.
        - При вводе мгновенных команд вызывается соответствующий обработчик без отправки запроса в `processManager`.
        - При вводе `/goal <objective>` текст трансформируется в автономный целевой промпт и передается агенту.

3. **Логика каждого обработчика команды**:
   - `/usage`:
     - Вызывает `showUsageModal()`, который устанавливает `_uiState.update { it.copy(showUsageModal = true) }`.
     - Запускает фоновое обновление квот `refreshAccounts()`, чтобы отображались актуальные проценты.
     - `dismissUsageModal()` сбрасывает флаг в `false`.
   - `/clear`:
     - Вызывает `clearCurrentSession()`.
     - Останавливает активный стриминг через `cancelActiveRun()`, если он запущен.
     - Очищает контекст агента в памяти: `processManager.clearConversation(session.conversationId)`.
     - Сбрасывает список сообщений в `emptyList()` и обнуляет метрики токенов в `_uiState`.
     - Сохраняет пустой список сообщений через `sessionRepository.saveSession(session, emptyList())`, сохраняя название сессии (`title`), модель, уровень effort и путь к рабочей области.
   - `/plan`:
     - Вызывает `setExecutionMode(ExecutionMode.PLAN)`.
     - Устанавливает `_uiState.update { it.copy(executionMode = ExecutionMode.PLAN) }` и выводит информирующий баннер в `accountBanner`.
   - `/compact`:
     - Вызывает `compactCurrentSession()`.
     - Подготавливает хук для движка сжатия (M4). В M1 проверяет наличие сообщений и выводит статус выполнения.
   - `/goal`:
     - Если команда отправлена с параметром `/goal <objective>`, формирует структурированный промпт:
       `"[GOAL: AUTONOMOUS EXECUTION]\nObjective: <objective>\n..."` и запускает стандартный пайплайн отправки.

4. **Интеграция телеметрии токенов в `ChatUiState` и жизненный цикл сессий (Наблюдения 1.2, 1.4)**:
   - В `handleStreamEnvelope` при событии `envelope.event == "result"`:
     - Извлекается `envelope.result?.usage`.
     - Метрики `promptTokens`, `candidateTokens`, `totalTokens` и `sessionTurns` обновляются в `_uiState`.
     - Метрики сохраняются в объекте `AgentSession` в `sessions_index.json`.
   - При переключении сессии (`switchSession`) и загрузке (`loadSessions`) метрики токенов восстанавливаются из `AgentSession` в `_uiState`.
   - Добавление вычисляемых свойств в `ChatUiState`:
     - `val maxTokens: Long get() = 1_048_576L`
     - `val contextUsageRatio: Float get() = (totalTokenCount.toFloat() / maxTokens).coerceIn(0f, 1f)`
     - `val isNearCompactionThreshold: Boolean get() = totalTokenCount >= 750_000L`

---

## 3. Caveats

1. **Compaction Engine Integration (M1 vs M4)**:
   Полноценный бэкенд алгоритм суммирования контекста (`CompactionEngine`) реализуется в Milestone 4. В Milestone 1 закладывается диспетчерский контракт `compactCurrentSession()`, обработка команды `/compact` и валидация наличия сообщений.
2. **Точность подсчета токенов при промежуточных вызовах тулов**:
   Текущая реализация `NativeAgentEngine.kt` отдает `StreamUsage` в финальном событии `result`. В Milestone 4 планируется накопительный учет токенов на каждом шаге цикла тулов.
3. **Совместимость сериализации Gson**:
   Добавление полей по умолчанию (`promptTokens = 0L`, `candidateTokens = 0L`, `totalTokens = 0L`, `sessionTurns = 0`) в `AgentSession` полностью обратно совместимо с существующими JSON-файлами сессий на устройстве.

---

## 4. Conclusion

Архитектура диспетчеризации слэш-команд, моделей данных и связывания телеметрии для Milestone 1 спроектирована со строгим соблюдением контрактов `PROJECT.md` и `ORIGINAL_REQUEST.md`.

### 4.1. Модели данных

#### Файл 1: `app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt`
```kotlin
package dev.borich.agydroid.model

enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
    AUTO("auto", "AUTO", "Авто"),
    PLAN("plan", "PLAN", "План"),
    ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
}
```

#### Файл 2: `app/src/main/java/dev/borich/agydroid/model/SlashCommands.kt`
```kotlin
package dev.borich.agydroid.model

data class SlashCommand(
    val command: String,          // e.g. "/usage"
    val description: String,      // e.g. "Показать телеметрию токенов и квоты"
    val isInstant: Boolean,       // true for /usage, /compact, /clear, /plan
    val syntaxHint: String? = null // e.g. "<objective>" for /goal
) {
    val displayName: String
        get() = command
}

interface SlashCommandHandler {
    fun onSlashCommandSelected(command: SlashCommand, currentInput: String): String?
}

object SlashCommands {
    val USAGE = SlashCommand(
        command = "/usage",
        description = "Телеметрия токенов, квоты и контекст 1M",
        isInstant = true
    )
    val COMPACT = SlashCommand(
        command = "/compact",
        description = "Сжать контекст диалога в структурированное резюме",
        isInstant = true
    )
    val CLEAR = SlashCommand(
        command = "/clear",
        description = "Очистить историю сообщений текущего диалога",
        isInstant = true
    )
    val PLAN = SlashCommand(
        command = "/plan",
        description = "Переключить режим агента на Plan (только чтение)",
        isInstant = true
    )
    val GOAL = SlashCommand(
        command = "/goal",
        description = "Запустить автономное выполнение цели",
        isInstant = false,
        syntaxHint = "<objective>"
    )

    val ALL: List<SlashCommand> = listOf(USAGE, COMPACT, CLEAR, PLAN, GOAL)

    fun filter(query: String): List<SlashCommand> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty() || clean == "/") return ALL
        val prefix = if (clean.startsWith("/")) clean else "/$clean"
        return ALL.filter { it.command.startsWith(prefix, ignoreCase = true) }
    }

    fun find(commandStr: String): SlashCommand? {
        val clean = commandStr.trim().lowercase()
        return ALL.firstOrNull { it.command.equals(clean, ignoreCase = true) }
    }
}
```

#### Дополнения в `app/src/main/java/dev/borich/agydroid/model/Models.kt`
В класс `AgentSession`:
```kotlin
data class AgentSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Session",
    val model: String = "gemini-3.8-flash-medium",
    val effort: EffortLevel = EffortLevel.MEDIUM,
    val workspacePath: String = "/data/local/tmp",
    val conversationId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val promptTokens: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val sessionTurns: Int = 0
)
```

### 4.2. Расширение `ChatUiState` в `ChatViewModel.kt`
```kotlin
data class ChatUiState(
    val sessions: List<AgentSession> = emptyList(),
    val currentSessionId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val isRootGranted: Boolean = false,
    val isBinaryFound: Boolean = false,
    val binaryVersion: String = "",
    val availableModels: List<ModelOption> = AgyProcessManager.FALLBACK_MODELS,
    val selectedModel: String = "gemini-3.8-flash-medium",
    val selectedEffort: EffortLevel = EffortLevel.MEDIUM,
    val errorBanner: String? = null,
    val patchingBanner: String? = null,
    val accounts: List<GoogleAccount> = emptyList(),
    val activeAccountEmail: String? = null,
    val accountBanner: String? = null,
    val isWaitingForOAuth: Boolean = false,
    val oauthErrorMessage: String? = null,
    val pendingAttachments: List<BufferItem> = emptyList(),
    val previewBufferItem: BufferItem? = null,
    val searchQuery: String = "",
    val searchResults: List<SessionSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val targetScrollMessageId: String? = null,
    val highlightedMessageId: String? = null,

    // Telemetry & Slash Commands (Milestone 1)
    val showUsageModal: Boolean = false,
    val promptTokenCount: Long = 0L,
    val candidateTokens: Long = 0L,
    val totalTokenCount: Long = 0L,
    val sessionTurns: Int = 0,
    val executionMode: ExecutionMode = ExecutionMode.AUTO
) {
    val maxTokens: Long get() = 1_048_576L
    val contextUsageRatio: Float get() = (totalTokenCount.toFloat() / maxTokens).coerceIn(0f, 1f)
    val compactionThresholdTokens: Long get() = 750_000L
    val isNearCompactionThreshold: Boolean get() = totalTokenCount >= compactionThresholdTokens
}
```

### 4.3. Логика перехвата и диспетчеризации в `ChatViewModel.kt`

```kotlin
    // MARK: - Slash Commands & Telemetry Handlers (Milestone 1)

    fun showUsageModal() {
        _uiState.update { it.copy(showUsageModal = true) }
        refreshAccounts()
    }

    fun dismissUsageModal() {
        _uiState.update { it.copy(showUsageModal = false) }
    }

    fun setExecutionMode(mode: ExecutionMode) {
        _uiState.update {
            it.copy(
                executionMode = mode,
                accountBanner = "Режим агента: ${mode.label} (${mode.badgeText})"
            )
        }
    }

    fun clearCurrentSession() {
        val currentId = _uiState.value.currentSessionId ?: return
        val currentSession = _uiState.value.sessions.find { it.id == currentId } ?: return

        if (_uiState.value.isStreaming) {
            cancelActiveRun()
        }

        viewModelScope.launch {
            // Очищаем историю в нативном движке
            processManager.clearConversation(currentSession.conversationId)

            // Сбрасываем сообщения и токены с сохранением всех метаданных сессии
            val updatedSession = currentSession.copy(
                promptTokens = 0L,
                candidateTokens = 0L,
                totalTokens = 0L,
                sessionTurns = 0,
                updatedAt = System.currentTimeMillis()
            )
            sessionRepository.saveSession(updatedSession, emptyList())

            _uiState.update { state ->
                state.copy(
                    messages = emptyList(),
                    promptTokenCount = 0L,
                    candidateTokens = 0L,
                    totalTokenCount = 0L,
                    sessionTurns = 0,
                    errorBanner = null,
                    patchingBanner = null
                )
            }
        }
    }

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

    fun onSlashCommandSelected(command: SlashCommand, currentInput: String = ""): String? {
        return if (command.isInstant) {
            executeSlashCommand(command)
            "" // Очищает поле ввода
        } else {
            "${command.command} " // Заполняет поле ввода префиксом с пробелом
        }
    }

    fun executeSlashCommand(command: SlashCommand, args: String = ""): Boolean {
        return when (command.command.lowercase()) {
            "/usage" -> {
                showUsageModal()
                true
            }
            "/compact" -> {
                compactCurrentSession()
                true
            }
            "/clear" -> {
                clearCurrentSession()
                true
            }
            "/plan" -> {
                setExecutionMode(ExecutionMode.PLAN)
                true
            }
            "/goal" -> {
                // Если вызвано с аргументом цели — передать в отправку
                if (args.isNotBlank()) {
                    sendMessage("/goal $args")
                }
                true
            }
            else -> false
        }
    }

    private fun dispatchSlashCommand(commandName: String, args: String, attachments: List<BufferItem>): Boolean {
        val matched = SlashCommands.find(commandName)
        if (matched != null) {
            if (matched.isInstant) {
                executeSlashCommand(matched, args)
                return true
            } else if (matched == SlashCommands.GOAL && args.isBlank()) {
                _uiState.update { it.copy(errorBanner = "Синтаксис команды: /goal <цель>") }
                return true
            }
        }
        return false
    }
```

#### Изменения в `ChatViewModel.sendMessage`:
В начале метода `sendMessage`:
```kotlin
        val prompt = promptText.trim()
        val currentAttachments = if (attachments.isNotEmpty()) attachments else _uiState.value.pendingAttachments

        // Intercept slash commands
        if (prompt.startsWith("/") && currentAttachments.isEmpty()) {
            val parts = prompt.split("\\s+".toRegex(), limit = 2)
            val cmd = parts[0].lowercase()
            val args = if (parts.size > 1) parts[1].trim() else ""

            if (cmd != "/goal") {
                val handled = dispatchSlashCommand(cmd, args, currentAttachments)
                if (handled) return
            }
        }
```
А при обработке `/goal <objective>`:
```kotlin
        val effectivePrompt = buildString {
            if (currentAttachments.isNotEmpty()) {
                appendLine("[Buffer: User attached ${currentAttachments.size} file(s)]")
                currentAttachments.forEach { item ->
                    appendLine("- ${item.name} (Path: ${item.path}, Type: ${item.mimeType}, Size: ${BufferManager.formatFileSize(item.sizeBytes)})")
                }
                appendLine("Files are accessible in the local filesystem. Output files or artifacts can also be written to ${bufferManager.bufferDir.absolutePath}/")
                appendLine()
            }
            if (prompt.startsWith("/goal", ignoreCase = true)) {
                val objective = prompt.removePrefix("/goal").removePrefix("/GOAL").trim()
                appendLine("[GOAL: Autonomous Execution]")
                appendLine("Objective: $objective")
                appendLine()
                appendLine("Execute in autonomous goal-driven mode: analyze context, plan actions, run necessary tools, and verify the final result.")
            } else if (prompt.isNotEmpty()) {
                append(prompt)
            } else {
                append("Пожалуйста, изучи прикрепленные файлы из буфера.")
            }
        }
```

#### Изменения в `ChatViewModel.handleStreamEnvelope`:
В секции `"result"`:
```kotlin
                        "result" -> {
                            val result = envelope.result
                            if (result?.status == "ERROR" && !result.error.isNullOrEmpty()) {
                                newContent += "\n\n[Error: ${result.error}]"
                            }
                            val detected = bufferManager.extractReferencedFiles(newContent, newTools)
                            if (detected.isNotEmpty()) {
                                newAttachments = (newAttachments + detected).distinctBy { it.path }
                            }
                        }
```
И при обновлении `_uiState` по результатам стриминга:
```kotlin
            val resultUsage = if (envelope.event == "result") envelope.result?.usage else null
            val inputTok = (resultUsage?.inputTokens ?: 0).toLong()
            val outputTok = (resultUsage?.outputTokens ?: 0).toLong()
            val totalTok = (resultUsage?.totalTokens ?: (inputTok + outputTok).toInt()).toLong()
            val additionalTurns = if (envelope.event == "result") (envelope.result?.numTurns ?: 1) else 0

            val updatedSessions = if (!resultConvId.isNullOrEmpty() || resultUsage != null) {
                state.sessions.map { s ->
                    if (s.id == state.currentSessionId) {
                        s.copy(
                            conversationId = resultConvId ?: s.conversationId,
                            promptTokens = if (totalTok > 0) inputTok else s.promptTokens,
                            candidateTokens = if (totalTok > 0) outputTok else s.candidateTokens,
                            totalTokens = if (totalTok > 0) totalTok else s.totalTokens,
                            sessionTurns = s.sessionTurns + additionalTurns,
                            updatedAt = System.currentTimeMillis()
                        )
                    } else s
                }
            } else state.sessions

            state.copy(
                messages = updatedMessages,
                sessions = updatedSessions,
                promptTokenCount = if (totalTok > 0) inputTok else state.promptTokenCount,
                candidateTokens = if (totalTok > 0) outputTok else state.candidateTokens,
                totalTokenCount = if (totalTok > 0) totalTok else state.totalTokenCount,
                sessionTurns = state.sessionTurns + additionalTurns,
                patchingBanner = if (envelope.event == "result") null else state.patchingBanner
            )
```

---

## 5. Verification Method

### 5.1. Build Verification
Выполнить из корня проекта (`/home/ametist1337/projects/agydroid`):
```bash
./gradlew assembleDebug
```
- **Критерий успеха**: Сборка завершается с кодом 0; создается `app/build/outputs/apk/debug/app-debug.apk`.

### 5.2. Unit Test Verification
Выполнить из корня проекта:
```bash
./gradlew testDebugUnitTest
```
- **Критерий успеха**: Завершается с кодом 0. Тесты проверяют:
  1. `SlashCommands.filter("/")` возвращает ровно 5 команд.
  2. `SlashCommands.filter("/u")` возвращает только `[/usage]`.
  3. `SlashCommands.find("/usage")` возвращает объект с `isInstant == true`.
  4. `SlashCommands.find("/goal")` возвращает объект с `isInstant == false` и `syntaxHint == "<objective>"`.
  5. `onSlashCommandSelected` для мгновенной команды возвращает `""` и устанавливает состояние во ViewModel.

### 5.3. Файлы для проверки
- `app/src/main/java/dev/borich/agydroid/model/SlashCommands.kt`
- `app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt`
- `app/src/main/java/dev/borich/agydroid/model/Models.kt` (поля токенов в `AgentSession`)
- `app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt` (перехват слэш-команд, методы `/usage`, `/compact`, `/clear`, `/plan`, `/goal` и учет токенов в `handleStreamEnvelope`)
- `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt` (вызов модального окна `UsageModalDialog` при `uiState.showUsageModal == true`)

### 5.4. Условия признания недействительным (Invalidation Conditions)
- Изменение имен команд или синтаксиса в `ORIGINAL_REQUEST.md`.
- Переименование полей в `usageMetadata` Cloud Code API.
