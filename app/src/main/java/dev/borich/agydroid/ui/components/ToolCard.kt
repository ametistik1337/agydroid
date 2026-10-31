package dev.borich.agydroid.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import dev.borich.agydroid.ui.theme.DriftAccent
import dev.borich.agydroid.ui.theme.DriftDanger
import dev.borich.agydroid.ui.theme.DriftOnAccent
import dev.borich.agydroid.ui.theme.GeminiAmber
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.borich.agydroid.R
import dev.borich.agydroid.model.ToolCallInfo
import dev.borich.agydroid.model.ToolStatus
import dev.borich.agydroid.ui.theme.GeminiAmber
import dev.borich.agydroid.ui.theme.LocalAppColors

object ToolFormatter {
    private val summaryTranslations = mapOf(
        "git status check" to "Проверка статуса Git",
        "git status" to "Проверка статуса Git",
        "git diff check" to "Просмотр diff в Git",
        "git diff" to "Просмотр diff в Git",
        "git commit" to "Фиксация коммита в Git",
        "git branch check" to "Проверка ветки Git",
        "git log check" to "Просмотр истории Git",
        "unit test execution" to "Запуск модульных тестов",
        "test execution" to "Запуск тестов",
        "test execution check" to "Проверка тестов",
        "run tests" to "Запуск тестов",
        "run test" to "Запуск тестов",
        "test run" to "Запуск тестов",
        "package build" to "Сборка пакета",
        "project build" to "Сборка проекта",
        "build project" to "Сборка проекта",
        "gradle build" to "Сборка Gradle",
        "dev server startup" to "Запуск сервера разработки",
        "dev server start" to "Запуск сервера разработки",
        "dev server shutdown" to "Остановка сервера разработки",
        "directory analysis" to "Анализ каталога",
        "codebase search" to "Поиск по кодовой базе",
        "codebase exploration" to "Изучение кодовой базы",
        "code search" to "Поиск в коде",
        "web search" to "Поиск в сети",
        "search web" to "Поиск в сети",
        "file search" to "Поиск файлов",
        "read file" to "Чтение файла",
        "file read" to "Чтение файла",
        "write file" to "Запись файла",
        "file write" to "Запись файла",
        "edit file" to "Правка файла",
        "file edit" to "Правка файла",
        "list files" to "Список файлов",
        "inspect directory" to "Осмотр каталога",
        "check build" to "Проверка сборки",
        "compile project" to "Компиляция проекта",
        "compile kotlin" to "Компиляция Kotlin",
        "compile debug kotlin" to "Компиляция Kotlin (debug)",
        "install dependencies" to "Установка зависимостей",
        "update dependencies" to "Обновление зависимостей",
        "log inspection" to "Просмотр логов",
        "inspect logs" to "Просмотр логов",
        "view logs" to "Просмотр логов",
        "read logs" to "Просмотр логов",
        "checking logs" to "Просмотр логов",
        "checking logcat" to "Просмотр логов",
        "check logs" to "Просмотр логов",
        "log check" to "Просмотр логов",
        "read config" to "Чтение конфигурации",
        "reading config" to "Чтение конфигурации",
        "check config" to "Проверка конфигурации",
        "read build config" to "Чтение конфигурации сборки",
        "check status" to "Проверка статуса",
        "system inspection" to "Просмотр системы",
        "root command" to "Выполнение команды root",
        "device status" to "Статус устройства",
        "device check" to "Проверка устройства",
        "adb command" to "Команда ADB",
        "subagent launch" to "Запуск субагента",
        "launch subagent" to "Запуск субагента",
        "send message" to "Отправка сообщения",
        "task management" to "Управление задачей",
        "analyzing directory" to "Анализ каталога",
        "searching the web" to "Поиск в сети",
        "checking git status" to "Проверка статуса Git",
        "checking git diff" to "Просмотр diff в Git",
        "running tests" to "Запуск тестов",
        "running test" to "Запуск тестов",
        "searching code" to "Поиск в коде",
        "reading file" to "Чтение файла",
        "editing file" to "Правка файла",
        "writing file" to "Запись файла",
        "listing directory" to "Просмотр каталога",
        "building project" to "Сборка проекта",
        "running command" to "Выполнение команды"
    )

    fun translateOrFormatSummary(summary: String): String {
        val trimmed = summary.trim()
        val lower = trimmed.lowercase()
        val directMatch = summaryTranslations[lower]
        if (directMatch != null) return directMatch

        for ((en, ru) in summaryTranslations) {
            if (lower.startsWith(en)) {
                val remainder = trimmed.substring(en.length).trimStart(':', '-', ' ')
                return if (remainder.isNotEmpty()) "$ru: $remainder" else ru
            }
        }
        return trimmed.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    fun getActionVerb(toolName: String): String {
        return when (toolName.lowercase()) {
            "run_command", "terminal", "shell", "bash", "exec", "shell_exec" -> "Запуск команды"
            "read_file", "cat", "view_file" -> "Чтение файла"
            "write_file", "save_file", "create_file" -> "Запись файла"
            "edit_file", "modify_file", "update_file" -> "Правка файла"
            "search_web", "web_search", "google_search" -> "Поиск в сети"
            "list_dir", "ls", "dir_list" -> "Просмотр каталога"
            "code_search", "grep_search", "file_search", "find_files" -> "Поиск в проекте"
            "manage_task" -> "Управление задачей"
            "send_message" -> "Отправка сообщения"
            "invoke_subagent" -> "Запуск субагента"
            "fetch_web_page", "browser_navigate" -> "Загрузка страницы"
            "generate_image", "image_generation" -> "Генерация изображения"
            else -> {
                if (toolName.startsWith("browser_")) "Действие в браузере"
                else toolName.replace('_', ' ')
            }
        }
    }

    fun extractTargetDetail(toolName: String, argsStr: String): String? {
        if (argsStr.isBlank()) return null
        return try {
            val json = JsonParser.parseString(argsStr).asJsonObject
            when (toolName.lowercase()) {
                "run_command", "terminal", "shell", "bash", "exec", "shell_exec" -> {
                    val cmd = json.get("command")?.asString
                        ?: json.get("CommandLine")?.asString
                        ?: json.get("cmd")?.asString
                        ?: json.get("input")?.asString
                    cmd?.replace(Regex("\\s+"), " ")?.trim()
                }
                "read_file", "write_file", "edit_file", "cat", "view_file", "save_file", "create_file", "modify_file", "update_file" -> {
                    val path = json.get("path")?.asString
                        ?: json.get("Path")?.asString
                        ?: json.get("file_path")?.asString
                        ?: json.get("filePath")?.asString
                        ?: json.get("target")?.asString
                    path?.let { extractFileNameOrShortPath(it) }
                }
                "search_web", "web_search", "google_search" -> {
                    json.get("query")?.asString
                        ?: json.get("q")?.asString
                        ?: json.get("search_query")?.asString
                }
                "list_dir", "ls", "dir_list" -> {
                    val path = json.get("path")?.asString
                        ?: json.get("Path")?.asString
                        ?: json.get("dir")?.asString
                    path?.let { extractFileNameOrShortPath(it) }
                }
                "code_search", "grep_search", "file_search", "find_files" -> {
                    json.get("query")?.asString
                        ?: json.get("pattern")?.asString
                        ?: json.get("path")?.asString
                }
                "manage_task" -> {
                    json.get("action")?.asString ?: json.get("Action")?.asString
                }
                "send_message" -> {
                    json.get("recipient")?.asString ?: json.get("Recipient")?.asString
                }
                "invoke_subagent" -> {
                    json.get("role")?.asString
                        ?: json.get("Role")?.asString
                        ?: json.get("typeName")?.asString
                        ?: json.get("TypeName")?.asString
                }
                "generate_image" -> {
                    json.get("prompt")?.asString
                }
                else -> {
                    json.get("command")?.asString
                        ?: json.get("CommandLine")?.asString
                        ?: json.get("path")?.asString
                        ?: json.get("Path")?.asString
                        ?: json.get("query")?.asString
                        ?: json.get("name")?.asString
                }
            }
        } catch (e: Exception) {
            val trimmed = argsStr.trim()
            if (!trimmed.startsWith("{") && trimmed.length < 80) trimmed else null
        }
    }

    private fun extractFileNameOrShortPath(path: String): String {
        val clean = path.trim().removeSuffix("/")
        val lastSlash = clean.lastIndexOf('/')
        return if (lastSlash >= 0 && lastSlash < clean.length - 1) {
            clean.substring(lastSlash + 1)
        } else {
            clean
        }
    }

    fun inferToolSummary(toolName: String, arguments: String): String {
        val cleanName = toolName.lowercase().trim()
        val json = try {
            JsonParser.parseString(arguments).asJsonObject
        } catch (_: Exception) { null }

        val rawCmd = json?.get("command")?.asString
            ?: json?.get("CommandLine")?.asString
            ?: json?.get("cmd")?.asString
            ?: if (!arguments.trim().startsWith("{")) arguments.trim() else ""

        val rawPath = json?.get("path")?.asString
            ?: json?.get("Path")?.asString
            ?: json?.get("file")?.asString
            ?: json?.get("target")?.asString
            ?: json?.get("dir")?.asString
            ?: ""

        val cleanPath = rawPath.removeSuffix("/")
        val fileName = cleanPath.substringAfterLast('/')

        return when {
            cleanName in setOf("run_command", "terminal", "shell", "bash", "exec", "shell_exec") -> {
                val cmd = rawCmd.lowercase().trim()
                when {
                    cmd.contains("logcat") || cmd.contains("dmesg") || cmd.contains(".log") -> "Просмотр логов"
                    cmd.startsWith("git status") -> "Проверка статуса Git"
                    cmd.startsWith("git diff") -> "Просмотр diff в Git"
                    cmd.startsWith("git log") -> "Просмотр истории Git"
                    cmd.startsWith("git commit") || cmd.startsWith("git add") -> "Фиксация коммита в Git"
                    cmd.startsWith("git branch") || cmd.startsWith("git checkout") || cmd.startsWith("git switch") -> "Переключение ветки Git"
                    cmd.startsWith("git pull") || cmd.startsWith("git push") || cmd.startsWith("git fetch") -> "Синхронизация Git"
                    cmd.contains("assemble") || cmd.contains("build") -> "Сборка проекта"
                    cmd.contains("test") -> "Запуск тестов"
                    cmd.contains("clean") -> "Очистка сборки"
                    cmd.contains("adb devices") -> "Проверка устройств ADB"
                    cmd.contains("pm install") || cmd.contains("adb install") -> "Установка пакета"
                    cmd.contains("pm list") -> "Список пакетов Android"
                    cmd.contains("am start") -> "Запуск активности Android"
                    cmd.contains("am force-stop") -> "Остановка приложения"
                    cmd.startsWith("ps") || cmd.startsWith("pidof") || cmd.startsWith("top") || cmd.startsWith("htop") -> "Мониторинг процессов"
                    cmd.startsWith("kill") || cmd.startsWith("pkill") -> "Остановка процессов"
                    cmd.startsWith("ls") -> "Просмотр каталога"
                    cmd.startsWith("cat") || cmd.startsWith("head") || cmd.startsWith("tail") || cmd.startsWith("grep") || cmd.startsWith("find") -> {
                        if (cmd.contains("log")) "Просмотр логов" else "Чтение файла"
                    }
                    cmd.startsWith("mkdir") || cmd.startsWith("touch") -> "Создание файлов"
                    cmd.startsWith("rm") -> "Удаление файлов"
                    cmd.startsWith("chmod") || cmd.startsWith("chown") -> "Изменение прав доступа"
                    cmd.startsWith("curl") || cmd.startsWith("wget") || cmd.startsWith("ping") -> "Сетевой запрос"
                    cmd.startsWith("su") -> "Выполнение команды root"
                    cmd.isNotBlank() -> {
                        val first = cmd.split(" ").firstOrNull()?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } ?: "Команда"
                        "Выполнение $first"
                    }
                    else -> "Выполнение команды"
                }
            }
            cleanName in setOf("read_file", "view_file", "cat") -> {
                val pLower = cleanPath.lowercase()
                when {
                    pLower.contains(".log") || pLower.contains("logcat") || pLower.contains("dmesg") -> "Просмотр логов"
                    pLower.contains("build.gradle") || pLower.contains("settings.gradle") || pLower.contains("pom.xml") -> "Чтение конфигурации сборки"
                    pLower.contains("androidmanifest") -> "Просмотр манифеста Android"
                    pLower.contains("config") || pLower.contains("settings") || pLower.endsWith(".json") || pLower.endsWith(".yaml") || pLower.endsWith(".toml") -> "Чтение конфигурации"
                    pLower.contains("test") -> "Просмотр тестов"
                    pLower.endsWith(".kt") || pLower.endsWith(".java") || pLower.endsWith(".rs") || pLower.endsWith(".go") || pLower.endsWith(".py") -> "Чтение исходного кода"
                    fileName.isNotBlank() -> "Чтение файла $fileName"
                    else -> "Чтение файла"
                }
            }
            cleanName in setOf("write_file", "edit_file", "save_file", "create_file", "modify_file", "replace_file_content") -> {
                val pLower = cleanPath.lowercase()
                when {
                    pLower.contains("build.gradle") || pLower.contains("settings.gradle") -> "Правка конфигурации сборки"
                    pLower.contains("config") || pLower.contains("settings") || pLower.endsWith(".json") || pLower.endsWith(".yaml") || pLower.endsWith(".toml") -> "Правка конфигурации"
                    pLower.contains("test") -> "Правка тестов"
                    pLower.endsWith(".kt") || pLower.endsWith(".java") || pLower.endsWith(".rs") || pLower.endsWith(".go") || pLower.endsWith(".py") -> "Правка исходного кода"
                    fileName.isNotBlank() -> "Запись файла $fileName"
                    else -> "Запись файла"
                }
            }
            cleanName in setOf("list_dir", "ls", "dir_list") -> {
                if (fileName.isNotBlank()) "Просмотр каталога $fileName" else "Просмотр каталога"
            }
            cleanName in setOf("generate_image", "image_generation") -> "Генерация изображения"
            cleanName in setOf("search_web", "web_search", "google_search") -> {
                val q = json?.get("query")?.asString ?: ""
                if (q.isNotBlank()) "Поиск в сети: $q" else "Поиск в сети"
            }
            cleanName in setOf("invoke_subagent") -> {
                val role = json?.get("role")?.asString ?: json?.get("Role")?.asString ?: ""
                if (role.isNotBlank()) "Запуск субагента: $role" else "Запуск субагента"
            }
            cleanName in setOf("send_message") -> "Отправка сообщения"
            cleanName in setOf("manage_task") -> {
                val act = json?.get("action")?.asString ?: json?.get("Action")?.asString ?: ""
                if (act.isNotBlank()) "Управление задачей ($act)" else "Управление задачей"
            }
            else -> {
                cleanName.replace('_', ' ').replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        }
    }

    fun resolveToolSummary(tool: ToolCallInfo): String {
        val explicit = tool.effectiveToolSummary
        if (!explicit.isNullOrBlank()) {
            return translateOrFormatSummary(explicit)
        }
        return inferToolSummary(tool.name, tool.arguments)
    }

    fun buildCompactDescription(tool: ToolCallInfo): String {
        val summary = resolveToolSummary(tool)
        val verb = getActionVerb(tool.name)
        if (summary.startsWith(verb, ignoreCase = true) || summary.contains(":")) {
            return summary
        }
        val detail = extractTargetDetail(tool.name, tool.arguments)
        return if (!detail.isNullOrBlank() && !summary.contains(detail)) {
            "$summary ($detail)"
        } else {
            summary
        }
    }

    fun synthesizeTurnSummary(tools: List<ToolCallInfo>): String {
        if (tools.isEmpty()) return ""
        if (tools.size == 1) {
            val t = tools.first()
            val summary = t.effectiveToolSummary
            return if (!summary.isNullOrBlank()) {
                translateOrFormatSummary(summary)
            } else {
                val inferred = inferToolSummary(t.name, t.arguments)
                if (inferred in setOf("Просмотр логов", "Проверка статуса Git", "Просмотр diff в Git", "Сборка проекта", "Запуск тестов")) {
                    inferred
                } else {
                    getActionVerb(t.name)
                }
            }
        }

        var readCount = 0
        var writeCount = 0
        var cmdCount = 0
        var searchCount = 0
        var agentCount = 0

        for (t in tools) {
            val name = t.name.lowercase()
            when {
                name in setOf("run_command", "terminal", "shell", "bash", "exec") -> cmdCount++
                name in setOf("read_file", "view_file", "cat") -> readCount++
                name in setOf("write_file", "edit_file", "replace_file_content", "write_to_file", "modify_file") -> writeCount++
                name in setOf("find_by_name", "grep_search", "code_search", "file_search", "list_dir", "search_web") -> searchCount++
                name in setOf("invoke_subagent", "send_message", "manage_task") -> agentCount++
                else -> {}
            }
        }

        val total = tools.size
        val firstExplicit = tools.firstNotNullOfOrNull { it.effectiveToolSummary }
        val firstSummary = firstExplicit?.let { translateOrFormatSummary(it) } ?: ""
        if (firstSummary.isNotBlank()) {
            if (tools.all { it.effectiveToolSummary == firstExplicit }) {
                return "$firstSummary ($total)"
            }
            if (cmdCount == total && !firstSummary.startsWith("Выполнение", ignoreCase = true)) {
                return "$firstSummary ($total)"
            }
            if (readCount == total && !firstSummary.startsWith("Чтение", ignoreCase = true)) {
                return "$firstSummary ($total)"
            }
            if (writeCount == total && !firstSummary.startsWith("Правка", ignoreCase = true) && !firstSummary.startsWith("Запись", ignoreCase = true)) {
                return "$firstSummary ($total)"
            }
        }

        return when {
            cmdCount == total -> {
                if (firstSummary.isNotBlank() && !firstSummary.startsWith("Выполнение", ignoreCase = true)) {
                    "$firstSummary ($total)"
                } else {
                    "Выполнение команд ($total)"
                }
            }
            readCount == total -> "Чтение файлов ($total)"
            writeCount == total -> "Правка файлов ($total)"
            searchCount == total -> "Поиск в проекте ($total)"
            agentCount == total -> "Координация агентов ($total)"
            readCount + searchCount == total -> "Анализ проекта ($total)"
            writeCount > 0 && (readCount > 0 || searchCount > 0) -> "Анализ и правка кода ($total)"
            cmdCount > 0 && (writeCount > 0 || readCount > 0) -> "Сборка и изменение файлов ($total)"
            else -> {
                if (firstSummary.isNotBlank()) {
                    "$firstSummary ($total)"
                } else {
                    "Выполнение операций ($total)"
                }
            }
        }
    }

    fun formatInvocation(tool: ToolCallInfo): String {
        val argsStr = tool.arguments.trim()
        val summary = tool.effectiveToolSummary?.let { translateOrFormatSummary(it) }
        val headerPrefix = if (!summary.isNullOrBlank()) "# $summary\n" else ""

        if (argsStr.isBlank()) return "${headerPrefix}$ ${tool.name}"

        return try {
            val elem = JsonParser.parseString(argsStr)
            if (elem.isJsonObject) {
                val obj = elem.asJsonObject
                when (tool.name.lowercase()) {
                    "run_command", "terminal", "shell", "bash", "exec", "shell_exec" -> {
                        val cmd = obj.get("command")?.asString
                            ?: obj.get("CommandLine")?.asString
                            ?: obj.get("cmd")?.asString
                            ?: obj.get("input")?.asString
                        if (!cmd.isNullOrBlank()) "${headerPrefix}$ $cmd" else "${headerPrefix}$ ${tool.name}"
                    }
                    "read_file", "cat", "view_file" -> {
                        val path = obj.get("path")?.asString ?: obj.get("Path")?.asString
                        if (!path.isNullOrBlank()) "${headerPrefix}$ read_file $path" else "${headerPrefix}$ ${tool.name}"
                    }
                    "write_file", "save_file", "create_file" -> {
                        val path = obj.get("path")?.asString ?: obj.get("Path")?.asString
                        if (!path.isNullOrBlank()) "${headerPrefix}$ write_file $path" else "${headerPrefix}$ ${tool.name}"
                    }
                    "edit_file", "modify_file", "update_file" -> {
                        val path = obj.get("path")?.asString ?: obj.get("Path")?.asString
                        if (!path.isNullOrBlank()) "${headerPrefix}$ edit_file $path" else "${headerPrefix}$ ${tool.name}"
                    }
                    "search_web", "web_search", "google_search" -> {
                        val query = obj.get("query")?.asString ?: obj.get("q")?.asString
                        if (!query.isNullOrBlank()) "${headerPrefix}$ search_web \"$query\"" else "${headerPrefix}$ ${tool.name}"
                    }
                    "list_dir", "ls", "dir_list" -> {
                        val path = obj.get("path")?.asString ?: obj.get("Path")?.asString
                        if (!path.isNullOrBlank()) "${headerPrefix}$ ls -la $path" else "${headerPrefix}$ ${tool.name}"
                    }
                    "generate_image" -> {
                        val prompt = obj.get("prompt")?.asString
                        if (!prompt.isNullOrBlank()) "${headerPrefix}$ generate_image \"$prompt\"" else "${headerPrefix}$ ${tool.name}"
                    }
                    else -> "${headerPrefix}$ ${tool.name}"
                }
            } else {
                "${headerPrefix}$ $argsStr"
            }
        } catch (e: Exception) {
            "${headerPrefix}$ ${tool.name} $argsStr"
        }
    }

    fun formatFullArguments(rawArgs: String, toolName: String): String? {
        if (rawArgs.isBlank() || rawArgs == "{}") return null
        return try {
            val json = JsonParser.parseString(rawArgs)
            if (!json.isJsonObject) return rawArgs

            val obj = json.asJsonObject
            if (toolName in setOf("run_command", "terminal", "shell", "bash", "exec", "shell_exec")) {
                val nonCmdKeys = obj.keySet().filter { it !in setOf("command", "CommandLine", "toolSummary", "tool_summary") }
                if (nonCmdKeys.isEmpty()) return null
            }

            val displayObj = JsonObject()
            for ((key, value) in obj.entrySet()) {
                if (key in setOf("toolSummary", "tool_summary")) continue
                if (key in setOf("content", "Replacement", "Target") && value.isJsonPrimitive && value.asString.length > 120) {
                    displayObj.addProperty(key, "${value.asString.take(80)}... [всего ${value.asString.length} симв.]")
                } else {
                    displayObj.add(key, value)
                }
            }
            if (displayObj.size() == 0) return null

            GsonBuilder().setPrettyPrinting().create().toJson(displayObj)
        } catch (e: Exception) {
            null
        }
    }
}

@Composable
fun ToolCard(
    tool: ToolCallInfo,
    modifier: Modifier = Modifier,
    onApprove: ((ToolCallInfo) -> Unit)? = null,
    onReject: ((ToolCallInfo) -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val isAwaiting = tool.status == ToolStatus.AWAITING_APPROVAL
    var isExpanded by rememberSaveable(tool.id) { mutableStateOf(isAwaiting) }

    val rotationAngle by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "arrowRotation"
    )

    // Attention pulse indicator for AWAITING_APPROVAL
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "amberPulse"
    )

    val borderColor = when (tool.status) {
        ToolStatus.AWAITING_APPROVAL -> GeminiAmber.copy(alpha = pulseAlpha)
        ToolStatus.REJECTED -> DriftDanger.copy(alpha = 0.65f)
        ToolStatus.ERROR -> DriftDanger.copy(alpha = 0.5f)
        else -> colors.border
    }
    val borderWidth = if (isAwaiting) 1.5.dp else 1.dp

    val compactDescription = ToolFormatter.buildCompactDescription(tool)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
    ) {
        // Compact Header Row: 1 neat row with icon, action, status indicator and expand arrow
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .tactileClickable(pressedScale = 0.98f) { isExpanded = !isExpanded }
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Terminal,
                contentDescription = null,
                tint = if (isAwaiting) GeminiAmber else colors.accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = compactDescription,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))

            when (tool.status) {
                ToolStatus.AWAITING_APPROVAL -> {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = stringResource(R.string.tool_awaiting_approval),
                        tint = GeminiAmber,
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.RUNNING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = GeminiAmber
                    )
                }
                ToolStatus.COMPLETED -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.tool_done),
                        tint = Color(0xFF10B981),
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.ERROR -> {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = stringResource(R.string.tool_error),
                        tint = DriftDanger,
                        modifier = Modifier.size(15.dp)
                    )
                }
                ToolStatus.REJECTED -> {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = stringResource(R.string.tool_rejected),
                        tint = DriftDanger,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = if (isExpanded) "Свернуть" else "Развернуть",
                tint = colors.textMuted,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(rotationAngle)
            )
        }

        // Action Buttons Row (visible when AWAITING_APPROVAL)
        if (isAwaiting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Reject Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceVariant)
                        .border(1.dp, DriftDanger.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .tactileClickable(pressedScale = 0.95f) { onReject?.invoke(tool) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = DriftDanger,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.tool_reject),
                            color = DriftDanger,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Approve Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accent)
                        .tactileClickable(pressedScale = 0.95f) { onApprove?.invoke(tool) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.tool_approve),
                            color = colors.onAccent,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Expanded Terminal: AnimatedVisibility with full arguments and command output
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 200)),
            exit = shrinkVertically(
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 150))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
            ) {
                val formattedInvocation = ToolFormatter.formatInvocation(tool)
                val fullArgsJson = ToolFormatter.formatFullArguments(tool.arguments, tool.name)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.bg)
                        .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                        .padding(8.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Column {
                                    if (formattedInvocation.isNotEmpty()) {
                                        Text(
                                            text = formattedInvocation,
                                            color = colors.accent,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    if (fullArgsJson != null) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = fullArgsJson,
                                            color = colors.textMuted,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }

                            val copyText = buildString {
                                if (formattedInvocation.isNotEmpty()) appendLine(formattedInvocation)
                                if (fullArgsJson != null) appendLine(fullArgsJson)
                                if (!tool.output.isNullOrEmpty()) {
                                    appendLine()
                                    append(tool.output)
                                }
                            }.trim()

                            if (copyText.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(colors.surfaceVariant)
                                        .border(1.dp, colors.border, RoundedCornerShape(4.dp))
                                        .tactileClickable(pressedScale = 0.95f) {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            clipboard.setPrimaryClip(ClipData.newPlainText("tool_output", copyText))
                                            Toast.makeText(context, context.getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = stringResource(R.string.copy),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }

                        if (!tool.output.isNullOrEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(colors.border)
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            SelectionContainer {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = tool.output,
                                        color = colors.textPrimary,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 14.5.sp
                                    )
                                }
                            }
                        } else if (tool.status == ToolStatus.RUNNING) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Выполняется...",
                                color = colors.textMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontStyle = FontStyle.Italic
                            )
                        } else if (tool.status == ToolStatus.AWAITING_APPROVAL) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.tool_awaiting_approval),
                                color = GeminiAmber,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontStyle = FontStyle.Italic
                            )
                        } else if (tool.status == ToolStatus.REJECTED) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.tool_rejected),
                                color = DriftDanger,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontStyle = FontStyle.Italic
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Consolidated tool executions card for LOW verbosity mode.
 * Collapses all tool executions in a turn into one minimal single-line card
 * with a concise 2-3 word explanation, count badge, and expand/collapse accordion.
 */
@Composable
fun StackedLowVerboseToolCard(
    tools: List<ToolCallInfo>,
    modifier: Modifier = Modifier,
    onApprove: ((ToolCallInfo) -> Unit)? = null,
    onReject: ((ToolCallInfo) -> Unit)? = null
) {
    if (tools.isEmpty()) return

    val colors = LocalAppColors.current
    val hasAwaiting = tools.any { it.status == ToolStatus.AWAITING_APPROVAL }
    val isRunning = tools.any { it.status == ToolStatus.RUNNING }
    val hasRejected = tools.any { it.status == ToolStatus.REJECTED }
    val hasError = tools.any { it.status == ToolStatus.ERROR }

    var isExpanded by rememberSaveable { mutableStateOf(hasAwaiting) }
    LaunchedEffect(hasAwaiting) {
        if (hasAwaiting) {
            isExpanded = true
        }
    }

    val rotationAngle by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "stackArrowRotation"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "stackPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "stackPulseAlpha"
    )

    val borderColor = when {
        hasAwaiting -> GeminiAmber.copy(alpha = pulseAlpha)
        hasRejected -> DriftDanger.copy(alpha = 0.65f)
        hasError -> DriftDanger.copy(alpha = 0.5f)
        else -> colors.border
    }
    val borderWidth = if (hasAwaiting) 1.5.dp else 1.dp

    val summaryTitle = ToolFormatter.synthesizeTurnSummary(tools)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
    ) {
        // Consolidated Header Row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .tactileClickable(pressedScale = 0.98f) { isExpanded = !isExpanded }
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Terminal,
                contentDescription = null,
                tint = if (hasAwaiting) GeminiAmber else colors.accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))

            Text(
                text = summaryTitle,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(6.dp))

            // Count badge
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceVariant)
                    .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 1.5.dp)
            ) {
                Text(
                    text = "${tools.size}",
                    color = colors.accent,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            when {
                hasAwaiting -> {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = stringResource(R.string.tool_awaiting_approval),
                        tint = GeminiAmber,
                        modifier = Modifier.size(15.dp)
                    )
                }
                isRunning -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.5.dp,
                        color = colors.accent
                    )
                }
                hasRejected -> {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = stringResource(R.string.tool_rejected),
                        tint = DriftDanger,
                        modifier = Modifier.size(14.dp)
                    )
                }
                hasError -> {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = DriftDanger,
                        modifier = Modifier.size(14.dp)
                    )
                }
                else -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(rotationAngle)
            )
        }

        // Expanded list of tools
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 200)),
            exit = shrinkVertically(
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 150))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tools.forEach { tool ->
                    ToolCard(
                        tool = tool,
                        onApprove = onApprove,
                        onReject = onReject
                    )
                }
            }
        }
    }
}

/**
 * Grouped tool executions renderer for MEDIUM verbosity mode (original CLI default).
 * Groups consecutive read/search tool steps into concise summaries while keeping standalone
 * commands (run_command) and approval requests visible.
 */
@Composable
fun GroupedMediumVerboseToolCards(
    tools: List<ToolCallInfo>,
    modifier: Modifier = Modifier,
    onApprove: ((ToolCallInfo) -> Unit)? = null,
    onReject: ((ToolCallInfo) -> Unit)? = null
) {
    if (tools.isEmpty()) return

    val chunks = remember(tools) {
        val list = mutableListOf<List<ToolCallInfo>>()
        var currentReadGroup = mutableListOf<ToolCallInfo>()

        fun flushReadGroup() {
            if (currentReadGroup.isNotEmpty()) {
                list.add(currentReadGroup.toList())
                currentReadGroup.clear()
            }
        }

        for (tool in tools) {
            val isReadSearch = tool.name.lowercase() in setOf(
                "read_file", "cat", "view_file", "find_by_name", "grep_search", "code_search", "file_search", "list_dir"
            ) && tool.status != ToolStatus.AWAITING_APPROVAL

            if (isReadSearch) {
                currentReadGroup.add(tool)
            } else {
                flushReadGroup()
                list.add(listOf(tool))
            }
        }
        flushReadGroup()
        list
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        chunks.forEach { group ->
            if (group.size > 1) {
                StackedLowVerboseToolCard(
                    tools = group,
                    onApprove = onApprove,
                    onReject = onReject
                )
            } else {
                ToolCard(
                    tool = group.first(),
                    onApprove = onApprove,
                    onReject = onReject
                )
            }
        }
    }
}
