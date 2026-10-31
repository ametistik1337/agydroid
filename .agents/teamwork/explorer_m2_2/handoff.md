# Отчет исследования: Интеграция режимов исполнения в NativeAgentEngine (Milestone 2)

## 1. Observation (Фактические наблюдения кодовой базы)

1. **Точка входа и цикл ReAct в `NativeAgentEngine.kt`**:
   - Путь: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`
   - Сигнатура `streamPrompt` (строки 612-620):
     ```kotlin
     fun streamPrompt(
         prompt: String,
         attachments: List<BufferItem> = emptyList(),
         model: String = "gemini-3.8-flash-medium",
         effort: EffortLevel = EffortLevel.MEDIUM,
         workspace: String = "/data/local/tmp",
         bufferDir: String? = null,
         conversationId: String? = null
     ): Flow<StreamOutputEnvelope> = flow {
     ```
     Параметры `executionMode` и `approvalGate` в данный момент отсутствуют.
   - Агентский цикл ReAct (строки 651-866):
     ```kotlin
     while (turnCount < MAX_TOOL_TURNS) {
         ...
         if (currentToolCalls.isNotEmpty()) {
             val functionResponseParts = JsonArray()
             for (tc in currentToolCalls) {
                 val output = executeTool(tc.name, tc.argsJson, workspace)
                 ...
     ```
     Вызов `executeTool` выполняется безусловно и немедленно без приостановки для подтверждения пользователем.
   - Обработка `executeTool` (строки 460-607):
     ```kotlin
     suspend fun executeTool(name: String, argsJson: String, defaultWorkspace: String): String = withContext(Dispatchers.IO) {
     ```
     Инструменты `write_file` (строки 507-521) и `run_command` (строки 469-493) не содержат проверок на текущий режим исполнения.

2. **Формирование системного промпта (`NativeAgentEngine.kt`)**:
   - `buildSystemPrompt()` в companion object (строки 122-188):
     ```kotlin
     fun buildSystemPrompt(): String {
         val sb = StringBuilder(BASE_SYSTEM_PROMPT.trim())
         ...
     ```
     Не принимает аргументов и не внедряет директиву режима (`<execution_mode name="...">`).

3. **Фасад `AgyProcessManager.kt`**:
   - Путь: `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt` (строки 164-185):
     ```kotlin
     fun streamPrompt(
         prompt: String,
         attachments: List<BufferItem> = emptyList(),
         binaryPath: String = DEFAULT_BINARY_PATH,
         model: String = "gemini-3.8-flash-medium",
         effort: EffortLevel = EffortLevel.MEDIUM,
         workspace: String = "/data/local/tmp/workspace",
         bufferDir: String? = null,
         conversationId: String? = null,
         autoRetryOnEligibility: Boolean = true
     ): Flow<StreamOutputEnvelope> {
         val effectiveWorkspace = bufferDir ?: workspace
         return agentEngine.streamPrompt(...)
     ```

4. **Существующие контракты и тесты**:
   - Модель `ExecutionMode` уже определена в `app/src/main/java/dev/borich/agydroid/model/ExecutionMode.kt`:
     ```kotlin
     enum class ExecutionMode(val id: String, val badgeText: String, val label: String) {
         AUTO("auto", "AUTO", "Авто"),
         PLAN("plan", "PLAN", "План"),
         ACCEPT_EDITS("accept-edits", "EDIT", "Подтверждение")
     }
     ```
   - Интерфейс `ToolApprovalGate` и правила `ModeEnforcer` специфицированы в `app/src/test/java/dev/borich/agydroid/contract/ExecutionModeContracts.kt`:
     ```kotlin
     interface ToolApprovalGate {
         suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
         fun approve(toolCallId: String)
         fun reject(toolCallId: String)
         fun getPendingCount(): Int
     }
     ```
   - Тесты `app/src/test/java/dev/borich/agydroid/tier1/ExecutionModeFeatureTest.kt` успешно проходят (`BUILD SUCCESSFUL in 3s`), проверяя поведение:
     - Блокировка `write_file` и деструктивных команд в `PLAN` mode.
     - Разрешение `read_file` и `list_dir` в `PLAN` mode.
     - Приостановка корутины через `ToolApprovalGate.awaitApproval` в `ACCEPT_EDITS` mode до вызова `approve()` или `reject()`.
     - Автономное выполнение в `AUTO` mode.

---

## 2. Logic Chain (Логическая цепочка обоснования решений)

1. **Параметризация `streamPrompt`**:
   - Чтобы агентский движок знал текущий режим сессии и имел канал для запроса подтверждений, `streamPrompt` должен принимать `executionMode: ExecutionMode = ExecutionMode.AUTO` и `approvalGate: ToolApprovalGate? = null`.
   - Значения по умолчанию гарантируют обратную совместимость — существующие тесты и вызовы без этих параметров не сломаются.

2. **Принудительное исполнение Plan Mode (R2 § Plan Mode Enforcement)**:
   - **Уровень LLM (System Prompt)**: В `buildSystemPrompt(executionMode)` добавляется тег `<execution_mode name="PLAN">`, инструктирующий модель о том, что инструменты записи и модификации файлов отключены, и модель обязана сгенерировать архитектурный план/роадмап решения.
   - **Уровень Tool Guard (Детерминированная блокировка)**: Модель может попытаться вызвать инструмент вопреки системной инструкции. Функция `executeTool` должна перехватывать вызовы:
     - Прямые инструменты записи: `write_file`, `edit_file`, `delete_file`, `replace_file_content`.
     - Деструктивные shell-команды в `run_command`: `rm`, `sed -i`, `mv`, `chmod`, `chown`, `dd`, `truncate`, `touch`, `mkdir`, перенаправления `>` и `>>`.
     - Возвращаемое сообщение при блокировке строго соответствует спецификации:
       `"Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."`
     - Безопасные операции чтения (`read_file`, `list_dir`, не деструктивные `run_command` вроде `ls`, `cat`, `grep`) остаются доступными.

3. **Приостановка цикла в Accept-Edits Mode (R2 § Accept-Edits Mode Suspension)**:
   - В цикле ReAct `while (turnCount < MAX_TOOL_TURNS)` перед вызовом `executeTool`:
     - Если `executionMode == ExecutionMode.ACCEPT_EDITS` и `approvalGate != null`:
       1. Генерируется или берется `toolCallId = tc.id.ifBlank { UUID.randomUUID().toString() }`.
       2. Вызывается `val isApproved = approvalGate.awaitApproval(toolCallId, tc.name, tc.argsJson)`.
       3. Поток выполнения корутины агента приостанавливается на `CompletableDeferred` внутри `approvalGate`.
       4. Если пользователь одобрил (`isApproved == true`): вызывается `executeTool(...)`.
       5. Если пользователь отклонил (`isApproved == false`): инструмент **не вызывается**, а выходной результат устанавливается в строго определенное сообщение:
          `"Tool execution was rejected by user."`
       6. Это сообщение возвращается в модель в качестве `functionResponse`, позволяя LLM скорректировать свои действия без выполнения нежелательной модификации.
       7. В UI отправляется `StreamOutputEnvelope` со статусом `REJECTED` (или `DONE` с сообщением об отклонении).

4. **Сквозная передача через `AgyProcessManager`**:
   - `AgyProcessManager.streamPrompt` дополняется параметрами `executionMode: ExecutionMode = ExecutionMode.AUTO` и `approvalGate: ToolApprovalGate? = null` и прозрачно передает их в `agentEngine.streamPrompt`.

---

## 3. Caveats (Ограничения и допущения)

1. Исследование проведено строго в режиме READ-ONLY без изменения исходных файлов.
2. Интерфейс `ToolApprovalGate` должен быть размещен в пакете `dev.borich.agydroid.daemon` (`app/src/main/java/dev/borich/agydroid/daemon/ToolApprovalGate.kt`), чтобы не создавать циклической зависимости между `model`, `viewmodel` и `daemon`.
3. Анализ шелл-команд через регулярные выражения перехватывает основные утилиты модификации (`rm`, `sed -i`, `echo >`, `mv` и т.д.). Для комплексных цепочек команд (`cmd1 && cmd2`) регулярные выражения `\brm\b` и `>\s*` надежно срабатывают на любом участке конвейера.

---

## 4. Conclusion (Архитектурный план и точные сниппеты кода)

### 4.1. Новый файл: `app/src/main/java/dev/borich/agydroid/daemon/ToolApprovalGate.kt`

```kotlin
package dev.borich.agydroid.daemon

/**
 * Асинхронный шлюз подтверждения выполнения инструментов пользователем (R2 / F8).
 */
interface ToolApprovalGate {
    suspend fun awaitApproval(toolCallId: String, toolName: String, argsJson: String): Boolean
    fun approve(toolCallId: String)
    fun reject(toolCallId: String)
    fun getPendingCount(): Int = 0
}
```

### 4.2. Модификация `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`

#### A. Константы и политика фильтрации в `companion object` (строки ~53+):
```kotlin
        const val PLAN_BLOCKED_MESSAGE =
            "Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."

        const val USER_REJECTED_MESSAGE =
            "Tool execution was rejected by user."

        private val WRITE_TOOLS = setOf(
            "write_file",
            "edit_file",
            "replace_file_content",
            "delete_file"
        )

        private val DESTRUCTIVE_SHELL_PATTERNS = listOf(
            Regex("""\brm\b"""),
            Regex("""\brmdir\b"""),
            Regex("""\bmv\b"""),
            Regex("""\bchmod\b"""),
            Regex("""\bchown\b"""),
            Regex("""\bdd\b"""),
            Regex("""sed\s+.*-i"""),
            Regex("""\btouch\b"""),
            Regex("""\bmkdir\b"""),
            Regex("""\btruncate\b"""),
            Regex(""">\s*"""),
            Regex(""">>\s*""")
        )

        fun isToolAllowedInPlanMode(name: String, argsJson: String): Boolean {
            if (WRITE_TOOLS.contains(name)) return false
            if (name == "run_command") {
                val cmd = try {
                    JsonParser.parseString(argsJson).asJsonObject.get("command")?.asString ?: ""
                } catch (e: Exception) {
                    ""
                }
                for (pattern in DESTRUCTIVE_SHELL_PATTERNS) {
                    if (pattern.containsMatchIn(cmd)) return false
                }
            }
            return true
        }
```

#### B. Директива режима в `buildSystemPrompt` (строки ~122-188):
```kotlin
        fun buildSystemPrompt(executionMode: ExecutionMode = ExecutionMode.AUTO): String {
            val sb = StringBuilder(BASE_SYSTEM_PROMPT.trim())

            // 0. Execution mode directive
            when (executionMode) {
                ExecutionMode.PLAN -> {
                    sb.append("\n\n<execution_mode name=\"PLAN\">\n")
                    sb.append("You are in read-only architectural planning mode. Write tools and file modifications are disabled. Destructive actions (rm, mv, sed -i, redirections) are blocked. Output architectural roadmap and implementation plans only. Do NOT attempt to modify or create files.")
                    sb.append("\n</execution_mode>")
                }
                ExecutionMode.ACCEPT_EDITS -> {
                    sb.append("\n\n<execution_mode name=\"ACCEPT_EDITS\">\n")
                    sb.append("You are in interactive confirmation mode. Every tool execution requires explicit user approval before execution in the UI.")
                    sb.append("\n</execution_mode>")
                }
                ExecutionMode.AUTO -> {
                    // Fully autonomous execution
                }
            }
            ...
```

#### C. Защитный барьер в `executeTool` (строки ~460-470):
```kotlin
    suspend fun executeTool(
        name: String,
        argsJson: String,
        defaultWorkspace: String,
        executionMode: ExecutionMode = ExecutionMode.AUTO
    ): String = withContext(Dispatchers.IO) {
        if (executionMode == ExecutionMode.PLAN && !isToolAllowedInPlanMode(name, argsJson)) {
            Log.w(TAG, "Tool execution blocked in PLAN mode: $name")
            return@withContext PLAN_BLOCKED_MESSAGE
        }
        try {
            ...
```

#### D. Приостановка в ReAct цикле `streamPrompt` (строки ~612-845):
```kotlin
    fun streamPrompt(
        prompt: String,
        attachments: List<BufferItem> = emptyList(),
        model: String = "gemini-3.8-flash-medium",
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/data/local/tmp",
        bufferDir: String? = null,
        conversationId: String? = null,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        approvalGate: ToolApprovalGate? = null
    ): Flow<StreamOutputEnvelope> = flow {
```
Передача `executionMode` в вызов модели:
```kotlin
            client.streamGenerateContent(
                model = effectiveModel,
                contents = conversationContents,
                tools = toolDefs,
                systemInstruction = buildSystemPrompt(executionMode)
            ).collect { event ->
```
Приостановка перед `executeTool`:
```kotlin
            if (currentToolCalls.isNotEmpty()) {
                val functionResponseParts = JsonArray()

                for (tc in currentToolCalls) {
                    val callId = tc.id.ifBlank { UUID.randomUUID().toString() }

                    val output = if (executionMode == ExecutionMode.ACCEPT_EDITS && approvalGate != null) {
                        val isApproved = approvalGate.awaitApproval(callId, tc.name, tc.argsJson)
                        if (isApproved) {
                            executeTool(tc.name, tc.argsJson, workspace, executionMode)
                        } else {
                            USER_REJECTED_MESSAGE
                        }
                    } else {
                        executeTool(tc.name, tc.argsJson, workspace, executionMode)
                    }

                    stepIndex++

                    val parsedSummary = try {
                        JsonParser.parseString(tc.argsJson).asJsonObject.get("toolSummary")?.asString
                            ?: JsonParser.parseString(tc.argsJson).asJsonObject.get("tool_summary")?.asString
                    } catch (e: Exception) { null }

                    // Emit tool completion event to UI
                    emit(
                        StreamOutputEnvelope(
                            event = "step_update",
                            stepUpdate = StreamStepUpdate(
                                conversationId = effectiveConvId,
                                stepIndex = stepIndex,
                                state = if (output == USER_REJECTED_MESSAGE) "REJECTED" else "DONE",
                                stepType = "tool_call",
                                toolName = tc.name,
                                toolArgs = tc.argsJson,
                                toolOutput = output,
                                toolSummary = parsedSummary,
                                toolCallId = callId
                            )
                        )
                    )

                    // Format tool output for next turn
                    val fnResp = JsonObject().apply {
                        val fnObj = JsonObject().apply {
                            addProperty("name", tc.name)
                            if (tc.id.isNotEmpty()) {
                                addProperty("id", tc.id)
                            }
                            val respObj = JsonObject().apply {
                                addProperty("result", output)
                            }
                            add("response", respObj)
                        }
                        add("functionResponse", fnObj)
                    }
                    functionResponseParts.add(fnResp)
                }

                // Add function responses as user turn
                val userFuncTurn = JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", functionResponseParts)
                }
                conversationContents.add(userFuncTurn)
            }
```

### 4.3. Обновление `AgyProcessManager.kt` (строки 164-185)

```kotlin
    fun streamPrompt(
        prompt: String,
        attachments: List<BufferItem> = emptyList(),
        binaryPath: String = DEFAULT_BINARY_PATH,
        model: String = "gemini-3.8-flash-medium",
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/data/local/tmp/workspace",
        bufferDir: String? = null,
        conversationId: String? = null,
        autoRetryOnEligibility: Boolean = true,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        approvalGate: ToolApprovalGate? = null
    ): Flow<StreamOutputEnvelope> {
        val effectiveWorkspace = bufferDir ?: workspace
        return agentEngine.streamPrompt(
            prompt = prompt,
            attachments = attachments,
            model = model,
            effort = effort,
            workspace = effectiveWorkspace,
            bufferDir = bufferDir,
            conversationId = conversationId,
            executionMode = executionMode,
            approvalGate = approvalGate
        ).flowOn(Dispatchers.IO)
    }
```

---

## 5. Verification Method (Метод независимой верификации)

1. **Запуск тестового набора**:
   ```bash
   ./gradlew testDebugUnitTest --tests dev.borich.agydroid.tier1.ExecutionModeFeatureTest
   ```
   Ожидаемый результат: `BUILD SUCCESSFUL`, 6 тестов пройдено.

2. **Модульный тест для `NativeAgentEngine`**:
   Создать `NativeAgentEngineModeTest.kt` с проверками:
   - `buildSystemPrompt(ExecutionMode.PLAN)` содержит `<execution_mode name="PLAN">`.
   - `isToolAllowedInPlanMode("read_file", "{}")` возвращает `true`.
   - `isToolAllowedInPlanMode("write_file", "{}")` возвращает `false`.
   - `isToolAllowedInPlanMode("run_command", "{\"command\":\"rm -rf /\"}")` возвращает `false`.
   - `isToolAllowedInPlanMode("run_command", "{\"command\":\"sed -i 's/a/b/' file\"}")` возвращает `false`.
   - `isToolAllowedInPlanMode("run_command", "{\"command\":\"echo 1 > file\"}")` возвращает `false`.
   - `isToolAllowedInPlanMode("run_command", "{\"command\":\"git status\"}")` возвращает `true`.

3. **Сборка проекта**:
   ```bash
   ./gradlew assembleDebug
   ```
   Ожидаемый результат: код выхода 0, отсутствие ошибок компиляции Kotlin/Java.
