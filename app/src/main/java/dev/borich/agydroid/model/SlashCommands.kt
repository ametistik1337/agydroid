package dev.borich.agydroid.model

data class SlashCommand(
    val command: String,
    val description: String,
    val isInstant: Boolean,
    val syntaxHint: String? = null,
    val aliases: List<String> = emptyList()
) {
    val displayName: String
        get() = command
}

interface SlashCommandHandler {
    fun onSlashCommandSelected(command: SlashCommand, currentInput: String): String?
}

object SlashCommands {
    // 1. Quota & Context
    val USAGE = SlashCommand(
        command = "/usage",
        description = "Телеметрия токенов, квоты 4 бакетов и контекст 1M",
        isInstant = true,
        aliases = listOf("/quota")
    )
    val CONTEXT = SlashCommand(
        command = "/context",
        description = "Визуализация заполнения контекстного окна токенов",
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
        isInstant = true,
        aliases = listOf("/new")
    )

    // 2. Execution Modes & Planning
    val PLAN = SlashCommand(
        command = "/plan",
        description = "Включить режим планирования (только чтение)",
        isInstant = true
    )
    val MODE = SlashCommand(
        command = "/mode",
        description = "Переключить режим исполнения агента (auto, plan, accept-edits)",
        isInstant = false,
        syntaxHint = "<auto|plan|accept-edits>"
    )
    val GOAL = SlashCommand(
        command = "/goal",
        description = "Запустить автономное выполнение цели до завершения",
        isInstant = false,
        syntaxHint = "<objective>"
    )
    val SCHEDULE = SlashCommand(
        command = "/schedule",
        description = "Запустить инструкцию по расписанию или по таймеру",
        isInstant = false,
        syntaxHint = "<prompt>"
    )
    val BROWSER = SlashCommand(
        command = "/browser",
        description = "Запустить браузерного агента для веб-задач",
        isInstant = false,
        syntaxHint = "<task>"
    )
    val GRILL_ME = SlashCommand(
        command = "/grill-me",
        description = "Интервью для согласования архитектурных решений",
        isInstant = false,
        syntaxHint = "<topic>"
    )
    val TEAMWORK = SlashCommand(
        command = "/teamwork",
        description = "Запустить команду автономных агентов для крупного проекта",
        isInstant = false,
        syntaxHint = "<task>",
        aliases = listOf("/teamwork-preview")
    )
    val LEARN = SlashCommand(
        command = "/learn",
        description = "Зафиксировать успешные решения в постоянные правила и навыки",
        isInstant = false,
        syntaxHint = "<lesson>"
    )
    val BOOST = SlashCommand(
        command = "/boost",
        description = "Запустить мультиагентный оркестратор глубокого анализа Boost",
        isInstant = false,
        syntaxHint = "<task>"
    )

    // 3. Model & Reasoning
    val MODEL = SlashCommand(
        command = "/model",
        description = "Сменить модель или выполнить разовый запрос другой моделью",
        isInstant = false,
        syntaxHint = "<name> [prompt]"
    )
    val MODELS = SlashCommand(
        command = "/models",
        description = "Список доступных моделей ИИ и их статусы",
        isInstant = true
    )
    val EFFORT = SlashCommand(
        command = "/effort",
        description = "Установить глубину рассуждений (low, medium, high)",
        isInstant = false,
        syntaxHint = "<low|medium|high>"
    )

    // 4. Configuration & Tools
    val CONFIG = SlashCommand(
        command = "/config",
        description = "Открыть панель настроек приложения",
        isInstant = true,
        aliases = listOf("/settings")
    )
    val GEMINI = SlashCommand(
        command = "/gemini",
        description = "Редактор системных инструкций и правил GEMINI.md",
        isInstant = true,
        aliases = listOf("/instructions", "/rules")
    )
    val MCP = SlashCommand(
        command = "/mcp",
        description = "Управление серверами MCP (Model Context Protocol)",
        isInstant = true
    )
    val PLUGIN = SlashCommand(
        command = "/plugin",
        description = "Управление плагинами (поиск, установка, включение)",
        isInstant = false,
        syntaxHint = "<list|install|enable|disable>",
        aliases = listOf("/plugins")
    )
    val SKILLS = SlashCommand(
        command = "/skills",
        description = "Список доступных навыков и скиллов",
        isInstant = true,
        aliases = listOf("/skill", "/marketplace", "/shop")
    )
    val TASKS = SlashCommand(
        command = "/tasks",
        description = "Просмотр запущенных фоновых задач и процессов",
        isInstant = true
    )
    val PERMISSIONS = SlashCommand(
        command = "/permissions",
        description = "Управление разрешениями для системных инструментов",
        isInstant = true
    )

    // 5. Workspace & Code
    val ARTIFACT = SlashCommand(
        command = "/artifact",
        description = "Просмотр и проверка созданных артефактов",
        isInstant = true
    )
    val DIFF = SlashCommand(
        command = "/diff",
        description = "Просмотр незакоммиченных изменений и пошаговых дифов",
        isInstant = true
    )
    val REWIND = SlashCommand(
        command = "/rewind",
        description = "Откатить диалог к предыдущему ходу",
        isInstant = true,
        aliases = listOf("/undo")
    )
    val FORK = SlashCommand(
        command = "/fork",
        description = "Создать ответвление (ветку) текущего диалога",
        isInstant = false,
        syntaxHint = "[title]",
        aliases = listOf("/branch")
    )
    val RESUME = SlashCommand(
        command = "/resume",
        description = "Выбрать и продолжить сохраненный диалог",
        isInstant = true,
        aliases = listOf("/switch")
    )
    val RENAME = SlashCommand(
        command = "/rename",
        description = "Переименовать текущий диалог",
        isInstant = false,
        syntaxHint = "<new_name>"
    )
    val OPEN = SlashCommand(
        command = "/open",
        description = "Открыть файл или показать список файлов",
        isInstant = false,
        syntaxHint = "<path>"
    )
    val ADD_DIR = SlashCommand(
        command = "/add-dir",
        description = "Добавить директорию в рабочую область проекта",
        isInstant = false,
        syntaxHint = "<path>"
    )
    val CODESEARCH = SlashCommand(
        command = "/codesearch",
        description = "Поиск по коду в рабочей области проекта",
        isInstant = false,
        syntaxHint = "<query>",
        aliases = listOf("/cs")
    )

    // 6. Utility & System
    val BTW = SlashCommand(
        command = "/btw",
        description = "Задать фоновый вопрос без прерывания основной задачи",
        isInstant = false,
        syntaxHint = "<question>"
    )
    val STATUSLINE = SlashCommand(
        command = "/statusline",
        description = "Переключить отображение строки статуса телеметрии",
        isInstant = true
    )
    val REMOTE_CONTROL = SlashCommand(
        command = "/remote-control",
        description = "Управление демоном удаленного подключения (on|off)",
        isInstant = false,
        syntaxHint = "<on|off|status>"
    )
    val VOICE = SlashCommand(
        command = "/voice",
        description = "Голосовой ввод запроса через микрофон",
        isInstant = true,
        aliases = listOf("/record")
    )
    val FEEDBACK = SlashCommand(
        command = "/feedback",
        description = "Отправить отзыв и диагностику качества агента",
        isInstant = false,
        syntaxHint = "<feedback>"
    )
    val CHANGELOG = SlashCommand(
        command = "/changelog",
        description = "Показать историю версий и список изменений",
        isInstant = true
    )
    val KEYBINDINGS = SlashCommand(
        command = "/keybindings",
        description = "Настройка горячих клавиш и сочетаний",
        isInstant = true
    )
    val AGENTS = SlashCommand(
        command = "/agents",
        description = "Список доступных специализированных агентов",
        isInstant = true
    )
    val ACCESSIBILITY = SlashCommand(
        command = "/accessibility",
        description = "Аудит доступности UI по стандарту WCAG 2.2 Level AA",
        isInstant = false,
        syntaxHint = "[screen]"
    )
    val LOGOUT = SlashCommand(
        command = "/logout",
        description = "Выйти из активного Google-аккаунта",
        isInstant = true
    )
    val EXIT = SlashCommand(
        command = "/exit",
        description = "Завершить сессию приложения",
        isInstant = true,
        aliases = listOf("/quit")
    )
    val HELP = SlashCommand(
        command = "/help",
        description = "Справка по всем доступным слеш-командам",
        isInstant = true
    )

    val ALL: List<SlashCommand> = listOf(
        USAGE, CONTEXT, COMPACT, CLEAR,
        PLAN, MODE, GOAL, SCHEDULE, BROWSER, GRILL_ME, TEAMWORK, LEARN, BOOST,
        MODEL, MODELS, EFFORT,
        CONFIG, GEMINI, MCP, PLUGIN, SKILLS, TASKS, PERMISSIONS,
        ARTIFACT, DIFF, REWIND, FORK, RESUME, RENAME, OPEN, ADD_DIR, CODESEARCH,
        BTW, STATUSLINE, REMOTE_CONTROL, VOICE, FEEDBACK, CHANGELOG, KEYBINDINGS,
        AGENTS, ACCESSIBILITY, LOGOUT, EXIT, HELP
    )

    fun filter(query: String): List<SlashCommand> {
        val clean = query.trim().lowercase()
        if (clean.isEmpty() || clean == "/") return ALL
        val term = if (clean.startsWith("/")) clean else "/$clean"
        return ALL.filter { cmd ->
            cmd.command.startsWith(term, ignoreCase = true) ||
            cmd.aliases.any { it.startsWith(term, ignoreCase = true) }
        }
    }

    fun find(commandStr: String): SlashCommand? {
        val clean = commandStr.trim().lowercase()
        val normalized = if (clean.startsWith("/")) clean else "/$clean"
        return ALL.firstOrNull { cmd ->
            cmd.command.equals(normalized, ignoreCase = true) ||
            cmd.aliases.any { it.equals(normalized, ignoreCase = true) }
        }
    }
}
