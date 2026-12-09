package dev.borich.agydroid.daemon.customizations.prompt

import android.content.Context
import android.util.Log
import dev.borich.agydroid.daemon.customizations.DiscoveryCategory as SkillDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory as RuleDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.RuleCustomization
import dev.borich.agydroid.daemon.customizations.rules.RuleTrigger
import dev.borich.agydroid.daemon.customizations.skills.SkillCustomization
import java.io.File

/**
 * File system and bundle crawler for active rules and skills.
 * Follows the visitParentDirs algorithm and category hierarchy from CUSTOMIZATIONS_REVERSE.md.
 */
object CustomizationDiscovery {

    private const val TAG = "CustomizationDiscovery"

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
        category = RuleDiscoveryCategory.BUILTIN,
        priority = 1000
    )

    /**
     * Discovers all active rules:
     * 1. Built-in global rules (user_global).
     * 2. Workspace rules (GEMINI.md, AGENTS.md, .agents/rules, rules) via DefaultRuleRepository.
     * 3. Installed plugin rules and global config rules.
     * 4. Android specific paths and bundled asset rules.
     * 5. Filters active rules based on triggers (ALWAYS_ON, GLOB with activeFiles).
     */
    fun discoverRules(
        workspace: File?,
        context: Context? = null,
        activeFiles: List<String> = emptyList()
    ): List<RuleCustomization> {
        val rules = mutableListOf<RuleCustomization>()
        val seenPaths = mutableSetOf<String>()

        // 1. Builtin rule is always included first
        rules.add(DEFAULT_USER_GLOBAL_RULE)
        seenPaths.add("user_global")

        // 2. Discover workspace and global rules using DefaultRuleRepository
        val geminiHome = dev.borich.agydroid.daemon.customizations.skills.SkillScanner.resolveGeminiHome()
        val ruleRepo = dev.borich.agydroid.daemon.customizations.rules.DefaultRuleRepository(
            globalConfigDir = File(geminiHome, "config"),
            builtinRulesDir = File(geminiHome, "antigravity/builtin/rules"),
            additionalBuiltinRules = emptyList()
        )
        val repoRules = kotlinx.coroutines.runBlocking {
            if (workspace != null && workspace.exists()) {
                ruleRepo.discoverRules(cwd = workspace)
            } else {
                ruleRepo.discoverRules(cwd = geminiHome)
            }
        }
        for (rule in repoRules) {
            val canonical = try { File(rule.path).canonicalPath } catch (_: Exception) { rule.path }
            if (seenPaths.add(canonical)) {
                rules.add(rule)
            }
        }

        // 3. Android specific paths (/agents, sdcard, context.filesDir, GeminiRulesManager)
        val additionalDirs = listOfNotNull(
            File("/agents/.gemini/config/rules"),
            File("/agents/.gemini/rules"),
            File("/sdcard/.gemini/config/rules"),
            File("/sdcard/.gemini/rules"),
            context?.filesDir?.let { File(it, "config/rules") },
            context?.filesDir?.let { File(it, "rules") },
            File("/data/local/tmp/agy_home/.gemini/config/rules")
        )
        for (dir in additionalDirs) {
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }?.forEach { f ->
                    val canonical = try { f.canonicalPath } catch (_: Exception) { f.absolutePath }
                    if (seenPaths.add(canonical)) {
                        try {
                            val content = f.readText()
                            val rule = CustomizationParser.parseRule(
                                id = canonical,
                                path = canonical,
                                rawText = content,
                                category = RuleDiscoveryCategory.CONFIG,
                                defaultName = f.nameWithoutExtension,
                                priority = 3000
                            )
                            rules.add(rule)
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed reading rule file ${f.absolutePath}: ${e.message}")
                        }
                    }
                }
            }
        }

        // 4. Check global GEMINI.md in /agents/.gemini, app internal storage or /sdcard/.gemini/GEMINI.md or home
        val globalGeminiFiles = listOfNotNull(
            dev.borich.agydroid.settings.GeminiRulesManager.getGlobalFile(),
            File("/agents/.gemini/GEMINI.md"),
            context?.filesDir?.let { File(it, "GEMINI.md") },
            File("/data/data/dev.borich.agydroid/files/GEMINI.md"),
            File("/sdcard/.gemini/GEMINI.md")
        )
        for (gf in globalGeminiFiles) {
            if (gf.exists() && gf.isFile) {
                val canonical = try { gf.canonicalPath } catch (_: Exception) { gf.absolutePath }
                if (seenPaths.add(canonical)) {
                    try {
                        val content = gf.readText()
                        if (content.isNotBlank()) {
                            rules.add(
                                CustomizationParser.parseRule(
                                    id = canonical,
                                    path = canonical,
                                    rawText = content,
                                    category = RuleDiscoveryCategory.CONFIG,
                                    defaultName = "GEMINI.md",
                                    priority = 3500
                                )
                            )
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        // 5. Bundled asset rules (gemini/rules)
        if (context != null) {
            try {
                val assetList = context.assets.list("gemini/rules") ?: emptyArray()
                for (rf in assetList) {
                    val virtualPath = "assets://gemini/rules/$rf"
                    if (seenPaths.add(virtualPath)) {
                        try {
                            val text = context.assets.open("gemini/rules/$rf").bufferedReader().use { it.readText() }
                            if (text.isNotBlank()) {
                                rules.add(
                                    CustomizationParser.parseRule(
                                        id = virtualPath,
                                        path = virtualPath,
                                        rawText = text,
                                        category = RuleDiscoveryCategory.BUILTIN,
                                        defaultName = rf.removeSuffix(".md"),
                                        priority = 1000
                                    )
                                )
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }

        // 6. Filter active rules based on trigger criteria
        val activeRules = rules.filter { rule ->
            when (rule.trigger) {
                RuleTrigger.ALWAYS_ON -> true
                RuleTrigger.GLOB -> {
                    if (rule.globs.isEmpty() || activeFiles.isEmpty()) {
                        false
                    } else {
                        activeFiles.any { activeFile ->
                            dev.borich.agydroid.daemon.customizations.rules.GlobMatcher.matchesAny(activeFile, rule.globs)
                        }
                    }
                }
                RuleTrigger.MODEL_DECISION -> false
                RuleTrigger.MANUAL -> false
            }
        }

        return activeRules.sortedWith(
            compareByDescending<RuleCustomization> { it.priority }
                .thenBy { it.category.priorityRank }
                .thenBy { it.name }
        )
    }

    /**
     * Discovers all available skills:
     * 1. Workspace, global, plugin, and builtin skills via SkillRepository (including skills.json state).
     * 2. Bundled asset skills (gemini/skills/<name>/SKILL.md).
     */
    fun discoverSkills(workspace: File?, context: Context? = null): List<SkillCustomization> {
        val seenNames = mutableSetOf<String>()
        val result = mutableListOf<SkillCustomization>()

        // 1. Discover skills via SkillRepository (handles workspace, config, plugins, builtin, and skills.json)
        val skillRepo = dev.borich.agydroid.daemon.customizations.skills.SkillRepository()
        val repoSkills = skillRepo.discoverSkills(workspace)
        for (s in repoSkills) {
            if (seenNames.add(s.name)) {
                result.add(s)
            }
        }

        // 2. Discover bundled asset skills in Android context
        if (context != null) {
            try {
                val assetDirs = context.assets.list("gemini/skills") ?: emptyArray()
                for (sd in assetDirs) {
                    if (seenNames.contains(sd)) continue
                    val subFiles = context.assets.list("gemini/skills/$sd") ?: emptyArray()
                    if (subFiles.contains("SKILL.md")) {
                        val virtualPath = "assets://gemini/skills/$sd/SKILL.md"
                        try {
                            val content = context.assets.open("gemini/skills/$sd/SKILL.md").bufferedReader().use { it.readText() }
                            val skill = CustomizationParser.parseSkill(
                                name = sd,
                                path = virtualPath,
                                rawText = content,
                                category = dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory.BUILTIN
                            )
                            if (seenNames.add(skill.name)) {
                                result.add(skill)
                            }
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }

        return result
    }
}
