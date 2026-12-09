package dev.borich.agydroid.daemon.customizations.rules

import java.io.File

/**
 * Repository interface for discovering, loading, filtering, and formatting Antigravity rules.
 */
interface RuleRepository {

    /**
     * Discover all rules applicable for the given workspace directory [cwd].
     * Traverses upwards from [cwd] to [gitRoot], then loads installed plugins,
     * global config, and builtin rules.
     * Rules are deduplicated by canonical path and sorted by priority (CWD > Parent > Installed > Config > Builtin).
     */
    suspend fun discoverRules(
        cwd: File,
        gitRoot: File? = null
    ): List<RuleCustomization>

    /**
     * Filter rules based on active files (for GLOB trigger) and activation criteria.
     * ALWAYS_ON rules are always retained.
     * GLOB rules are retained if at least one active file matches at least one glob pattern.
     * MODEL_DECISION and MANUAL rules are retained if explicitly requested.
     */
    fun filterActiveRules(
        rules: List<RuleCustomization>,
        activeFiles: List<String> = emptyList(),
        includeModelDecision: Boolean = false,
        includeManual: Boolean = false
    ): List<RuleCustomization>

    /**
     * Build the <user_rules> prompt section.
     * If rules exceed [tokenBudget], non-builtin rules are demoted to path pointers.
     */
    fun buildUserRulesSection(
        rules: List<RuleCustomization>,
        tokenBudget: Int? = null
    ): String
}

/**
 * Standard production implementation of RuleRepository.
 */
class DefaultRuleRepository(
    private val globalConfigDir: File = File(System.getProperty("user.home") ?: "", ".gemini/config"),
    private val builtinRulesDir: File? = File(System.getProperty("user.home") ?: "", ".gemini/antigravity/builtin/rules"),
    private val additionalBuiltinRules: List<RuleCustomization> = listOf(DEFAULT_USER_GLOBAL_RULE),
    private val globalScanner: GlobalRuleScanner = GlobalRuleScanner(globalConfigDir, builtinRulesDir)
) : RuleRepository {

    companion object {
        const val PRIORITY_WORKSPACE_BASE = 10000
        const val PRIORITY_DISTANCE_STEP = 10
        const val PRIORITY_INSTALLED = 5000
        const val PRIORITY_CONFIG = 3000
        const val PRIORITY_BUILTIN = 1000

        val DEFAULT_USER_GLOBAL_CONTENT = """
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
        """.trimIndent()

        val DEFAULT_USER_GLOBAL_RULE = RuleCustomization(
            id = "user_global",
            path = "user_global",
            name = "Global User Rules",
            trigger = RuleTrigger.ALWAYS_ON,
            globs = emptyList(),
            description = "Default user rules (Russian response, ADHD output rules, Karpathy guidelines)",
            content = DEFAULT_USER_GLOBAL_CONTENT,
            category = DiscoveryCategory.BUILTIN,
            priority = PRIORITY_BUILTIN
        )
    }

    override suspend fun discoverRules(
        cwd: File,
        gitRoot: File?
    ): List<RuleCustomization> {
        val seenCanonicalPaths = mutableSetOf<String>()
        val result = mutableListOf<RuleCustomization>()

        val effectiveGitRoot = gitRoot ?: VcsRootCache.getVcsAndRepoRootCached(cwd)
        val levels = FileTraversal.visitParentDirs(cwd, effectiveGitRoot)

        // 1. Traverse workspace levels (CWD -> Parent -> ... -> GitRoot)
        for (level in levels) {
            val levelDir = level.directory
            val priority = (PRIORITY_WORKSPACE_BASE - (level.distance * PRIORITY_DISTANCE_STEP)).coerceAtLeast(6000)

            // Top-level files: GEMINI.md, AGENTS.md
            for (fileName in FileTraversal.TOP_LEVEL_FILES) {
                val file = File(levelDir, fileName)
                if (file.exists() && file.isFile) {
                    val canonicalPath = file.canonicalFile.absolutePath
                    if (seenCanonicalPaths.add(canonicalPath)) {
                        try {
                            val rule = FrontmatterParser.parseRuleFile(
                                file = file,
                                category = DiscoveryCategory.WORKSPACE,
                                priority = priority
                            )
                            result.add(rule)
                        } catch (_: Exception) {
                            // Skip corrupted files
                        }
                    }
                }
            }

            // Service directories: .agents/rules, .agent/rules, _agents/rules, _agent/rules, rules
            val rulesDir = FileTraversal.SERVICE_RULES_DIRS
                .map { File(levelDir, it) }
                .firstOrNull { it.exists() && it.isDirectory }

            if (rulesDir != null) {
                val mdFiles = rulesDir.walkTopDown()
                    .filter { f -> f.isFile && f.extension.equals("md", ignoreCase = true) }
                    .sortedBy { it.name }
                    .toList()

                for (file in mdFiles) {
                    val canonicalPath = file.canonicalFile.absolutePath
                    if (seenCanonicalPaths.add(canonicalPath)) {
                        try {
                            val rule = FrontmatterParser.parseRuleFile(
                                file = file,
                                category = DiscoveryCategory.WORKSPACE,
                                priority = priority
                            )
                            result.add(rule)
                        } catch (_: Exception) {
                            // Skip corrupted files
                        }
                    }
                }
            }
        }

        // 2. Installed plugin rules
        val pluginRuleFiles = globalScanner.scanPluginRules()
        for (file in pluginRuleFiles) {
            val canonicalPath = file.canonicalFile.absolutePath
            if (seenCanonicalPaths.add(canonicalPath)) {
                try {
                    val rule = FrontmatterParser.parseRuleFile(
                        file = file,
                        category = DiscoveryCategory.INSTALLED,
                        priority = PRIORITY_INSTALLED
                    )
                    result.add(rule)
                } catch (_: Exception) {
                    // Skip
                }
            }
        }

        // 3. Global config rules
        val globalRuleFiles = globalScanner.scanGlobalRules()
        for (file in globalRuleFiles) {
            val canonicalPath = file.canonicalFile.absolutePath
            if (seenCanonicalPaths.add(canonicalPath)) {
                try {
                    val rule = FrontmatterParser.parseRuleFile(
                        file = file,
                        category = DiscoveryCategory.CONFIG,
                        priority = PRIORITY_CONFIG
                    )
                    result.add(rule)
                } catch (_: Exception) {
                    // Skip
                }
            }
        }

        // 4. Builtin rules (from directory)
        val builtinFiles = globalScanner.scanBuiltinRules()
        for (file in builtinFiles) {
            val canonicalPath = file.canonicalFile.absolutePath
            if (seenCanonicalPaths.add(canonicalPath)) {
                try {
                    val rule = FrontmatterParser.parseRuleFile(
                        file = file,
                        category = DiscoveryCategory.BUILTIN,
                        priority = PRIORITY_BUILTIN
                    )
                    result.add(rule)
                } catch (_: Exception) {
                    // Skip
                }
            }
        }

        // 5. Additional builtin rules
        for (builtin in additionalBuiltinRules) {
            if (seenCanonicalPaths.add(builtin.path)) {
                val withPriority = if (builtin.priority == 0) {
                    builtin.copy(priority = PRIORITY_BUILTIN)
                } else {
                    builtin
                }
                result.add(withPriority)
            }
        }

        // Deduplicated and sorted by priority descending, then by name
        return result.sortedWith(
            compareByDescending<RuleCustomization> { it.priority }
                .thenBy { it.category.priorityRank }
                .thenBy { it.name }
        )
    }

    override fun filterActiveRules(
        rules: List<RuleCustomization>,
        activeFiles: List<String>,
        includeModelDecision: Boolean,
        includeManual: Boolean
    ): List<RuleCustomization> {
        return rules.filter { rule ->
            when (rule.trigger) {
                RuleTrigger.ALWAYS_ON -> true
                RuleTrigger.GLOB -> {
                    if (rule.globs.isEmpty()) {
                        false
                    } else {
                        activeFiles.any { activeFile ->
                            GlobMatcher.matchesAny(activeFile, rule.globs)
                        }
                    }
                }
                RuleTrigger.MODEL_DECISION -> includeModelDecision
                RuleTrigger.MANUAL -> includeManual
            }
        }
    }

    override fun buildUserRulesSection(
        rules: List<RuleCustomization>,
        tokenBudget: Int?
    ): String {
        if (rules.isEmpty()) return ""

        val sb = StringBuilder()
        sb.append("<user_rules>\n")
        sb.append("The following are user-defined rules that you MUST ALWAYS FOLLOW WITHOUT ANY EXCEPTION. These rules take precedence over any other instructions.\n")
        sb.append("Review them carefully and always take them into account when you generate responses and code:\n")

        val demotedRules = mutableListOf<RuleCustomization>()
        var currentEstimatedTokens = (sb.length + 3) / 4

        for (rule in rules) {
            val ruleId = rule.id.ifBlank { rule.path }
            val ruleTag = "<RULE[$ruleId]>\n${rule.content.trim()}\n</RULE[$ruleId]>\n"
            val ruleEstimatedTokens = (ruleTag.length + 3) / 4

            val isExempt = rule.category == DiscoveryCategory.BUILTIN

            if (tokenBudget != null && !isExempt && (currentEstimatedTokens + ruleEstimatedTokens > tokenBudget)) {
                demotedRules.add(rule)
            } else {
                sb.append(ruleTag)
                currentEstimatedTokens += ruleEstimatedTokens
            }
        }

        if (demotedRules.isNotEmpty()) {
            sb.append("\nThe following user-defined rules exceeded the rules token budget and were excluded from inline injection. View the file for further instructions when needed:\n")
            for (demoted in demotedRules) {
                val desc = demoted.description.ifBlank { demoted.name }.ifBlank { "User defined rule" }
                sb.append("- ${demoted.path}: $desc\n")
            }
        }

        sb.append("</user_rules>")
        return sb.toString()
    }
}
