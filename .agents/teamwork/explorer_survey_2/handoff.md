# Отчет исследования: Архитектура NativeAgentEngine, режимов исполнения (R2) и гибридного MCP-клиента (R3)

## 1. Observation (Фактические наблюдения кодовой базы)

1. **Архитектура нативного агентского движка (NativeAgentEngine)**:
   - Путь к файлу: `app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt` (строки 1-869).
   - Движок работает без необходимости внешних Termux/glibc бинарников, напрямую обращаясь к Google Cloud Code SSE API через `AgyCloudCodeClient` (`https://daily-cloudcode-pa.googleapis.com/v1internal:streamGenerateContent?alt=sse`).
   - Точка входа: функция `streamPrompt(prompt, attachments, model, effort, workspace, bufferDir, conversationId): Flow<StreamOutputEnvelope>` (строки 612-867).
   - Агентский цикл ReAct: константа `MAX_TOOL_TURNS = 20` (строка 52), цикл `while (turnCount < MAX_TOOL_TURNS)` (строки 651-866).
   - Вызовы инструментов: `executeTool(name: String, argsJson: String, defaultWorkspace: String): String` (строки 460-607). Выполняется синхронно на `Dispatchers.IO` внутри сбора событий.
   - Текущие встроенные инструменты (строки 357-451):
     1. `run_command`: исполнение через `Shell.cmd(cmd).exec()` или `ProcessBuilder("su", "-c", cmd)`.
     2. `read_file`: прямое чтение файла или fallback на root `cat`.
     3. `write_file`: запись текста или fallback на base64 root `echo ... | base64 -d > path`.
     4. `list_dir`: листинг каталога через Java File или root `ls -la`.
     5. `generate_image`: запрос к Pollinations API и сохранение в хранилище устройства.

2. **Фасад рантайма AgyProcessManager**:
   - Путь к файлу: `app/src/main/java/dev/borich/agydroid/daemon/AgyProcessManager.kt` (строки 1-187).
   - Полностью делегирует вызов `streamPrompt` на `agentEngine.streamPrompt(...)` (строки 164-185). Управляет историей, сессиями и квотами.

3. **Модели данных и структуры состояния**:
   - Путь к файлу: `app/src/main/java/dev/borich/agydroid/model/Models.kt`.
   - `ChatMessage` (строки 65-80): содержит `toolCalls: List<ToolCallInfo>`.
   - `ToolCallInfo` (строки 43-63): содержит `id`, `name`, `arguments`, `output`, `status: ToolStatus`, `toolSummary`.
   - `ToolStatus` (строки 12-16): содержит только 3 статуса: `RUNNING`, `COMPLETED`, `ERROR`. Статусы ожидания подтверждения и отклонения отсутствуют.
   - `AgentSession` (строки 122-131): содержит `id`, `title`, `model`, `effort`, `workspacePath`, `conversationId`, `createdAt`, `updatedAt`. Поле `executionMode` в данный момент отсутствует.
   - Персистентность сессий: `app/src/main/java/dev/borich/agydroid/daemon/SessionRepository.kt` сериализует `AgentSession` в `sessions_index.json` через Gson (строки 27-97).

4. **Интерфейс выбора модели и TopAppBar**:
   - Путь к файлу: `app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`.
   - TopAppBar (строки 675-730): содержит кнопку меню, аватар SuperswagAvatar, заголовок `Text("agydroid")` и кнопку создания нового чата. Бейдж режима исполнения отсутствует.
   - Model Selection Sheet (строки 892-1050): `ModalBottomSheet` содержит заголовок, карточку выбора Reasoning Effort (`Low`, `Medium`, `High`) с пружинным индикатором сдвига (`animateFloatAsState`, `spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow)`), а также список доступных моделей. Переключатель режима агента (`auto`, `plan`, `accept-edits`) отсутствует.

5. **Отображение карточек инструментов**:
   - Путь к файлу: `app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt` (строки 1-555).
   - Компактный заголовок с иконкой, описанием инструмента, индикатором выполнения (CircularProgressIndicator при `RUNNING`, галочка при `COMPLETED`, крестик при `ERROR`).
   - Кнопки интерактивного подтверждения/отклонения отсутствуют.

6. **Состояние зависимостей и окружения**:
   - `app/build.gradle.kts`:
     - Libsu: `com.github.topjohnwu.libsu:core:5.2.2`, `com.github.topjohnwu.libsu:io:5.2.2` (строки 95-96).
     - OkHttp & SSE: `com.squareup.okhttp3:okhttp:4.12.0`, `com.squareup.okhttp3:okhttp-sse:4.12.0` (строки 88-89).
     - Gson: `com.google.code.gson:gson:2.10.1` (строка 85).
     - Coroutines: `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0` (строка 84).
   - `AgyApplication.kt`:
     - Libsu сконфигурирован с флагом `Shell.FLAG_MOUNT_MASTER` (строка 29), что дает процессу root-доступ к глобальным файловым системам и монтированиям Android.
   - Базовая сборка `./gradlew assembleDebug` завершилась с кодом 0 (`BUILD SUCCESSFUL in 10s`).

---

## 2. Logic Chain (Логическая цепочка обоснования решений)

1. **Режимы исполнения агента (R2: auto, plan, accept-edits)**:
   - **Хранение состояния**: Режим исполнения должен быть частью `AgentSession` (для сохранения между перезапусками) и частью `ChatUiState` (для реактивного отображения в Compose). Добавление `enum class ExecutionMode` с полями `AUTO`, `PLAN`, `ACCEPT_EDITS` в `Models.kt` обратно совместимо с Gson-десериализацией существующих файлов сессий (по умолчанию подставляется `AUTO`).
   - **UI индикация**: В `TopAppBar` рядом с названием `agydroid` (строка 708 `MainActivity.kt`) гармонично размещается компактный бейдж в стиле Drift Shell RS (`PLAN`, `AUTO`, `EDIT`).
   - **UI выбор режима**: В `ModalBottomSheet` (строка 921 `MainActivity.kt`) над списком моделей размещается трехпозиционный селектор Drift Shell RS с анимацией пружинного скольжения (аналогично карточке `Reasoning Effort`).
   - **Перехват в PLAN mode**:
     - В `buildSystemPrompt`: добавляется директива, запрещающая модификацию файлов и предписывающая генерировать только архитектурный план/роадмап.
     - В `executeTool`: жесткая блокировка любых инструментов записи (`write_file`, деструктивные команды `run_command` с записью/удалением) с возвратом сообщения модели: `"Execution blocked: PLAN mode is active. File modifications are disabled. Output roadmap only."`
   - **Перехват в ACCEPT-EDITS mode**:
     - В `ToolStatus` добавляются состояния `AWAITING_APPROVAL` и `REJECTED`.
     - В `NativeAgentEngine` внедряется интерфейс `ToolApprovalGate`. Перед исполнением `executeTool` агент приостанавливает поток с помощью `CompletableDeferred<Boolean>`, переводя инструмент в состояние `AWAITING_APPROVAL` и отправляя событие в UI.
     - В `ToolCard.kt` при статусе `AWAITING_APPROVAL` отрисовываются кнопки «Разрешить» и «Отклонить».
     - При нажатии пользователем вызывается `viewModel.approveToolCall(id)` или `viewModel.rejectToolCall(id)`. Движок разблокируется: при подтверждении выполняет инструмент, при отклонении — возвращает модели `"Tool execution was rejected by user."`.

2. **Гибридный MCP-клиент (R3: Native Kotlin + root stdio + SSE)**:
   - **Единый протокол**: Стандарт MCP оперирует JSON-RPC 2.0 (`initialize`, `notifications/initialized`, `tools/list`, `tools/call`).
   - **Двойной движок**:
     1. *Native Kotlin MCP Server*: заменяет жестко закодированный блок `getToolDefinitions()` и `when (name)` в `NativeAgentEngine.kt`. Все встроенные мобильные функции (файловый менеджер, операции буфера, shell устройства, генерация картинок) оформляются как внутренний сервер `NativeMobileMcpServer`.
     2. *External stdio MCP Runner*: читает `mcp_config.json` (из `/data/data/dev.borich.agydroid/files/mcp_config.json`, `/data/local/tmp/mcp_config.json` или `assets/gemini/mcp_config.json`). Для каждого stdio-сервера запускает процесс через `ProcessBuilder("su", "-c", commandLine)` с перенаправлением `stdin`/`stdout`.
     3. *SSE MCP Transport*: использует уже подключенный `okhttp-sse` для соединения с удаленными серверами по HTTP/SSE.
   - **Регистрация схем**: Менеджер MCP преобразует схемы `inputSchema` инструментов в формат параметров Google Cloud Code API (`OBJECT`, `STRING`, `INTEGER` и т.д.) и динамически объединяет их в единый массив `tools` для передачи в `streamGenerateContent`.
   - **Диспетчеризация**: При получении события `AgyCloudCodeClient.SseEvent.ToolCall` диспетчер определяет владельца инструмента (Native, stdio-сервер или SSE) и перенаправляет JSON-RPC вызов.

---

## 3. Caveats (Ограничения и допущения)

- Настоящее исследование выполнено в режиме READ-ONLY без изменения исходных файлов.
- Внешние Node.js и Python stdio-серверы требуют установленного окружения Node.js/Python на устройстве (например, в Termux `/data/data/com.termux/files/usr/bin/node` или chroot/proot). Для запуска через libsu путь к бинарнику должен быть абсолютным либо настроен переменной PATH.
- Для сетевого SSE MCP сервера устройство должно иметь сетевую доступность хоста.
- Никаких дополнительных внешних библиотек не требуется: `libsu`, `okhttp-sse`, `gson` и `coroutines` уже подключены в `app/build.gradle.kts`.

---

## 4. Conclusion (Архитектурный план и реестр задач)

### Реестр компонентов для реализации R2 (Execution Modes)
1. **`app/src/main/java/dev/borich/agydroid/model/Models.kt`**:
   - Объявить `enum class ExecutionMode(id, badge, label, description) { AUTO, PLAN, ACCEPT_EDITS }`.
   - Дополнить `enum class ToolStatus { RUNNING, COMPLETED, ERROR, AWAITING_APPROVAL, REJECTED }`.
   - Добавить поле `executionMode: ExecutionMode = ExecutionMode.AUTO` в `AgentSession`.
   - Добавить поле `executionMode: ExecutionMode = ExecutionMode.AUTO` в `ChatUiState`.

2. **`app/src/main/java/dev/borich/agydroid/daemon/NativeAgentEngine.kt`**:
   - Принимать `mode: ExecutionMode` и `approvalGate: ToolApprovalGate?` в `streamPrompt`.
   - Внедрить проверку в `buildSystemPrompt`: директива `<execution_mode name="PLAN">`.
   - Внедрить проверку в `executeTool`: отклонение модификаций файлов в режиме `PLAN`.
   - В цикле обработки инструментов: перед вызовом `executeTool` при режиме `ACCEPT_EDITS` вызывать `approvalGate.awaitApproval(...)`.

3. **`app/src/main/java/dev/borich/agydroid/viewmodel/ChatViewModel.kt`**:
   - Хранить карту `pendingApprovals: ConcurrentHashMap<String, CompletableDeferred<Boolean>>`.
   - Методы: `setExecutionMode(mode: ExecutionMode)`, `approveToolCall(toolCallId: String)`, `rejectToolCall(toolCallId: String)`.
   - Связать команду `/plan` с `setExecutionMode(ExecutionMode.PLAN)`.

4. **`app/src/main/java/dev/borich/agydroid/ui/MainActivity.kt`**:
   - TopAppBar: добавить плашку с бейджем активного режима (`AUTO`, `PLAN`, `EDIT`).
   - Model BottomSheet: добавить трехпозиционный селектор режима в стиле Drift Shell RS с пружинным индикатором сдвига.

5. **`app/src/main/java/dev/borich/agydroid/ui/components/ToolCard.kt`**:
   - При `tool.status == ToolStatus.AWAITING_APPROVAL` отображать интерактивные кнопки «Разрешить» и «Отклонить».

---

### Реестр компонентов для реализации R3 (Hybrid MCP Subsystem)
1. **Новый пакет `dev.borich.agydroid.mcp`**:
   - `McpModels.kt`: JSON-RPC 2.0 типы, схемы инструментов MCP, конфигурация серверов (`McpConfig`, `McpServerConfig`).
   - `McpTransport.kt`: базовый интерфейс транспорта (`connect`, `send`, `close`, `isConnected`).
   - `NativeMobileMcpServer.kt`: встроенный нативный сервер (файлы, shell libsu, буфер, картинки).
   - `StdioRootMcpTransport.kt`: запуск и управление stdin/stdout внешних процессов (Node/Python) через root-шелл libsu.
   - `SseMcpTransport.kt`: реализация сетевого транспорта по стандарту MCP SSE через `okhttp-sse`.
   - `McpClientManager.kt`: центральный реестр и диспетчер вызовов.
2. **Шаблон конфигурации**:
   - `app/src/main/assets/gemini/mcp_config.json`: базовая конфигурация MCP-серверов.
3. **Интеграция с `NativeAgentEngine.kt`**:
   - Подключение `McpClientManager` для динамического наполнения массива `tools` и диспетчеризации `tools/call`.

---

## 5. Verification Method (Метод независимой верификации)

1. **Компиляция проекта**:
   ```bash
   ./gradlew assembleDebug
   ```
   Критерий успеха: сборка завершается со статусом `BUILD SUCCESSFUL` и кодом 0.

2. **Верификация R2 (Execution Modes)**:
   - В UI открыть шторку выбора моделей: переключатель режимов (Авто, План, Подтверждение) переключается с плавной анимацией пружины.
   - В TopAppBar отображается соответствующий бейдж (`AUTO`, `PLAN`, `EDIT`).
   - В режиме `PLAN`: агент не выполняет запись файлов, инструмент возвращает отказ, в чате формируется роадмап.
   - В режиме `ACCEPT_EDITS`: при вызове инструмента агент останавливается, в карточке инструмента появляются кнопки «Разрешить» и «Отклонить». Нажатие кнопки возобновляет работу агента.

3. **Верификация R3 (MCP Subsystem)**:
   - Наличие файла конфигурации `mcp_config.json`.
   - Нативные инструменты регистрируются через `NativeMobileMcpServer`.
   - JSON-RPC диспетчер успешно транслирует схемы и перенаправляет вызовы `tools/call`.
