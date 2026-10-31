package dev.borich.agydroid.contract

/**
 * Interface contract for Slash Commands subsystem (PROJECT.md § Interface Contracts).
 */
data class SlashCommand(
    val command: String,
    val description: String,
    val isInstant: Boolean,
    val syntaxHint: String? = null
)

interface SlashCommandHandler {
    fun onSlashCommandSelected(command: SlashCommand, currentInput: String)
}

data class UsageTelemetry(
    val activeAccount: String,
    val promptTokens: Long,
    val candidateTokens: Long,
    val totalTokens: Long,
    val maxTokens: Long = 1_048_576L,
    val turnCount: Int,
    val geminiQuota: String,
    val nonGeminiQuota: String
) {
    val contextUtilizationRatio: Float
        get() = (totalTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
}

class SlashCommandRegistry {
    companion object {
        val USAGE = SlashCommand(
            command = "/usage",
            description = "Показать телеметрию токенов и квоты",
            isInstant = true
        )
        val COMPACT = SlashCommand(
            command = "/compact",
            description = "Сжать контекст диалога",
            isInstant = true
        )
        val CLEAR = SlashCommand(
            command = "/clear",
            description = "Очистить историю сообщений",
            isInstant = true
        )
        val PLAN = SlashCommand(
            command = "/plan",
            description = "Переключить в режим планирования",
            isInstant = true
        )
        val GOAL = SlashCommand(
            command = "/goal",
            description = "Задать цель для автономного выполнения",
            isInstant = false,
            syntaxHint = "<objective>"
        )

        val ALL_COMMANDS = listOf(USAGE, COMPACT, CLEAR, PLAN, GOAL)
    }

    fun match(input: String): List<SlashCommand> {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/")) return emptyList()
        val query = trimmed.removePrefix("/").lowercase()
        if (query.isEmpty()) return ALL_COMMANDS
        return ALL_COMMANDS.filter {
            it.command.removePrefix("/").lowercase().startsWith(query)
        }
    }

    fun find(commandName: String): SlashCommand? {
        val normalized = if (commandName.startsWith("/")) commandName.lowercase() else "/${commandName.lowercase()}"
        return ALL_COMMANDS.firstOrNull { it.command.equals(normalized, ignoreCase = true) }
    }
}
