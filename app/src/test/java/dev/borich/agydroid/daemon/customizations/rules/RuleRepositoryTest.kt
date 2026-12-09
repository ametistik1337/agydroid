package dev.borich.agydroid.daemon.customizations.rules

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RuleRepositoryTest {

    private lateinit var tempRoot: File
    private lateinit var workspaceDir: File
    private lateinit var parentDir: File
    private lateinit var globalConfigDir: File
    private lateinit var builtinRulesDir: File

    @Before
    fun setUp() {
        VcsRootCache.clear()
        tempRoot = Files.createTempDirectory("rule_repo_test").toFile()

        parentDir = File(tempRoot, "repo").apply { mkdirs() }
        File(parentDir, ".git").mkdirs()
        workspaceDir = File(parentDir, "app").apply { mkdirs() }

        globalConfigDir = File(tempRoot, "config").apply { mkdirs() }
        builtinRulesDir = File(tempRoot, "builtin_rules").apply { mkdirs() }
    }

    @Test
    fun testDiscoverRules_priorityAndDeduplication() = runBlocking {
        // 1. CWD rule: GEMINI.md in workspaceDir (CWD, distance 0 -> priority 10000)
        val cwdGemini = File(workspaceDir, "GEMINI.md").apply {
            writeText("# CWD GEMINI\nWorkspace rules at root.")
        }

        // 2. Parent rule: AGENTS.md in parentDir (Parent, distance 1 -> priority 9990)
        val parentAgents = File(parentDir, "AGENTS.md").apply {
            writeText("# Parent AGENTS\nRepository wide agents rules.")
        }

        // 3. Service directory rule: .agents/rules/coding.md in workspaceDir (distance 0 -> priority 10000)
        val workspaceAgentsRules = File(workspaceDir, ".agents/rules").apply { mkdirs() }
        val codingRule = File(workspaceAgentsRules, "coding.md").apply {
            writeText("""
                ---
                trigger: always_on
                description: Strict coding guidelines
                ---
                Coding standard.
            """.trimIndent())
        }

        // 4. Installed plugin rule: in config/plugins/my-plugin/rules/plugin-rule.md (priority 5000)
        val pluginRulesDir = File(globalConfigDir, "plugins/my-plugin/rules").apply { mkdirs() }
        val pluginRule = File(pluginRulesDir, "plugin-rule.md").apply {
            writeText("""
                ---
                trigger: always_on
                description: Plugin rule description
                ---
                Plugin content.
            """.trimIndent())
        }

        // 5. Global config rule: in config/rules/global-rule.md (priority 3000)
        val configRulesDir = File(globalConfigDir, "rules").apply { mkdirs() }
        val globalRule = File(configRulesDir, "global-rule.md").apply {
            writeText("""
                ---
                trigger: always_on
                description: User global rule
                ---
                Global content.
            """.trimIndent())
        }

        // 6. Builtin rule: in builtin_rules/builtin.md (priority 1000)
        val builtinRule = File(builtinRulesDir, "builtin.md").apply {
            writeText("""
                ---
                trigger: always_on
                description: Builtin base rule
                ---
                Builtin content.
            """.trimIndent())
        }

        val repository = DefaultRuleRepository(
            globalConfigDir = globalConfigDir,
            builtinRulesDir = builtinRulesDir,
            additionalBuiltinRules = emptyList()
        )

        val rules = repository.discoverRules(cwd = workspaceDir, gitRoot = parentDir)

        // Verify all 6 rules were discovered
        assertEquals(6, rules.size)

        // Verify strict priority sorting: CWD (10000) > Parent (9990) > Installed (5000) > Config (3000) > Builtin (1000)
        val priorities = rules.map { it.priority }
        assertTrue(priorities[0] == 10000)
        assertTrue(priorities[1] == 10000)
        assertEquals(9990, priorities[2])
        assertEquals(5000, priorities[3])
        assertEquals(3000, priorities[4])
        assertEquals(1000, priorities[5])

        assertEquals(DiscoveryCategory.WORKSPACE, rules[0].category)
        assertEquals(DiscoveryCategory.WORKSPACE, rules[1].category)
        assertEquals(DiscoveryCategory.WORKSPACE, rules[2].category)
        assertEquals(DiscoveryCategory.INSTALLED, rules[3].category)
        assertEquals(DiscoveryCategory.CONFIG, rules[4].category)
        assertEquals(DiscoveryCategory.BUILTIN, rules[5].category)

        // Verify deduplication: discovering again yields identical count
        val rulesSecondPass = repository.discoverRules(cwd = workspaceDir, gitRoot = parentDir)
        assertEquals(6, rulesSecondPass.size)
    }

    @Test
    fun testFilterActiveRules_globActivation() {
        val alwaysOnRule = RuleCustomization(
            id = "always",
            path = "/path/always.md",
            name = "always",
            trigger = RuleTrigger.ALWAYS_ON,
            content = "Always on content",
            category = DiscoveryCategory.WORKSPACE
        )

        val globRuleKt = RuleCustomization(
            id = "kt_rule",
            path = "/path/kt.md",
            name = "kt",
            trigger = RuleTrigger.GLOB,
            globs = listOf("**/*.kt"),
            description = "Kotlin rules",
            content = "Kotlin content",
            category = DiscoveryCategory.WORKSPACE
        )

        val globRulePy = RuleCustomization(
            id = "py_rule",
            path = "/path/py.md",
            name = "py",
            trigger = RuleTrigger.GLOB,
            globs = listOf("**/*.py"),
            description = "Python rules",
            content = "Python content",
            category = DiscoveryCategory.WORKSPACE
        )

        val modelDecisionRule = RuleCustomization(
            id = "model_rule",
            path = "/path/model.md",
            name = "model",
            trigger = RuleTrigger.MODEL_DECISION,
            description = "Opt in",
            content = "Model decision content",
            category = DiscoveryCategory.WORKSPACE
        )

        val allRules = listOf(alwaysOnRule, globRuleKt, globRulePy, modelDecisionRule)
        val repository = DefaultRuleRepository(globalConfigDir = globalConfigDir)

        // 1. With active file matching Kotlin: alwaysOn and globRuleKt should be active
        val activeForKt = repository.filterActiveRules(
            rules = allRules,
            activeFiles = listOf("app/src/main/App.kt")
        )
        assertEquals(2, activeForKt.size)
        assertTrue(activeForKt.contains(alwaysOnRule))
        assertTrue(activeForKt.contains(globRuleKt))
        assertFalse(activeForKt.contains(globRulePy))

        // 2. With no active files: only alwaysOn should be active
        val activeNone = repository.filterActiveRules(rules = allRules, activeFiles = emptyList())
        assertEquals(1, activeNone.size)
        assertEquals(alwaysOnRule, activeNone[0])

        // 3. With includeModelDecision = true: alwaysOn and modelDecisionRule active
        val activeWithModel = repository.filterActiveRules(
            rules = allRules,
            activeFiles = emptyList(),
            includeModelDecision = true
        )
        assertEquals(2, activeWithModel.size)
        assertTrue(activeWithModel.contains(alwaysOnRule))
        assertTrue(activeWithModel.contains(modelDecisionRule))
    }

    @Test
    fun testBuildUserRulesSection_formattingAndDemotion() {
        val rule1 = RuleCustomization(
            id = "rule_one",
            path = "/repo/rule1.md",
            name = "rule1",
            trigger = RuleTrigger.ALWAYS_ON,
            content = "First rule body.",
            category = DiscoveryCategory.WORKSPACE
        )

        val rule2 = RuleCustomization(
            id = "rule_two",
            path = "/repo/rule2.md",
            name = "rule2",
            trigger = RuleTrigger.ALWAYS_ON,
            description = "Second rule description",
            content = "Second rule body.",
            category = DiscoveryCategory.WORKSPACE
        )

        val builtinRule = RuleCustomization(
            id = "builtin_rule",
            path = "/builtin/base.md",
            name = "builtin",
            trigger = RuleTrigger.ALWAYS_ON,
            description = "Builtin rules",
            content = "Builtin content.",
            category = DiscoveryCategory.BUILTIN
        )

        val repository = DefaultRuleRepository(globalConfigDir = globalConfigDir)

        // 1. Without token limit: all rules rendered inline with <RULE[%s]> tags
        val promptFull = repository.buildUserRulesSection(listOf(rule1, rule2, builtinRule))
        assertTrue(promptFull.startsWith("<user_rules>\n"))
        assertTrue(promptFull.contains("<RULE[rule_one]>\nFirst rule body.\n</RULE[rule_one]>"))
        assertTrue(promptFull.contains("<RULE[rule_two]>\nSecond rule body.\n</RULE[rule_two]>"))
        assertTrue(promptFull.contains("<RULE[builtin_rule]>\nBuiltin content.\n</RULE[builtin_rule]>"))
        assertTrue(promptFull.endsWith("</user_rules>"))

        // 2. With strict token budget: non-builtin rules should demote to path pointers
        // Budget just enough for header and builtin rule
        val promptDemoted = repository.buildUserRulesSection(
            rules = listOf(rule1, rule2, builtinRule),
            tokenBudget = 60
        )

        assertTrue(promptDemoted.contains("exceeded the rules token budget and were excluded from inline injection"))
        assertTrue(promptDemoted.contains("- /repo/rule2.md: Second rule description"))
        assertTrue(promptDemoted.contains("- /repo/rule1.md: rule1"))
        // Builtin rule is exempt and must remain inline
        assertTrue(promptDemoted.contains("<RULE[builtin_rule]>"))
    }

    @Test
    fun testDiscoverRules_defaultIncludesUserGlobalRule() = runBlocking {
        val repository = DefaultRuleRepository(
            globalConfigDir = globalConfigDir,
            builtinRulesDir = null
        )
        val rules = repository.discoverRules(cwd = workspaceDir, gitRoot = parentDir)
        assertTrue(rules.any { it.id == "user_global" && it.category == DiscoveryCategory.BUILTIN })
    }

    @Test
    fun testDiscoverRules_serviceDirFallbackAndNestedFiles() = runBlocking {
        val testRepo = File(tempRoot, "fallback_repo").apply { mkdirs() }
        File(testRepo, ".git").mkdirs()

        // .agents exists but has NO rules/ directory (e.g. only skills or empty)
        File(testRepo, ".agents").mkdirs()

        // .agent/rules/coding/style.md exists (nested)
        val agentRulesCoding = File(testRepo, ".agent/rules/coding").apply { mkdirs() }
        val styleFile = File(agentRulesCoding, "style.md").apply {
            writeText("# Nested Coding Style Rule")
        }

        val repository = DefaultRuleRepository(
            globalConfigDir = File(tempRoot, "empty_cfg").apply { mkdirs() },
            builtinRulesDir = null,
            additionalBuiltinRules = emptyList()
        )

        val rules = repository.discoverRules(cwd = testRepo, gitRoot = testRepo)
        assertEquals(1, rules.size)
        assertEquals("style.md", rules[0].name)
        assertEquals(styleFile.canonicalFile.absolutePath, rules[0].path)
        assertEquals("# Nested Coding Style Rule", rules[0].content)
    }

    @Test
    fun testDiscoveryCategory_priorityRankMatchesSortOrder() {
        // Strict priority: WORKSPACE (1) > INSTALLED (2) > CONFIG (3) > BUILTIN (4)
        assertTrue(DiscoveryCategory.WORKSPACE.priorityRank < DiscoveryCategory.INSTALLED.priorityRank)
        assertTrue(DiscoveryCategory.INSTALLED.priorityRank < DiscoveryCategory.CONFIG.priorityRank)
        assertTrue(DiscoveryCategory.CONFIG.priorityRank < DiscoveryCategory.BUILTIN.priorityRank)
    }
}
