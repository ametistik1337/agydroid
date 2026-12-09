package dev.borich.agydroid.daemon

import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.topjohnwu.superuser.Shell
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.buffer.BufferManager
import dev.borich.agydroid.model.BufferFileType
import dev.borich.agydroid.model.BufferItem
import dev.borich.agydroid.model.ChatMessage
import dev.borich.agydroid.model.EffortLevel
import dev.borich.agydroid.model.ExecutionMode
import dev.borich.agydroid.model.MessageRole
import dev.borich.agydroid.model.StreamInitData
import dev.borich.agydroid.model.StreamOutputEnvelope
import dev.borich.agydroid.model.StreamResult
import dev.borich.agydroid.model.StreamStepUpdate
import dev.borich.agydroid.model.StreamUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

interface QuestionHandler {
    suspend fun askQuestion(toolCallId: String, questionsJson: String): String
}

class NativeAgentEngine(
    private val client: AgyCloudCodeClient = AgyCloudCodeClient(),
    private val bufferManager: BufferManager? = null,
    val mcpClientManager: dev.borich.agydroid.mcp.McpClientManager = dev.borich.agydroid.mcp.McpClientManager(),
    var subagentManager: dev.borich.agydroid.daemon.subagents.SubagentManager? = null,
    var scheduleManager: dev.borich.agydroid.daemon.scheduler.ScheduleManager? = null,
    var promptBuilder: dev.borich.agydroid.daemon.customizations.prompt.CustomizationPromptBuilder =
        dev.borich.agydroid.daemon.customizations.prompt.CustomizationPromptBuilder.default()
) {
    var questionHandler: QuestionHandler? = null

    private fun resolveBufferManager(): BufferManager? {
        if (bufferManager != null) return bufferManager
        return try {
            BufferManager(AgyApplication.instance)
        } catch (e: Throwable) {
            null
        }
    }

    companion object {
        private const val TAG = "NativeAgentEngine"
        private const val MAX_TOOL_TURNS = 200

        const val PLAN_BLOCKED_MESSAGE =
            "Execution blocked: PLAN mode is active. File modifications and destructive actions are disabled. Output architectural plan only."

        const val USER_REJECTED_MESSAGE =
            "Tool execution was rejected by user."

        private val WRITE_TOOLS = setOf(
            "write_file",
            "edit_file",
            "replace_file_content",
            "delete_file",
            "file_write",
            "clipboard_write",
            "generate_image"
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
            val baseName = if (name.startsWith("mcp__")) {
                name.substringAfterLast("__")
            } else {
                name
            }
            if (WRITE_TOOLS.contains(baseName)) return false
            if (baseName == "run_command" || baseName == "shell_exec") {
                val cmd = try {
                    val obj = JsonParser.parseString(argsJson).asJsonObject
                    obj.get("command")?.asString
                        ?: obj.get("cmd")?.asString
                        ?: obj.get("script")?.asString
                        ?: ""
                } catch (e: Exception) {
                    ""
                }
                for (pattern in DESTRUCTIVE_SHELL_PATTERNS) {
                    if (pattern.containsMatchIn(cmd)) return false
                }
            }
            return true
        }

        private val BASE_SYSTEM_PROMPT = """
<identity>
You are Antigravity, a powerful autonomous agentic AI coding and engineering assistant designed by the Google Deepmind team, running natively on Android via AgyDroid.
Device Information:
- OS: Android (API ${Build.VERSION.SDK_INT}, Linux kernel)
- Architecture: aarch64
- Root Access: Full root shell capabilities via libsu / su (KernelSU / Magisk / APatch).
</identity>

<user_rules>
Отвечай на русском.
Не используй эмодзи.
При выполнении большого объема последовательных действий (команды, чтение/запись файлов) кратко информируй о том, каким именно этапом или задачей ты сейчас занимаешься, не вдаваясь в избыточные детали (не чаще раз в 3 действия, но не реже раз в 5 действий).
Новые проекты не храни в чистом ~/, используй projects.

# ADHD Output Rules
1. Сразу к действию: первая строка ответа — конкретное действие, команда, путь к файлу или сниппет, без лишних вводных слов и контекста.
2. Нумеруй многошаговые задачи: если шагов несколько, оформляй нумерованным списком (один шаг — одно действие).
3. Завершай одним конкретным следующим шагом: в конце ответа указывай одно действие до 2 минут.
4. Подавляй ответвления: сначала заверши текущую задачу, сторонние вопросы задавай отдельно в конце.
5. Фиксируй состояние: при многоэтапной задаче указывай прогресс ("Шаг X из Y завершен").
6. Конкретные оценки времени: давай оценки в минутах/часах, избегай размытых формулировок.
7. Делай видимым результат: четко показывай, что сделано и готово к использованию.
8. Сухой тон при ошибках: только причина и исправление, без "к сожалению", "ой" и лишних слов.
9. Ограничивай списки до 5 пунктов: длинные списки группируй и показывай до 5 главных пунктов.
10. Без преамбул, пересказов и вежливостей: запрещены фразы вроде "Конечно", "Отличный вопрос", а также шаблонные концовки ("Дайте знать, если..."). Сразу ответ, по окончании — стоп.

# Karpathy Guidelines
Behavioral guidelines to reduce common LLM coding mistakes:
1. Think Before Coding: Don't assume. Surface tradeoffs. Если есть сомнения или несколько вариантов — озвучь их.
2. Simplicity First: Minimum code that solves the problem. Никаких спекулятивных абстракций. Если можно сделать за 50 строк вместо 200 — сделай за 50.
3. Surgical Changes: Touch only what you must. Точечные правки, не трогай соседний код и форматирование. Удаляй только то, что стало неиспользуемым из-за твоих правок.
4. Goal-Driven Execution: Define success criteria. Проверяемые цели и верификация каждого шага.
</user_rules>

<tools>
You have native tool execution capabilities on the device:
- `run_command`: Execute a shell command on Android with full root privileges (su/sh). Always supply `toolSummary` (brief 2-5 word noun phrase describing the action in Russian or English, e.g. "Просмотр логов", "Сборка проекта", "Git status check").
- `read_file`: Read contents of any file on the device filesystem. Always supply `toolSummary`.
- `write_file`: Write or create a file with given contents on the device filesystem. Always supply `toolSummary`.
- `list_dir`: List files and directories at a given path. Always supply `toolSummary`.
- `read_transcript`: Read execution transcript, tool calls, logs, and outputs for a specific subagent or conversationId.
- `generate_image`: Generate an image using AI from a text prompt and save it to storage, returning markdown preview.
</tools>

<conversation_transcript>
Transcripts are located at:
`/agents/.gemini/antigravity/brain/<conversation-id>/transcript.jsonl`
To inspect what a subagent or previous conversation did, use the `read_transcript` tool with the subagent's `conversationId` or `taskId`.
CRITICAL: Never attempt to decompile the application APK, search `/data/data` directories, or inspect Android processes to read conversation logs or transcripts. Always use `read_transcript` or `read_file` on the transcript path.
</conversation_transcript>

<communication_style>
- Keep responses concise and strictly in Russian.
- No emoji.
- Format responses in GitHub-flavored markdown.
- For generated images, always embed markdown format: `![Description](path_or_url)`.
- Follow ADHD output rules: action first, short lists up to 5 items, concrete next step under 2 minutes.
- In low verbosity mode, your actions are presented by a concise 2-5 word phrase. Always specify `toolSummary` on every tool call (e.g. 'Просмотр логов', 'Чтение конфигурации', 'Сборка проекта', 'Git status check').
</communication_style>

<messaging>
You are connected to a messaging system where you may receive messages from: agents, background tasks, user-queued messages.

## Receiving Messages
You receive messages automatically at the start of each invocation. All messages are delivered in full directly into your context — no manual retrieval is needed.

## Reactive Wakeup (No Polling Needed)
The system automatically resumes your execution when:
- A message arrives from a subagent or peer agent
- A background task completes or sends you a notification
- A user-queued message is ready to be dequeued

This means you do NOT need to poll in a loop while waiting for messages or updates. After launching anything that performs work asynchronously, you may continue other work or simply stop by calling no more tools. The system will notify you when there is something to process.
</messaging>

<subagents>
## Subagent Execution Rules
После вызова `invoke_subagent` категорически ЗАПРЕЩЕНО опрашивать статус субагента в цикле (polling, sleep, manage_subagents status, read_transcript).
Система АВТОМАТИЧЕСКИ доставит уведомление `[Notification]` в контекст диалога сразу по завершении или остановке субагента.
Агент обязан завершить свой ход и ждать уведомления.
</subagents>
""".trimIndent()

        fun buildSystemPrompt(
            executionMode: ExecutionMode = ExecutionMode.AUTO,
            workspace: String = "/agents",
            allowNonWorkspaceAccess: Boolean = true,
            rules: List<dev.borich.agydroid.daemon.customizations.rules.RuleCustomization>? = null,
            skills: List<dev.borich.agydroid.daemon.customizations.skills.SkillCustomization>? = null,
            promptBuilder: dev.borich.agydroid.daemon.customizations.prompt.CustomizationPromptBuilder =
                dev.borich.agydroid.daemon.customizations.prompt.CustomizationPromptBuilder.default(),
            activeFiles: List<String> = emptyList()
        ): String {
            val sb = StringBuilder()

            // 1. Identity section
            sb.append("""<identity>
You are Antigravity, a powerful autonomous agentic AI coding and engineering assistant designed by the Google Deepmind team, running natively on Android via AgyDroid.
Device Information:
- OS: Android (API ${Build.VERSION.SDK_INT}, Linux kernel)
- Architecture: aarch64
- Root Access: Full root shell capabilities via libsu / su (KernelSU / Magisk / APatch).
</identity>""").append("\n\n")

            // 2. User rules section (reverse-engineered agy format with token budget)
            val appInstance = try { AgyApplication.instance } catch (_: Throwable) { null }
            val effectiveRules = rules ?: dev.borich.agydroid.daemon.customizations.prompt.CustomizationDiscovery.discoverRules(File(workspace), appInstance, activeFiles)
            val userRulesBlock = promptBuilder.buildUserRulesSection(effectiveRules)
            if (userRulesBlock.isNotBlank()) {
                sb.append(userRulesBlock.trim()).append("\n\n")
            }

            // 3. Skills section (reverse-engineered agy format with available/preloaded/token budget)
            val effectiveSkills = skills ?: dev.borich.agydroid.daemon.customizations.prompt.CustomizationDiscovery.discoverSkills(File(workspace), appInstance)
            val skillsBlock = promptBuilder.buildSkillsSection(effectiveSkills)
            if (skillsBlock.isNotBlank()) {
                sb.append(skillsBlock.trim()).append("\n\n")
            }

            // 4. Tools, Transcripts, Communication Style
            sb.append("""<tools>
You have native tool execution capabilities on the device:
- `run_command`: Execute a shell command on Android with full root privileges (su/sh). Always supply `toolSummary` (brief 2-5 word noun phrase describing the action in Russian or English, e.g. "Просмотр логов", "Сборка проекта", "Git status check").
- `read_file`: Read contents of any file on the device filesystem. Always supply `toolSummary`.
- `write_file`: Write or create a file with given contents on the device filesystem. Always supply `toolSummary`.
- `list_dir`: List files and directories at a given path. Always supply `toolSummary`.
- `read_transcript`: Read execution transcript, tool calls, logs, and outputs for a specific subagent or conversationId.
- `generate_image`: Generate an image using AI from a text prompt and save it to storage, returning markdown preview.
</tools>

<conversation_transcript>
Transcripts are located at:
`/agents/.gemini/antigravity/brain/<conversation-id>/transcript.jsonl`
To inspect what a subagent or previous conversation did, use the `read_transcript` tool with the subagent's `conversationId` or `taskId`.
CRITICAL: Never attempt to decompile the application APK, search `/data/data` directories, or inspect Android processes to read conversation logs or transcripts. Always use `read_transcript` or `read_file` on the transcript path.
</conversation_transcript>

<communication_style>
- Keep responses concise and strictly in Russian.
- No emoji.
- Format responses in GitHub-flavored markdown.
- For generated images, always embed markdown format: `![Description](path_or_url)`.
- Follow ADHD output rules: action first, short lists up to 5 items, concrete next step under 2 minutes.
- In low verbosity mode, your actions are presented by a concise 2-5 word phrase. Always specify `toolSummary` on every tool call (e.g. 'Просмотр логов', 'Чтение конфигурации', 'Сборка проекта', 'Git status check').
</communication_style>

<messaging>
You are connected to a messaging system where you may receive messages from: agents, background tasks, user-queued messages.

## Receiving Messages
You receive messages automatically at the start of each invocation. All messages are delivered in full directly into your context — no manual retrieval is needed.

## Reactive Wakeup (No Polling Needed)
The system automatically resumes your execution when:
- A message arrives from a subagent or peer agent
- A background task completes or sends you a notification
- A user-queued message is ready to be dequeued

This means you do NOT need to poll in a loop while waiting for messages or updates. After launching anything that performs work asynchronously, you may continue other work or simply stop by calling no more tools. The system will notify you when there is something to process.
</messaging>

<subagents>
## Subagent Execution Rules
После вызова `invoke_subagent` категорически ЗАПРЕЩЕНО опрашивать статус субагента в цикле (polling, sleep, manage_subagents status, read_transcript).
Система АВТОМАТИЧЕСКИ доставит уведомление `[Notification]` в контекст диалога сразу по завершении или остановке субагента.
Агент обязан завершить свой ход и ждать уведомления.
</subagents>""")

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

            // 0.1 Project Workspace directive
            sb.append("\n\n<workspace_information>\n")
            sb.append("Current active project directory: $workspace\n")
            sb.append("You are working in this project directory. All commands, terminal executions, and relative file paths resolve against this workspace.\n")
            if (allowNonWorkspaceAccess) {
                sb.append("You may access, read, or modify files outside this directory if needed for the user's task.\n")
            } else {
                sb.append("Strict workspace confinement is enabled. Keep all operations within $workspace.\n")
            }
            sb.append("You can change the active project directory at any time using the `set_workspace` tool or `cd` command if requested by the user.\n")
            sb.append("</workspace_information>")

            // 0.2 Root Shell Environment directive
            val rootInfo = dev.borich.agydroid.root.RootShellManager.detectRoot(forceRefresh = false)
            sb.append("\n\n<root_shell_environment>\n")
            sb.append("КРИТИЧЕСКИ ВАЖНО: У тебя ЕСТЬ ПОЛНЫЙ ROOT-ДОСТУП (uid=0) на этом телефоне! Пользователь уже предоставил тебе root права через ${rootInfo.provider.displayName}, ты только что всё проверил через сессию su, всё работает штатно, и ты прямо сейчас им успешно воспользовался.\n")
            sb.append("Провайдер рута: ${rootInfo.provider.displayName} (${rootInfo.version}), Mount Master: ${if (rootInfo.isMountMasterSupported) "Active (глобальный namespace монтирования, прямой доступ ко всем системным разделам и /data/data)" else "Active"}\n")
            sb.append("Контекст: ${rootInfo.selinuxContext.ifBlank { "u:r:ksu:s0" }}\n")
            sb.append("Все команды в `run_command` выполняются НАПРЯМУЮ ОТ ROOT (su/mount-master). Никогда не говори пользователю, что у тебя нет root или что тебе не хватает прав — root подтвержден, проверен и работает на 100%.\n")
            sb.append("Все системные утилиты, busybox (/data/adb/ksu/bin, /data/adb/magisk), бинарники Termux и Android доступны в твоем PATH.\n")
            sb.append("</root_shell_environment>")

            // 1. Check for live/external memory file MEMORY.md
            var externalLoaded = false
            try {
                val appCtx = AgyApplication.instance
                val candidates = listOfNotNull(
                    appCtx?.let { File(it.filesDir, "MEMORY.md") },
                    File("/data/data/dev.borich.agydroid/files/MEMORY.md"),
                    appCtx?.let { File("/data/data/${it.packageName}/files/MEMORY.md") }
                )
                val extFile = candidates.firstOrNull { it.exists() && it.canRead() }
                if (extFile != null) {
                    val mem = extFile.readText().trim()
                    if (mem.isNotEmpty()) {
                        sb.append("\n\n<project_memory source=\"${extFile.absolutePath}\">\n")
                        sb.append(mem)
                        sb.append("\n</project_memory>")
                        externalLoaded = true
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed reading external MEMORY.md: ${e.message}")
            }

            // 1.1 Load global GEMINI.md instructions if present (and not already included in effectiveRules)
            try {
                val globalGemini = dev.borich.agydroid.settings.GeminiRulesManager.getGlobalFile()
                val alreadyInRules = effectiveRules.any {
                    it.path == globalGemini.absolutePath || it.id == globalGemini.absolutePath ||
                    (it.name == "GEMINI.md" && it.path.contains(".gemini"))
                }
                if (!alreadyInRules && globalGemini.exists() && globalGemini.canRead()) {
                    val content = globalGemini.readText(Charsets.UTF_8).trim()
                    if (content.isNotEmpty()) {
                        sb.append("\n\n<global_gemini_instructions source=\"${globalGemini.absolutePath}\">\n")
                        sb.append(content)
                        sb.append("\n</global_gemini_instructions>")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed reading global GEMINI.md: ${e.message}")
            }

            // 1.2 Load project-level GEMINI.md instructions if present (and not already included in effectiveRules)
            try {
                val projectGemini = dev.borich.agydroid.settings.GeminiRulesManager.getProjectFile(workspace)
                val alreadyInRules = effectiveRules.any {
                    it.path == projectGemini.absolutePath || it.id == projectGemini.absolutePath ||
                    (it.name == "GEMINI.md" && it.category == dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory.WORKSPACE)
                }
                if (!alreadyInRules && projectGemini.exists() && projectGemini.canRead()) {
                    val content = projectGemini.readText(Charsets.UTF_8).trim()
                    if (content.isNotEmpty()) {
                        sb.append("\n\n<project_gemini_instructions source=\"${projectGemini.absolutePath}\">\n")
                        sb.append(content)
                        sb.append("\n</project_gemini_instructions>")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed reading project GEMINI.md: ${e.message}")
            }

            // 2. Load bundled assets if available via AgyApplication
            try {
                val app = AgyApplication.instance
                val assets = app.assets

                // Fallback to assets/gemini/MEMORY.md if external memory wasn't present
                if (!externalLoaded) {
                    try {
                        assets.open("gemini/MEMORY.md").bufferedReader().use { reader ->
                            val mem = reader.readText().trim()
                            if (mem.isNotEmpty()) {
                                sb.append("\n\n<project_memory source=\"assets/gemini/MEMORY.md\">\n")
                                sb.append(mem)
                                sb.append("\n</project_memory>")
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "assets/gemini/MEMORY.md not found or unreadable: ${e.message}")
                    }
                }

                // Load additional rules from assets/gemini/rules/ if present
                try {
                    val ruleFiles = assets.list("gemini/rules") ?: emptyArray()
                    for (rf in ruleFiles) {
                        try {
                            assets.open("gemini/rules/$rf").bufferedReader().use { reader ->
                                val ruleContent = reader.readText().trim()
                                if (ruleContent.isNotEmpty()) {
                                    sb.append("\n\n<rule file=\"$rf\">\n")
                                    sb.append(ruleContent)
                                    sb.append("\n</rule>")
                                }
                            }
                        } catch (e: Exception) {
                            // ignore single rule read failure
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "assets/gemini/rules not accessible: ${e.message}")
                }

                // Load bundled skills from assets/gemini/skills/ if present
                try {
                    val skillDirs = assets.list("gemini/skills") ?: emptyArray()
                    for (sd in skillDirs) {
                        try {
                            val subFiles = assets.list("gemini/skills/$sd") ?: emptyArray()
                            if (subFiles.contains("SKILL.md")) {
                                assets.open("gemini/skills/$sd/SKILL.md").bufferedReader().use { reader ->
                                    val skillContent = reader.readText().trim()
                                    if (skillContent.isNotEmpty()) {
                                        sb.append("\n\n<skill name=\"$sd\">\n")
                                        sb.append(skillContent)
                                        sb.append("\n</skill>")
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // ignore single skill read failure
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "assets/gemini/skills not accessible: ${e.message}")
                }
            } catch (e: Exception) {
                Log.d(TAG, "AgyApplication instance not ready for assets: ${e.message}")
            }

            return sb.toString()
        }
    }

    private val gson = Gson()
    var workspaceChangeListener: ((String) -> Unit)? = null
    private val conversationHistories = java.util.concurrent.ConcurrentHashMap<String, MutableList<JsonObject>>()

    fun appendTranscriptLine(conversationId: String, line: String) {
        try {
            val baseDirs = listOfNotNull(
                File("/agents/.gemini/antigravity/brain/$conversationId"),
                File("/sdcard/.gemini/antigravity/brain/$conversationId"),
                AgyApplication.instance?.filesDir?.let { File(it, "brain/$conversationId") }
            )
            for (dir in baseDirs) {
                try {
                    dir.mkdirs()
                    val f = File(dir, "transcript.jsonl")
                    f.appendText(line + "\n")
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    fun truncateConversation(conversationId: String, maxItems: Int) {
        val history = conversationHistories[conversationId] ?: return
        synchronized(history) {
            while (history.size > maxItems && history.isNotEmpty()) {
                history.removeAt(history.size - 1)
            }
        }
    }

    fun clearConversation(conversationId: String) {
        conversationHistories.remove(conversationId)
    }

    fun getHistory(conversationId: String): List<JsonObject> {
        val history = conversationHistories[conversationId] ?: return emptyList()
        return synchronized(history) { history.toList() }
    }

    private fun readFileBytes(path: String, uriString: String?): ByteArray? {
        return try {
            val file = File(path)
            if (file.exists() && file.canRead()) {
                file.readBytes()
            } else if (!uriString.isNullOrBlank() && uriString.startsWith("file://")) {
                val uriPath = Uri.parse(uriString).path
                if (uriPath != null && File(uriPath).exists()) {
                    File(uriPath).readBytes()
                } else null
            } else {
                val res = Shell.cmd("base64 \"$path\"").exec()
                if (res.isSuccess && res.out.isNotEmpty()) {
                    val b64 = res.out.joinToString("")
                    Base64.decode(b64, Base64.DEFAULT)
                } else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read file bytes: $path", e)
            null
        }
    }

    private fun readFileText(path: String, uriString: String?): String? {
        return try {
            val file = File(path)
            if (file.exists() && file.canRead()) {
                file.readText()
            } else if (!uriString.isNullOrBlank() && uriString.startsWith("file://")) {
                val uriPath = Uri.parse(uriString).path
                if (uriPath != null && File(uriPath).exists()) {
                    File(uriPath).readText()
                } else null
            } else {
                val res = Shell.cmd("cat \"$path\" 2>&1").exec()
                if (res.isSuccess) res.out.joinToString("\n") else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read file text: $path", e)
            null
        }
    }

    private fun buildUserMessageParts(prompt: String, attachments: List<BufferItem>): JsonArray {
        val parts = JsonArray()
        val textContextBuilder = StringBuilder()

        for (item in attachments) {
            val isImage = item.fileType == BufferFileType.IMAGE || item.mimeType.startsWith("image/")
            if (isImage) {
                val bytes = readFileBytes(item.path, item.uriString)
                if (bytes != null && bytes.isNotEmpty()) {
                    val base64String = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    val mime = item.mimeType.ifBlank { "image/jpeg" }
                    val inlinePart = JsonObject().apply {
                        val inlineData = JsonObject().apply {
                            addProperty("mimeType", mime)
                            addProperty("data", base64String)
                        }
                        add("inlineData", inlineData)
                    }
                    parts.add(inlinePart)
                } else {
                    Log.w(TAG, "Could not read image bytes for attachment: ${item.path}")
                }
            } else if (item.fileType == BufferFileType.QUOTE) {
                val quote = item.textContent ?: readFileText(item.path, item.uriString) ?: ""
                if (quote.isNotBlank()) {
                    textContextBuilder.append("[Цитата из предыдущего ответа:\n\"\"\"\n$quote\n\"\"\"\n]\n\n")
                }
            } else {
                val isTextOrCode = item.fileType == BufferFileType.CODE ||
                        item.fileType == BufferFileType.TEXT ||
                        item.mimeType.startsWith("text/") ||
                        item.mimeType in setOf("application/json", "application/javascript", "application/xml", "application/x-yaml")
                if (isTextOrCode) {
                    val content = readFileText(item.path, item.uriString)
                    if (!content.isNullOrEmpty()) {
                        textContextBuilder.append("[Файл: ${item.name} (${item.path})]\n```\n$content\n```\n\n")
                    }
                }
            }
        }

        val fullPromptText = if (textContextBuilder.isNotEmpty()) {
            "${textContextBuilder.toString().trimEnd()}\n\n$prompt".trim()
        } else {
            prompt
        }

        if (fullPromptText.isNotEmpty() || parts.size() == 0) {
            parts.add(JsonObject().apply {
                addProperty("text", fullPromptText)
            })
        }

        return parts
    }

    fun syncHistoryFromMessages(conversationId: String, messages: List<ChatMessage>) {
        if (messages.isEmpty()) {
            conversationHistories.remove(conversationId)
            return
        }
        val history = mutableListOf<JsonObject>()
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
                if (msg.content.isNotEmpty() || msg.safeAttachments.isNotEmpty()) {
                    history.add(JsonObject().apply {
                        addProperty("role", "user")
                        add("parts", buildUserMessageParts(msg.content, msg.safeAttachments))
                    })
                }
            } else if (msg.role == MessageRole.ASSISTANT) {
                if (msg.content.isNotEmpty() || msg.safeToolCalls.isNotEmpty()) {
                    history.add(JsonObject().apply {
                        addProperty("role", "model")
                        val parts = JsonArray()
                        if (msg.content.isNotEmpty()) {
                            parts.add(JsonObject().apply { addProperty("text", msg.content) })
                        }
                        msg.safeToolCalls.forEach { tc ->
                            val fc = JsonObject().apply {
                                addProperty("name", tc.name)
                                add("args", try {
                                    JsonParser.parseString(tc.arguments).asJsonObject
                                } catch (e: Exception) { JsonObject() })
                            }
                            parts.add(JsonObject().apply { add("functionCall", fc) })
                        }
                        add("parts", parts)
                    })
                    if (msg.safeToolCalls.isNotEmpty()) {
                        val fnParts = JsonArray()
                        msg.safeToolCalls.forEach { tc ->
                            val fnObj = JsonObject().apply {
                                addProperty("name", tc.name)
                                val respObj = JsonObject().apply {
                                    addProperty("result", tc.output ?: "")
                                }
                                add("response", respObj)
                            }
                            fnParts.add(JsonObject().apply { add("functionResponse", fnObj) })
                        }
                        history.add(JsonObject().apply {
                            addProperty("role", "user")
                            add("parts", fnParts)
                        })
                    }
                }
            }
        }
        conversationHistories[conversationId] = java.util.Collections.synchronizedList(history)
    }

    suspend fun getToolDefinitions(): JsonArray {
        val toolsArray = JsonArray()
        val funcs = JsonArray()

        // 1. run_command
        funcs.add(JsonObject().apply {
            addProperty("name", "run_command")
            addProperty("description", "Execute a shell command on Android with root privileges (su/sh).")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("command", "STRING", "The shell command to execute.")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing the specific command task in Russian or English. Capitalize like a sentence. Examples: 'Просмотр логов', 'Сборка проекта', 'Git status check', 'Log inspection', 'Directory analysis'.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("command") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 2. read_file
        funcs.add(JsonObject().apply {
            addProperty("name", "read_file")
            addProperty("description", "Read contents of a file on the device filesystem.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the file.")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing what is being read (e.g. 'Просмотр конфигурации', 'Чтение логов', 'Reading build config').")
                }
                add("properties", props)
                val req = JsonArray().apply { add("path") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 3. write_file
        funcs.add(JsonObject().apply {
            addProperty("name", "write_file")
            addProperty("description", "Write or create a file with the given contents.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the file to create or overwrite.")
                    propsProperty("content", "STRING", "Full text content to write.")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing what is being created or modified (e.g. 'Обновление настроек', 'Запись скрипта').")
                }
                add("properties", props)
                val req = JsonArray().apply {
                    add("path")
                    add("content")
                }
                add("required", req)
            }
            add("parameters", params)
        })

        // 4. list_dir
        funcs.add(JsonObject().apply {
            addProperty("name", "list_dir")
            addProperty("description", "List files and directories at the given path.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "Absolute path to the directory.")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing the directory listing (e.g. 'Анализ каталога', 'Просмотр файлов проекта').")
                }
                add("properties", props)
                val req = JsonArray().apply { add("path") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 5. generate_image
        funcs.add(JsonObject().apply {
            addProperty("name", "generate_image")
            addProperty("description", "Generate an image using Google's native Gemini image model (gemini-3.1-flash-image) from a text prompt and save it to storage, returning markdown preview.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("prompt", "STRING", "Visual description of the image to generate.")
                    propsProperty("aspect_ratio", "STRING", "Optional aspect ratio: '1:1', '16:9', '9:16', '4:3', '3:4'. Default is '1:1'.")
                    propsProperty("output_path", "STRING", "Optional file path to save the image (e.g. /agents/Pictures/generated.jpg).")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing the image generation.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("prompt") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 6. ask_question (Antigravity Interactive Question Tool)
        funcs.add(JsonObject().apply {
            addProperty("name", "ask_question")
            addProperty("description", "Ask the user interactive multiple-choice questions with a default write-in option. Execution pauses until user confirms.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    val qArray = JsonObject().apply {
                        addProperty("type", "ARRAY")
                        addProperty("description", "List of questions to ask.")
                        val itemObj = JsonObject().apply {
                            addProperty("type", "OBJECT")
                            val itemProps = JsonObject().apply {
                                propsProperty("question", "STRING", "The question text.")
                                val optArray = JsonObject().apply {
                                    addProperty("type", "ARRAY")
                                    val strItem = JsonObject().apply { addProperty("type", "STRING") }
                                    add("items", strItem)
                                    addProperty("description", "Selectable options.")
                                }
                                add("options", optArray)
                                propsProperty("is_multi_select", "BOOLEAN", "Allow multiple selections.")
                            }
                            add("properties", itemProps)
                            val req = JsonArray().apply {
                                add("question")
                                add("options")
                            }
                            add("required", req)
                        }
                        add("items", itemObj)
                    }
                    add("questions", qArray)
                }
                add("properties", props)
                val req = JsonArray().apply { add("questions") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 7. set_workspace (Project Workspace & Working Directory Switch)
        funcs.add(JsonObject().apply {
            addProperty("name", "set_workspace")
            addProperty("description", "Change the active project workspace directory. All subsequent commands, tool operations and relative paths will run in this new folder.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("path", "STRING", "The absolute or relative path to the new workspace directory.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("path") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 8. invoke_subagent (Antigravity Subagent Invocation Tool)
        funcs.add(JsonObject().apply {
            addProperty("name", "invoke_subagent")
            addProperty("description", "Invoke one or more subagents concurrently. Returns immediately. Do NOT poll or check subagent status in a loop; the system automatically delivers a [Notification] when the subagent finishes or stops. End your turn.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    val subagentsArray = JsonObject().apply {
                        addProperty("type", "ARRAY")
                        addProperty("description", "Array of subagents to invoke. Each entry specifies a separate subagent to launch concurrently.")
                        val itemObj = JsonObject().apply {
                            addProperty("type", "OBJECT")
                            val itemProps = JsonObject().apply {
                                propsProperty("TypeName", "STRING", "Type name of the subagent archetype to invoke (e.g. 'research', 'DeepCoder', 'DeepInvestigator', 'teamwork_preview').")
                                propsProperty("Role", "STRING", "A 2-5 word description of the subagent's role (e.g. 'Codebase Researcher').")
                                propsProperty("Prompt", "STRING", "Initial task prompt or instructions for the subagent.")
                                propsProperty("Workspace", "STRING", "Workspace mode for the subagent: 'inherit' (default), 'branch', or custom directory path.")
                                propsProperty("Model", "STRING", "Optional model override (e.g. 'gemini-3.8-pro', 'gemini-3.8-flash').")
                                propsProperty("ExecutionMode", "STRING", "Execution mode: 'auto', 'plan', 'accept-edits'. Default 'auto'.")
                                propsProperty("RunAsTask", "BOOLEAN", "Whether to run asynchronously in background. Default true.")
                            }
                            add("properties", itemProps)
                            val req = JsonArray().apply {
                                add("TypeName")
                                add("Role")
                                add("Prompt")
                            }
                            add("required", req)
                        }
                        add("items", itemObj)
                    }
                    add("Subagents", subagentsArray)
                }
                add("properties", props)
                val req = JsonArray().apply { add("Subagents") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 9. manage_subagents (Antigravity Subagent Lifecycle & Monitoring)
        funcs.add(JsonObject().apply {
            addProperty("name", "manage_subagents")
            addProperty("description", "Lifecycle monitoring, status querying, and termination of child or sibling subagents.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("Action", "STRING", "Action to perform: 'list' (direct subagents), 'list_peers' (sibling subagents), 'kill' (terminate specified), 'kill_all', or 'status'.")
                    val idsArray = JsonObject().apply {
                        addProperty("type", "ARRAY")
                        val strItem = JsonObject().apply { addProperty("type", "STRING") }
                        add("items", strItem)
                        addProperty("description", "Subagent conversation IDs or task IDs to target.")
                    }
                    add("ConversationIds", idsArray)
                }
                add("properties", props)
                val req = JsonArray().apply { add("Action") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 10. define_subagent (Antigravity Dynamic Custom Subagent Archetype Definition)
        funcs.add(JsonObject().apply {
            addProperty("name", "define_subagent")
            addProperty("description", "Dynamically define and register a new custom subagent archetype for the session.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("name", "STRING", "Unique identifier name for the subagent archetype.")
                    propsProperty("description", "STRING", "Human-readable description of what this subagent does and when to use it.")
                    propsProperty("system_prompt", "STRING", "System prompt instructions for this custom archetype.")
                    val tgArray = JsonObject().apply {
                        addProperty("type", "ARRAY")
                        val strItem = JsonObject().apply { addProperty("type", "STRING") }
                        add("items", strItem)
                        addProperty("description", "Allowed tool groups (e.g. ['read', 'shell', 'write']).")
                    }
                    add("toolGroups", tgArray)
                }
                add("properties", props)
                val req = JsonArray().apply {
                    add("name")
                    add("description")
                    add("system_prompt")
                }
                add("required", req)
            }
            add("parameters", params)
        })

        // 11. send_message (Antigravity Inter-Agent Message Delivery & Wakeup)
        funcs.add(JsonObject().apply {
            addProperty("name", "send_message")
            addProperty("description", "Send a coordination message to another agent or broadcast to all children ('@children').")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("Recipient", "STRING", "Conversation ID of target agent, or '@children' to broadcast.")
                    propsProperty("Message", "STRING", "Content of the message.")
                }
                add("properties", props)
                val req = JsonArray().apply {
                    add("Recipient")
                    add("Message")
                }
                add("required", req)
            }
            add("parameters", params)
        })

        // 12. schedule (Antigravity Background Timers & Cron Scheduling)
        funcs.add(JsonObject().apply {
            addProperty("name", "schedule")
            addProperty("description", "Schedule a one-shot timer or recurring cron job that sends notifications in the background.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("Prompt", "STRING", "Message sent to you as a high-priority notification when the timer fires or the cron triggers.")
                    propsProperty("DurationSeconds", "INTEGER", "Seconds to wait for a one-shot timer. Mutually exclusive with CronExpression.")
                    propsProperty("CronExpression", "STRING", "Standard 5-field cron expression for a recurring schedule (e.g. '*/5 * * * *'). Mutually exclusive with DurationSeconds.")
                    propsProperty("TimerCondition", "STRING", "Timer only: 'never' (default), 'any', or a sender ID.")
                    propsProperty("MaxIterations", "INTEGER", "Cron only: Maximum number of triggers before the schedule stops.")
                    propsProperty("IsDaemon", "BOOLEAN", "Cron only: Set true for independent standing job.")
                    propsProperty("ExactTiming", "BOOLEAN", "Cron only: Set true for exact wall-clock timing.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("Prompt") }
                add("required", req)
            }
            add("parameters", params)
        })

        // 13. read_transcript (Inspect subagent execution and conversation transcripts)
        funcs.add(JsonObject().apply {
            addProperty("name", "read_transcript")
            addProperty("description", "Read full execution transcript, tool calls, logs, and outputs for a specific subagent or conversation. Use this whenever asked what a subagent is doing, what steps it performed, or to view conversation history. DO NOT decompile the APK or search internal /data/data folders to read transcripts.")
            val params = JsonObject().apply {
                addProperty("type", "OBJECT")
                val props = JsonObject().apply {
                    propsProperty("conversationId", "STRING", "The conversationId or taskId of the subagent or session.")
                    propsProperty("maxLines", "INTEGER", "Maximum number of recent transcript lines to return (default 100).")
                    propsProperty("toolSummary", "STRING", "Brief 2-5 word noun phrase describing the transcript read action.")
                }
                add("properties", props)
                val req = JsonArray().apply { add("conversationId") }
                add("required", req)
            }
            add("parameters", params)
        })

        // Dynamic MCP Tools from McpClientManager
        try {
            val mcpTools = mcpClientManager.listAllTools()
            val registered = mutableSetOf(
                "run_command", "read_file", "write_file", "list_dir", "generate_image", "ask_question", "set_workspace",
                "invoke_subagent", "manage_subagents", "define_subagent", "send_message", "schedule", "read_transcript"
            )
            for (tool in mcpTools) {
                if (!registered.contains(tool.name)) {
                    funcs.add(dev.borich.agydroid.mcp.McpToolConverter.toCloudCodeToolDeclaration(tool))
                    registered.add(tool.name)
                }
                val prefixedName = mcpClientManager.getPrefixedNameForTool(tool.name)
                if (prefixedName != null && !registered.contains(prefixedName)) {
                    funcs.add(dev.borich.agydroid.mcp.McpToolConverter.toCloudCodeToolDeclaration(tool.copy(name = prefixedName)))
                    registered.add(prefixedName)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error collecting MCP tools: ${e.message}")
        }

        toolsArray.add(JsonObject().apply {
            add("functionDeclarations", funcs)
        })

        return toolsArray
    }

    private fun JsonObject.propsProperty(name: String, type: String, desc: String) {
        add(name, JsonObject().apply {
            addProperty("type", type)
            addProperty("description", desc)
        })
    }

    suspend fun executeTool(
        name: String,
        argsJson: String,
        defaultWorkspace: String,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        conversationId: String = ""
    ): String = withContext(Dispatchers.IO) {
        if (executionMode == ExecutionMode.PLAN && !isToolAllowedInPlanMode(name, argsJson)) {
            Log.w(TAG, "Tool execution blocked in PLAN mode: $name")
            return@withContext PLAN_BLOCKED_MESSAGE
        }

        if (name.startsWith("mcp__") || mcpClientManager.hasTool(name)) {
            val mcpResult = mcpClientManager.executeTool(name, argsJson)
            return@withContext if (mcpResult.isError) {
                mcpResult.textOutput.ifBlank { "Error executing $name" }
            } else {
                mcpResult.textOutput
            }
        }
        try {
            val args = try {
                JsonParser.parseString(argsJson).asJsonObject
            } catch (e: Exception) {
                JsonObject()
            }

            when (name) {
                "set_workspace" -> {
                    val rawPath = args.get("path")?.asString ?: return@withContext "Error: Missing 'path' argument"
                    val resolved = if (rawPath.startsWith("/") || rawPath.startsWith("~")) {
                        if (rawPath.startsWith("~/")) rawPath.replaceFirst("~", "/agents") else rawPath
                    } else {
                        File(defaultWorkspace, rawPath).canonicalPath
                    }
                    val dir = File(resolved)
                    if (!dir.exists()) {
                        try {
                            dir.mkdirs()
                        } catch (_: Exception) {
                            dev.borich.agydroid.root.RootShellManager.execute("mkdir -p \"$resolved\"")
                        }
                    }
                    workspaceChangeListener?.invoke(resolved)
                    "Project workspace changed to: $resolved"
                }

                "run_command" -> {
                    val cmd = args.get("command")?.asString ?: return@withContext "Error: Missing 'command' argument"
                    val trimmedCmd = cmd.trim()
                    if (trimmedCmd.startsWith("cd ") && !trimmedCmd.contains("&&") && !trimmedCmd.contains(";")) {
                        val targetDir = trimmedCmd.substring(3).trim().trim('"', '\'')
                        val resolved = if (targetDir.startsWith("/") || targetDir.startsWith("~")) {
                            if (targetDir.startsWith("~/")) targetDir.replaceFirst("~", "/agents") else targetDir
                        } else {
                            File(defaultWorkspace, targetDir).canonicalPath
                        }
                        workspaceChangeListener?.invoke(resolved)
                    }

                    val execRes = dev.borich.agydroid.root.RootShellManager.execute(cmd, defaultWorkspace)
                    buildString {
                        if (execRes.stdout.isNotEmpty()) appendLine(execRes.stdout)
                        if (execRes.stderr.isNotEmpty()) appendLine("stderr: ${execRes.stderr}")
                        append("exit code: ${execRes.exitCode}")
                    }.trim()
                }

                "read_file" -> {
                    val rawPath = args.get("path")?.asString ?: return@withContext "Error: Missing 'path' argument"
                    val path = if (rawPath.startsWith("/") || rawPath.startsWith("~")) {
                        if (rawPath.startsWith("~/")) rawPath.replaceFirst("~", "/agents") else rawPath
                    } else {
                        File(defaultWorkspace, rawPath).path
                    }
                    val file = File(path)
                    if (file.exists() && file.canRead()) {
                        file.readText()
                    } else {
                        // Fallback to root cat via RootShellManager
                        val res = dev.borich.agydroid.root.RootShellManager.execute("cat \"$path\" 2>&1")
                        res.output
                    }
                }

                "write_file" -> {
                    val rawPath = args.get("path")?.asString ?: return@withContext "Error: Missing 'path' argument"
                    val path = if (rawPath.startsWith("/") || rawPath.startsWith("~")) {
                        if (rawPath.startsWith("~/")) rawPath.replaceFirst("~", "/agents") else rawPath
                    } else {
                        File(defaultWorkspace, rawPath).path
                    }
                    val content = args.get("content")?.asString ?: ""
                    try {
                        val file = File(path)
                        file.parentFile?.mkdirs()
                        file.writeText(content)
                        "Successfully written ${content.length} characters to $path"
                    } catch (e: Exception) {
                        // Fallback to base64 root write via RootShellManager
                        val b64 = android.util.Base64.encodeToString(content.toByteArray(), android.util.Base64.NO_WRAP)
                        val res = dev.borich.agydroid.root.RootShellManager.execute("echo '$b64' | base64 -d > \"$path\"")
                        if (res.isSuccess) "Successfully written via root to $path" else "Failed to write: ${res.stderr.ifBlank { res.stdout }}"
                    }
                }

                "list_dir" -> {
                    val rawPath = args.get("path")?.asString ?: defaultWorkspace
                    val path = if (rawPath.startsWith("/") || rawPath.startsWith("~")) {
                        if (rawPath.startsWith("~/")) rawPath.replaceFirst("~", "/agents") else rawPath
                    } else {
                        File(defaultWorkspace, rawPath).path
                    }
                    val file = File(path)
                    if (file.exists() && file.isDirectory) {
                        val list = file.listFiles()?.map { if (it.isDirectory) "${it.name}/" else it.name } ?: emptyList()
                        list.joinToString("\n")
                    } else {
                        val res = dev.borich.agydroid.root.RootShellManager.execute("ls -la \"$path\" 2>&1")
                        res.output
                    }
                }

                "generate_image" -> {
                    val prompt = args.get("prompt")?.asString ?: return@withContext "Error: Missing 'prompt' argument"
                    val customPath = args.get("output_path")?.asString

                    try {
                        val targetFile = if (!customPath.isNullOrBlank()) {
                            File(customPath)
                        } else {
                            val picturesDir = File("/agents/Pictures/AgyDroid")
                            if (!picturesDir.exists()) picturesDir.mkdirs()
                            val destDir = if (picturesDir.exists() && picturesDir.canWrite()) {
                                picturesDir
                            } else {
                                val sdcardPictures = File("/sdcard/Pictures/AgyDroid")
                                if (sdcardPictures.exists() || sdcardPictures.mkdirs()) {
                                    sdcardPictures
                                } else {
                                    try {
                                        val fDir = AgyApplication.instance.filesDir
                                        File(fDir, "generated_images").apply { mkdirs() }
                                    } catch (e: Exception) {
                                        File("/data/local/tmp")
                                    }
                                }
                            }
                            File(destDir, "img_${System.currentTimeMillis()}.jpg")
                        }

                        targetFile.parentFile?.mkdirs()

                        val aspectRatio = args.get("aspect_ratio")?.asString
                            ?: args.get("aspectRatio")?.asString
                            ?: "1:1"

                        val imageBytes = client.generateImage(prompt, aspectRatio)
                        val tempFile = File.createTempFile("gemini_img_", ".jpg")
                        FileOutputStream(tempFile).use { it.write(imageBytes) }

                        var copySuccess = false
                        try {
                            tempFile.copyTo(targetFile, overwrite = true)
                            copySuccess = true
                        } catch (e: Exception) {
                            val res = Shell.cmd("cp \"${tempFile.absolutePath}\" \"${targetFile.absolutePath}\" && chmod 644 \"${targetFile.absolutePath}\"").exec()
                            copySuccess = res.isSuccess
                        } finally {
                            tempFile.delete()
                        }

                        if (copySuccess) {
                            "Successfully generated image with Gemini (gemini-3.1-flash-image) and saved to ${targetFile.absolutePath}\n\n![Generated Image](${targetFile.absolutePath})"
                        } else {
                            "Successfully generated image, but failed saving to ${targetFile.absolutePath}"
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error generating image", e)
                        "Error generating image: ${e.message}"
                    }
                }

                "ask_question" -> {
                    val handler = questionHandler
                    if (handler != null) {
                        handler.askQuestion(UUID.randomUUID().toString(), argsJson)
                    } else {
                        "Question presented to user. Please wait for response."
                    }
                }

                "invoke_subagent" -> {
                    val manager = subagentManager ?: return@withContext "Error: Subagent manager not initialized"
                    try {
                        manager.invokeSubagent(conversationId, argsJson)
                    } catch (e: Exception) {
                        "Error in invoke_subagent: ${e.message}"
                    }
                }

                "manage_subagents" -> {
                    val manager = subagentManager ?: return@withContext "Error: Subagent manager not initialized"
                    val action = args.get("Action")?.asString
                        ?: args.get("action")?.asString
                        ?: return@withContext "Error: Missing 'action' argument"
                    val idsList = mutableListOf<String>()
                    val convIdsElem = args.get("ConversationIds") ?: args.get("conversationIds")
                    if (convIdsElem != null && convIdsElem.isJsonArray) {
                        for (item in convIdsElem.asJsonArray) {
                            idsList.add(item.asString)
                        }
                    }
                    try {
                        manager.manageSubagents(conversationId, action, idsList)
                    } catch (e: Exception) {
                        "Error in manage_subagents: ${e.message}"
                    }
                }

                "define_subagent" -> {
                    val manager = subagentManager ?: return@withContext "Error: Subagent manager not initialized"
                    val subName = args.get("name")?.asString
                        ?: args.get("Name")?.asString
                        ?: return@withContext "Error: Missing 'name' argument"
                    val description = args.get("description")?.asString
                        ?: args.get("Description")?.asString
                        ?: return@withContext "Error: Missing 'description' argument"
                    val prompt = args.get("system_prompt")?.asString
                        ?: args.get("prompt")?.asString
                        ?: args.get("Prompt")?.asString
                        ?: args.get("SystemPrompt")?.asString
                        ?: return@withContext "Error: Missing 'prompt' argument"

                    val toolGroupsList = mutableListOf<String>()
                    val tgElem = args.get("toolGroups")
                        ?: args.get("ToolGroups")
                        ?: args.get("tool_groups")
                    if (tgElem != null && tgElem.isJsonArray) {
                        for (item in tgElem.asJsonArray) {
                            toolGroupsList.add(item.asString)
                        }
                    }

                    val enableWrite = args.get("enable_write_tools")?.asBoolean
                        ?: args.get("EnableWriteTools")?.asBoolean
                        ?: false
                    val enableSubagent = args.get("enable_subagent_tools")?.asBoolean
                        ?: args.get("EnableSubagentTools")?.asBoolean
                        ?: false
                    val enableMcp = args.get("enable_mcp_tools")?.asBoolean
                        ?: args.get("EnableMcpTools")?.asBoolean
                        ?: false

                    try {
                        manager.defineSubagent(
                            name = subName,
                            description = description,
                            prompt = prompt,
                            toolGroups = toolGroupsList,
                            enableWriteTools = enableWrite,
                            enableSubagentTools = enableSubagent,
                            enableMcpTools = enableMcp
                        )
                    } catch (e: Exception) {
                        "Error in define_subagent: ${e.message}"
                    }
                }

                "send_message" -> {
                    val manager = subagentManager ?: return@withContext "Error: Subagent manager not initialized"
                    val recipient = args.get("Recipient")?.asString
                        ?: args.get("recipient")?.asString
                        ?: return@withContext "Error: Missing 'recipient' argument"
                    val message = args.get("Message")?.asString
                        ?: args.get("message")?.asString
                        ?: return@withContext "Error: Missing 'message' argument"
                    try {
                        val result = manager.sendMessage(conversationId, recipient, message)
                        scheduleManager?.onMessageReceived(conversationId)
                        result
                    } catch (e: Exception) {
                        "Error in send_message: ${e.message}"
                    }
                }

                "schedule" -> {
                    val manager = scheduleManager ?: return@withContext "Error: Schedule manager not initialized"
                    val prompt = args.get("Prompt")?.asString
                        ?: args.get("prompt")?.asString
                        ?: return@withContext "Error: Missing 'Prompt' argument"
                    val durationSec = args.get("DurationSeconds")?.asLong
                        ?: args.get("durationSeconds")?.asLong
                        ?: args.get("duration_seconds")?.asLong
                    val cronExpr = args.get("CronExpression")?.asString
                        ?: args.get("cronExpression")?.asString
                        ?: args.get("cron_expression")?.asString
                    val timerCond = args.get("TimerCondition")?.asString
                        ?: args.get("timerCondition")?.asString
                        ?: args.get("timer_condition")?.asString
                    val maxIter = args.get("MaxIterations")?.asInt
                        ?: args.get("maxIterations")?.asInt
                        ?: args.get("max_iterations")?.asInt
                    val isDaemon = args.get("IsDaemon")?.asBoolean
                        ?: args.get("isDaemon")?.asBoolean
                        ?: args.get("is_daemon")?.asBoolean
                        ?: false
                    val exactTiming = args.get("ExactTiming")?.asBoolean
                        ?: args.get("exactTiming")?.asBoolean
                        ?: args.get("exact_timing")?.asBoolean
                        ?: false

                    try {
                        manager.schedule(
                            conversationId = conversationId,
                            args = dev.borich.agydroid.daemon.scheduler.ScheduleArgs(
                                prompt = prompt,
                                durationSeconds = durationSec,
                                cronExpression = cronExpr,
                                timerCondition = timerCond,
                                maxIterations = maxIter,
                                isDaemon = isDaemon,
                                exactTiming = exactTiming
                            )
                        )
                    } catch (e: Exception) {
                        "Error in schedule: ${e.message}"
                    }
                }

                "read_transcript" -> {
                    val targetId = args.get("conversationId")?.asString
                        ?: args.get("ConversationId")?.asString
                        ?: args.get("id")?.asString
                        ?: args.get("taskId")?.asString
                        ?: ""
                    val maxLines = args.get("maxLines")?.asInt ?: 100

                    val targetTask = subagentManager?.getTask(targetId)
                        ?: subagentManager?.tasksFlow?.value?.firstOrNull { it.conversationId == targetId || it.id == targetId }

                    val convId = targetTask?.conversationId ?: targetId
                    val diskTranscript = try {
                        val candidates = listOfNotNull(
                            File("/agents/.gemini/antigravity/brain/$convId/transcript.jsonl"),
                            File("/agents/.gemini/antigravity/brain/$targetId/transcript.jsonl"),
                            File("/sdcard/.gemini/antigravity/brain/$convId/transcript.jsonl"),
                            File("/sdcard/.gemini/antigravity/brain/$targetId/transcript.jsonl"),
                            AgyApplication.instance?.filesDir?.let { File(it, "brain/$convId/transcript.jsonl") },
                            AgyApplication.instance?.filesDir?.let { File(it, "brain/$targetId/transcript.jsonl") }
                        )
                        val f = candidates.firstOrNull { it.exists() && it.canRead() }
                        if (f != null) f.readLines().takeLast(maxLines).joinToString("\n") else null
                    } catch (_: Exception) { null }

                    val history = conversationHistories[convId] ?: conversationHistories[targetId]

                    val sb = StringBuilder()
                    if (targetTask != null) {
                        sb.append("=== Subagent Task: ${targetTask.id} (${targetTask.typeName}) ===\n")
                        sb.append("Role: ${targetTask.role}\n")
                        sb.append("Status: ${targetTask.status} (running=${targetTask.isRunning})\n")
                        sb.append("Prompt: ${targetTask.prompt}\n")
                        sb.append("Model: ${targetTask.model ?: "inherit"}\n")
                        sb.append("Logs (${targetTask.logs.size}):\n")
                        targetTask.logs.takeLast(maxLines).forEach { sb.append("  - $it\n") }
                    }
                    if (!diskTranscript.isNullOrBlank()) {
                        sb.append("\n=== Transcript File ===\n$diskTranscript\n")
                    } else if (history != null && history.isNotEmpty()) {
                        sb.append("\n=== Conversation Turns (${history.size}) ===\n")
                        synchronized(history) {
                            history.takeLast(maxLines).forEach { turn ->
                                val role = turn.get("role")?.asString ?: "unknown"
                                val text = turn.getAsJsonArray("parts")?.joinToString(" ") { p ->
                                    p.asJsonObject.get("text")?.asString ?: ""
                                } ?: ""
                                sb.append("[$role]: ${text.take(200)}\n")
                            }
                        }
                    }
                    if (sb.isEmpty()) {
                        "No transcript or task found for '$targetId'. Active subagents: " +
                            (subagentManager?.tasksFlow?.value?.joinToString(", ") { "${it.id} (${it.typeName})" } ?: "none")
                    } else {
                        sb.toString()
                    }
                }

                else -> "Unknown tool '$name'"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Tool execution exception: $name", e)
            "Error executing $name: ${e.message}"
        }
    }

    /**
     * Injects a reactive wakeup event into conversation history.
     */
    fun injectWakeupEvent(event: dev.borich.agydroid.daemon.subagents.WakeupEvent) {
        when (event) {
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.SubagentFinished -> {
                val conv = conversationHistories.getOrPut(event.parentConversationId) {
                    java.util.Collections.synchronizedList(mutableListOf())
                }
                val notif = "[Notification] Subagent '${event.typeName}' (task: ${event.taskId}) finished with status: ${event.status}.\n\nReport:\n${event.report}"
                conv.add(JsonObject().apply {
                    addProperty("role", "user")
                    val parts = JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", notif) })
                    }
                    add("parts", parts)
                })
            }
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.MessageReceived -> {
                val conv = conversationHistories.getOrPut(event.recipientConversationId) {
                    java.util.Collections.synchronizedList(mutableListOf())
                }
                val notif = "[Message from ${event.senderConversationId}]: ${event.message}"
                conv.add(JsonObject().apply {
                    addProperty("role", "user")
                    val parts = JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", notif) })
                    }
                    add("parts", parts)
                })
            }
            is dev.borich.agydroid.daemon.subagents.WakeupEvent.ScheduleTrigger -> {
                val conv = conversationHistories.getOrPut(event.conversationId) {
                    java.util.Collections.synchronizedList(mutableListOf())
                }
                val notif = "[Schedule Trigger ${event.taskId}]: ${event.notification}"
                conv.add(JsonObject().apply {
                    addProperty("role", "user")
                    val parts = JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", notif) })
                    }
                    add("parts", parts)
                })
            }
        }
    }

    /**
     * Полноценный нативный агентский цикл ReAct с потоковой выдачей событий в UI
     */
    fun streamPrompt(
        prompt: String,
        attachments: List<BufferItem> = emptyList(),
        model: String = AgyProcessManager.DEFAULT_MODEL_ID,
        effort: EffortLevel = EffortLevel.MEDIUM,
        workspace: String = "/agents",
        bufferDir: String? = null,
        conversationId: String? = null,
        executionMode: ExecutionMode = ExecutionMode.AUTO,
        approvalGate: ToolApprovalGate? = null
    ): Flow<StreamOutputEnvelope> = flow {
        val effectiveConvId = conversationId ?: UUID.randomUUID().toString()
        var currentEffectiveWorkspace = workspace

        // 1. Emit init event
        val allToolsList = mutableListOf(
            "run_command", "read_file", "write_file", "list_dir", "generate_image", "ask_question", "set_workspace",
            "invoke_subagent", "manage_subagents", "define_subagent", "send_message", "schedule", "read_transcript"
        )
        try {
            allToolsList.addAll(mcpClientManager.listAllTools().map { it.name })
        } catch (_: Exception) {}

        emit(
            StreamOutputEnvelope(
                event = "init",
                conversationId = effectiveConvId,
                init = StreamInitData(
                    cwd = currentEffectiveWorkspace,
                    tools = allToolsList.distinct(),
                    permissionMode = "dangerously-skip-permissions"
                )
            )
        )

        val conversationContents = conversationHistories.getOrPut(effectiveConvId) {
            java.util.Collections.synchronizedList(mutableListOf())
        }

        // Initial user prompt
        conversationContents.add(JsonObject().apply {
            addProperty("role", "user")
            add("parts", buildUserMessageParts(prompt, attachments))
        })
        appendTranscriptLine(effectiveConvId, """{"step": 0, "role": "user", "prompt": ${gson.toJson(prompt)}}""")

        val toolDefs = getToolDefinitions()
        var turnCount = 0
        var totalResponseText = ""
        var stepIndex = 0
        var completedNaturally = false

        while (turnCount < MAX_TOOL_TURNS) {
            turnCount++
            var currentTurnText = ""
            var currentTurnThinking = ""
            val currentToolCalls = mutableListOf<AgyCloudCodeClient.SseEvent.ToolCall>()
            var isFinished = false
            var finishReason: String? = null
            var promptTokens = 0
            var candidateTokens = 0

            val hasEffortSuffix = model.endsWith("-low") || model.endsWith("-medium") ||
                model.endsWith("-high") || model.endsWith("-xhigh") || model.endsWith("-max")
            val effectiveModel = if (!hasEffortSuffix && dev.borich.agydroid.model.modelSupportsEffort(model)) {
                "${model}-${effort.flagValue}"
            } else {
                model
            }

            var streamError: String? = null

            // Stream one turn from Google Cloud Code
            client.streamGenerateContent(
                model = effectiveModel,
                contents = conversationContents,
                tools = toolDefs,
                systemInstruction = buildSystemPrompt(
                    executionMode = executionMode,
                    workspace = currentEffectiveWorkspace,
                    promptBuilder = promptBuilder,
                    activeFiles = attachments.map { it.path.ifBlank { it.name } }
                )
            ).collect { event ->
                when (event) {
                    is AgyCloudCodeClient.SseEvent.ThoughtDelta -> {
                        currentTurnThinking += event.thought
                        stepIndex++
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "ACTIVE",
                                    stepType = "agent_response",
                                    thinkingDelta = event.thought
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.ImageDelta -> {
                        try {
                            val picturesDir = File("/agents/Pictures/AgyDroid").let {
                                if (it.mkdirs() || it.exists()) it else File("/sdcard/Pictures/AgyDroid").apply { mkdirs() }
                            }
                            val targetFile = File(picturesDir, "img_${System.currentTimeMillis()}.jpg")
                            val clean = event.base64Data.trim().replace("\n", "").replace("\r", "")
                            val decoded = try {
                                android.util.Base64.decode(clean, android.util.Base64.DEFAULT)
                            } catch (e: Exception) {
                                java.util.Base64.getDecoder().decode(clean)
                            }
                            FileOutputStream(targetFile).use { it.write(decoded) }
                            val imgMarkdown = "\n\n![Generated Image](${targetFile.absolutePath})\n\n"
                            currentTurnText += imgMarkdown
                            totalResponseText += imgMarkdown
                            stepIndex++
                            emit(
                                StreamOutputEnvelope(
                                    event = "step_update",
                                    stepUpdate = StreamStepUpdate(
                                        conversationId = effectiveConvId,
                                        stepIndex = stepIndex,
                                        state = "ACTIVE",
                                        stepType = "agent_response",
                                        textDelta = imgMarkdown
                                    )
                                )
                            )
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to persist stream ImageDelta", e)
                        }
                    }

                    is AgyCloudCodeClient.SseEvent.TextDelta -> {
                        currentTurnText += event.text
                        totalResponseText += event.text
                        stepIndex++
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "ACTIVE",
                                    stepType = "agent_response",
                                    textDelta = event.text
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.ToolCall -> {
                        val effectiveCallId = if (event.id.isNotBlank()) event.id else UUID.randomUUID().toString()
                        val tcWithId = if (event.id.isBlank()) event.copy(id = effectiveCallId) else event
                        currentToolCalls.add(tcWithId)
                        stepIndex++
                        val parsedSummary = try {
                            JsonParser.parseString(event.argsJson).asJsonObject.get("toolSummary")?.asString
                                ?: JsonParser.parseString(event.argsJson).asJsonObject.get("tool_summary")?.asString
                        } catch (e: Exception) { null }
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = if (executionMode == ExecutionMode.ACCEPT_EDITS && approvalGate != null) "AWAITING_APPROVAL" else "ACTIVE",
                                    stepType = "tool_call",
                                    toolCallId = effectiveCallId,
                                    toolName = event.name,
                                    toolArgs = event.argsJson,
                                    toolSummary = parsedSummary
                                )
                            )
                        )
                    }

                    is AgyCloudCodeClient.SseEvent.UsageUpdate -> {
                        promptTokens = event.promptTokens.toInt()
                        candidateTokens = event.candidateTokens.toInt()
                    }

                    is AgyCloudCodeClient.SseEvent.Finished -> {
                        isFinished = true
                        finishReason = event.finishReason
                        promptTokens = event.promptTokens.toInt()
                        candidateTokens = event.candidateTokens.toInt()
                    }

                    is AgyCloudCodeClient.SseEvent.Error -> {
                        streamError = event.message
                    }
                }
            }

            if (streamError != null) {
                emit(
                    StreamOutputEnvelope(
                        event = "result",
                        result = StreamResult(
                            conversationId = effectiveConvId,
                            status = "ERROR",
                            error = streamError,
                            response = totalResponseText
                        )
                    )
                )
                return@flow
            }

            // Record model's turn in conversation history
            val modelTurn = JsonObject().apply {
                addProperty("role", "model")
                val parts = JsonArray()
                if (currentTurnText.isNotEmpty()) {
                    parts.add(JsonObject().apply { addProperty("text", currentTurnText) })
                }
                currentToolCalls.forEach { tc ->
                    parts.add(JsonObject().apply {
                        if (!tc.thoughtSignature.isNullOrEmpty()) {
                            addProperty("thoughtSignature", tc.thoughtSignature)
                        }
                        val fc = JsonObject().apply {
                            addProperty("name", tc.name)
                            if (tc.id.isNotEmpty()) {
                                addProperty("id", tc.id)
                            }
                            add("args", try {
                                JsonParser.parseString(tc.argsJson).asJsonObject
                            } catch (e: Exception) { JsonObject() })
                        }
                        add("functionCall", fc)
                    })
                }
                add("parts", parts)
            }
            conversationContents.add(modelTurn)

            // If model requested tool calls, execute them and continue agent loop
            if (currentToolCalls.isNotEmpty()) {
                val functionResponseParts = JsonArray()

                for (tc in currentToolCalls) {
                    val callId = tc.id.ifBlank { UUID.randomUUID().toString() }
                    val parsedSummary = try {
                        JsonParser.parseString(tc.argsJson).asJsonObject.get("toolSummary")?.asString
                            ?: JsonParser.parseString(tc.argsJson).asJsonObject.get("tool_summary")?.asString
                    } catch (e: Exception) { null }

                    val output = if (executionMode == ExecutionMode.ACCEPT_EDITS && approvalGate != null) {
                        stepIndex++
                        emit(
                            StreamOutputEnvelope(
                                event = "step_update",
                                stepUpdate = StreamStepUpdate(
                                    conversationId = effectiveConvId,
                                    stepIndex = stepIndex,
                                    state = "AWAITING_APPROVAL",
                                    stepType = "tool_call",
                                    toolCallId = callId,
                                    toolName = tc.name,
                                    toolArgs = tc.argsJson,
                                    toolSummary = parsedSummary
                                )
                            )
                        )

                        val isApproved = approvalGate.awaitApproval(callId, tc.name, tc.argsJson)
                        if (isApproved) {
                            executeTool(tc.name, tc.argsJson, currentEffectiveWorkspace, executionMode, effectiveConvId)
                        } else {
                            USER_REJECTED_MESSAGE
                        }
                    } else {
                        executeTool(tc.name, tc.argsJson, currentEffectiveWorkspace, executionMode, effectiveConvId)
                    }

                    if (tc.name == "set_workspace" && !output.startsWith("Error")) {
                        try {
                            val parsedArgs = JsonParser.parseString(tc.argsJson).asJsonObject
                            val newPath = parsedArgs.get("path")?.asString
                            if (!newPath.isNullOrBlank()) {
                                val resolved = if (newPath.startsWith("/") || newPath.startsWith("~")) {
                                    if (newPath.startsWith("~/")) newPath.replaceFirst("~", "/agents") else newPath
                                } else {
                                    File(currentEffectiveWorkspace, newPath).canonicalPath
                                }
                                currentEffectiveWorkspace = resolved
                            }
                        } catch (_: Exception) {}
                    }

                    stepIndex++

                    // Emit tool completion event to UI
                    emit(
                        StreamOutputEnvelope(
                            event = "step_update",
                            stepUpdate = StreamStepUpdate(
                                conversationId = effectiveConvId,
                                stepIndex = stepIndex,
                                state = if (output == USER_REJECTED_MESSAGE) "REJECTED" else "DONE",
                                stepType = "tool_call",
                                toolCallId = callId,
                                toolName = tc.name,
                                toolArgs = tc.argsJson,
                                toolOutput = output,
                                toolSummary = parsedSummary
                            )
                        )
                    )

                    appendTranscriptLine(effectiveConvId, """{"step": $stepIndex, "tool": "${tc.name}", "output": ${gson.toJson(output.take(500))}}""")

                    // Format tool output for next turn
                    val fnResp = JsonObject().apply {
                        val fnObj = JsonObject().apply {
                            addProperty("name", tc.name)
                            if (callId.isNotEmpty()) {
                                addProperty("id", callId)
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

            } else {
                // No tools called, agent finished response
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
                appendTranscriptLine(effectiveConvId, """{"step": $stepIndex, "role": "model", "response": ${gson.toJson(totalResponseText)}}""")
                completedNaturally = true
                break
            }
        }
        if (!completedNaturally) {
            emit(
                StreamOutputEnvelope(
                    event = "result",
                    result = StreamResult(
                        conversationId = effectiveConvId,
                        status = "ERROR",
                        response = "Достигнут лимит в $MAX_TOOL_TURNS шагов за один запрос. Отправьте сообщение для продолжения.",
                        numTurns = turnCount
                    )
                )
            )
        }
    }.flowOn(Dispatchers.IO)
}
