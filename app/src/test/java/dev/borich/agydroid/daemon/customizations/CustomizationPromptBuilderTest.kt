package dev.borich.agydroid.daemon.customizations

import dev.borich.agydroid.daemon.NativeAgentEngine
import dev.borich.agydroid.daemon.customizations.prompt.CustomizationParser
import dev.borich.agydroid.daemon.customizations.prompt.CustomizationPromptBuilder
import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory as RuleDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.RuleCustomization
import dev.borich.agydroid.daemon.customizations.rules.RuleTrigger
import dev.borich.agydroid.daemon.customizations.skills.SkillCustomization
import dev.borich.agydroid.daemon.customizations.DiscoveryCategory as SkillDiscoveryCategory
import dev.borich.agydroid.model.ExecutionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomizationPromptBuilderTest {

    private val builder = CustomizationPromptBuilder.default()

    @Test
    fun testUserRulesStrictFormat() {
        val rules = listOf(
            RuleCustomization(
                id = "user_global",
                path = "user_global",
                name = "Global Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Default global rule",
                content = "Отвечай на русском.\nНе используй эмодзи.",
                category = RuleDiscoveryCategory.BUILTIN
            )
        )

        val output = builder.buildUserRulesSection(rules)

        assertTrue(output.startsWith("<user_rules>\n"))
        assertTrue(output.contains(CustomizationPromptBuilder.USER_RULES_HEADER))
        assertTrue(output.contains("<RULE[user_global]>\nОтвечай на русском.\nНе используй эмодзи.\n</RULE[user_global]>"))
        assertTrue(output.endsWith("</user_rules>"))
    }

    @Test
    fun testBuiltinRulesBypassTokenBudget() {
        val rules = listOf(
            RuleCustomization(
                id = "builtin_plugin_rule",
                path = "/builtin/rules/core.md",
                name = "Core Builtin",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Critical builtin",
                content = "Super long rule content that would exceed zero budget.",
                category = RuleDiscoveryCategory.BUILTIN
            )
        )

        // Zero token budget
        val output = builder.buildUserRulesSection(rules, tokenBudget = 0)

        // Builtin rule MUST still be inlined
        assertTrue(output.contains("<RULE[builtin_plugin_rule]>"))
        assertFalse(output.contains(CustomizationPromptBuilder.RULES_TRUNCATION_HEADER))
    }

    @Test
    fun testNonBuiltinRulesDemotedWhenExceedingTokenBudget() {
        val rules = listOf(
            RuleCustomization(
                id = "user_global",
                path = "user_global",
                name = "Global Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Default",
                content = "Keep this.",
                category = RuleDiscoveryCategory.BUILTIN
            ),
            RuleCustomization(
                id = "/project/.agents/rules/heavy.md",
                path = "/project/.agents/rules/heavy.md",
                name = "Heavy Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Large code standards",
                content = "A".repeat(500),
                category = RuleDiscoveryCategory.WORKSPACE,
                priority = 10000
            )
        )

        // Set budget small enough so only builtin fits
        val output = builder.buildUserRulesSection(rules, tokenBudget = 20)

        assertTrue(output.contains("<RULE[user_global]>"))
        assertFalse(output.contains("<RULE[/project/.agents/rules/heavy.md]>"))
        assertTrue(output.contains(CustomizationPromptBuilder.RULES_TRUNCATION_HEADER))
        assertTrue(output.contains("- /project/.agents/rules/heavy.md: Large code standards"))
    }

    @Test
    fun testRulesPrioritySorting() {
        val rules = listOf(
            RuleCustomization(
                id = "/global/rule.md",
                path = "/global/rule.md",
                name = "Global Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Global Config Rule",
                content = "Global content",
                category = RuleDiscoveryCategory.CONFIG,
                priority = 3000
            ),
            RuleCustomization(
                id = "/workspace/rule.md",
                path = "/workspace/rule.md",
                name = "Workspace Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Workspace Rule",
                content = "Workspace content",
                category = RuleDiscoveryCategory.WORKSPACE,
                priority = 10000
            )
        )

        // Budget fits exactly one user rule (19 tokens)
        val output = builder.buildUserRulesSection(rules, tokenBudget = 25)

        // Workspace rule (priority 10000) must be inlined first, Global rule (priority 3000) demoted
        assertTrue(output.contains("<RULE[/workspace/rule.md]>"))
        assertFalse(output.contains("<RULE[/global/rule.md]>"))
        assertTrue(output.contains("- /global/rule.md: Global Config Rule"))
    }

    @Test
    fun testEmptyRulesReturnsEmptyString() {
        val output = builder.buildUserRulesSection(emptyList())
        assertEquals("", output)
    }

    @Test
    fun testSkillsStrictFormatWithAvailableSkills() {
        val skills = listOf(
            SkillCustomization(
                name = "test-tool",
                path = "/skills/test-tool/SKILL.md",
                description = "A useful testing skill for integration.",
                content = "Instructions here.",
                category = SkillDiscoveryCategory.WORKSPACE
            )
        )

        val output = builder.buildSkillsSection(skills)

        assertTrue(output.startsWith("<skills>\n"))
        assertTrue(output.contains("Skills are folders of instructions, scripts, and resources"))
        assertTrue(output.contains(CustomizationPromptBuilder.SKILLS_AVAILABLE_HEADER))
        assertTrue(output.contains("- test-tool (/skills/test-tool/SKILL.md): A useful testing skill for integration."))
        assertTrue(output.endsWith("</skills>"))
    }

    @Test
    fun testPreloadedSkillsInjected() {
        val skills = listOf(
            SkillCustomization(
                name = "essential-skill",
                path = "/skills/essential/SKILL.md",
                description = "Preloaded critical instructions",
                content = "### PRELOADED BODY ###",
                isPreloaded = true,
                category = SkillDiscoveryCategory.WORKSPACE
            ),
            SkillCustomization(
                name = "regular-skill",
                path = "/skills/regular/SKILL.md",
                description = "Regular non-preloaded skill",
                content = "Regular body",
                isPreloaded = false,
                category = SkillDiscoveryCategory.WORKSPACE
            )
        )

        val output = builder.buildSkillsSection(skills)

        assertTrue(output.contains(CustomizationPromptBuilder.SKILLS_PRELOADED_HEADER))
        assertTrue(output.contains("<preloaded_skill name=\"essential-skill\" path=\"/skills/essential/SKILL.md\" description=\"Preloaded critical instructions\">"))
        assertTrue(output.contains("### PRELOADED BODY ###"))
        assertTrue(output.contains("</preloaded_skill>"))
        assertTrue(output.contains(CustomizationPromptBuilder.SKILLS_AVAILABLE_HEADER))
        assertTrue(output.contains("- regular-skill (/skills/regular/SKILL.md): Regular non-preloaded skill"))
    }

    @Test
    fun testSkillsTokenBudgetExclusionNotice() {
        val skills = listOf(
            SkillCustomization(
                name = "skill-one",
                path = "/skills/one/SKILL.md",
                description = "First skill description",
                content = "Body 1"
            ),
            SkillCustomization(
                name = "skill-two",
                path = "/skills/two/SKILL.md",
                description = "Second skill description",
                content = "Body 2"
            )
        )

        // Set budget so only 1 skill fits (along with headers)
        val headerTokens = CustomizationPromptBuilder.defaultEstimateTokens(CustomizationPromptBuilder.SKILLS_HEADER)
        val availableHeaderTokens = CustomizationPromptBuilder.defaultEstimateTokens(CustomizationPromptBuilder.SKILLS_AVAILABLE_HEADER)
        val skill1Tokens = CustomizationPromptBuilder.defaultEstimateTokens("- skill-one (/skills/one/SKILL.md): First skill description\n")

        val tightBudget = headerTokens + availableHeaderTokens + skill1Tokens + 2
        val output = builder.buildSkillsSection(skills, tokenBudget = tightBudget)

        assertTrue(output.contains("- skill-one (/skills/one/SKILL.md): First skill description"))
        assertFalse(output.contains("- skill-two (/skills/two/SKILL.md): Second skill description"))
        assertTrue(output.contains(CustomizationPromptBuilder.SKILLS_EXCLUDED_PREFIX + " skill-two"))
    }

    @Test
    fun testDisabledModelInvocationExcluded() {
        val skills = listOf(
            SkillCustomization(
                name = "hidden-tool",
                path = "/skills/hidden/SKILL.md",
                description = "Internal tool only",
                content = "Body",
                disableModelInvocation = true
            )
        )

        val output = builder.buildSkillsSection(skills)
        assertEquals("", output)
    }

    @Test
    fun testCustomizationParserNormalization() {
        val rawYaml = """
            ---
            name: my-skill
            description: Important: this must not break YAML parsing
            disable-model-invocation: false
            ---
            Body instructions
        """.trimIndent()

        val parsed = CustomizationParser.parseSkill("fallback", "/path", rawYaml)
        assertEquals("my-skill", parsed.name)
        assertEquals("Important: this must not break YAML parsing", parsed.description)
        assertEquals("Body instructions", parsed.content)
        assertFalse(parsed.disableModelInvocation)
    }

    @Test
    fun testNativeAgentEngineIntegration() {
        val testRules = listOf(
            RuleCustomization(
                id = "user_global",
                path = "user_global",
                name = "Global Rule",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "Отвечай на русском.",
                category = RuleDiscoveryCategory.BUILTIN
            )
        )
        val testSkills = listOf(
            SkillCustomization(
                name = "agydroid-test-skill",
                path = "/skills/test/SKILL.md",
                description = "Test skill description",
                content = "Skill instructions."
            )
        )

        val prompt = NativeAgentEngine.buildSystemPrompt(
            executionMode = ExecutionMode.AUTO,
            workspace = "/sdcard/test",
            rules = testRules,
            skills = testSkills,
            promptBuilder = builder
        )

        assertTrue(prompt.contains("<identity>"))
        assertTrue(prompt.contains("<user_rules>"))
        assertTrue(prompt.contains("<RULE[user_global]>"))
        assertTrue(prompt.contains("<skills>"))
        assertTrue(prompt.contains("- agydroid-test-skill (/skills/test/SKILL.md): Test skill description"))
        assertTrue(prompt.contains("<tools>"))
    }

    @Test
    fun testSkillsCategoryPrecedenceUnderTightBudget() {
        val skills = listOf(
            SkillCustomization(
                name = "builtin-skill",
                path = "/builtin/skills/a/SKILL.md",
                description = "Builtin skill description",
                content = "Body",
                category = SkillDiscoveryCategory.BUILTIN
            ),
            SkillCustomization(
                name = "workspace-skill",
                path = "/workspace/skills/b/SKILL.md",
                description = "Workspace skill description",
                content = "Body",
                category = SkillDiscoveryCategory.WORKSPACE
            )
        )

        // Set budget so only 1 skill fits
        val headerTokens = CustomizationPromptBuilder.defaultEstimateTokens(CustomizationPromptBuilder.SKILLS_HEADER)
        val availableHeaderTokens = CustomizationPromptBuilder.defaultEstimateTokens(CustomizationPromptBuilder.SKILLS_AVAILABLE_HEADER)
        val wsTokens = CustomizationPromptBuilder.defaultEstimateTokens("- workspace-skill (/workspace/skills/b/SKILL.md): Workspace skill description\n")
        val tightBudget = headerTokens + availableHeaderTokens + wsTokens + 2

        val output = builder.buildSkillsSection(skills, tokenBudget = tightBudget)

        // Workspace skill (priority rank 1) MUST be included, Builtin (rank 4) excluded
        assertTrue(output.contains("- workspace-skill (/workspace/skills/b/SKILL.md): Workspace skill description"))
        assertFalse(output.contains("- builtin-skill (/builtin/skills/a/SKILL.md): Builtin skill description"))
        assertTrue(output.contains(CustomizationPromptBuilder.SKILLS_EXCLUDED_PREFIX + " builtin-skill"))
    }

    @Test
    fun testBlankRuleIdFallsBackToPath() {
        val rules = listOf(
            RuleCustomization(
                id = "",
                path = "/sdcard/rules/unnamed.md",
                name = "unnamed",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "Some rule content.",
                category = RuleDiscoveryCategory.WORKSPACE
            )
        )

        val output = builder.buildUserRulesSection(rules)
        assertTrue(output.contains("<RULE[/sdcard/rules/unnamed.md]>\nSome rule content.\n</RULE[/sdcard/rules/unnamed.md]>"))
    }

    @Test
    fun testBuildPromptSections_combinesRulesAndSkills() {
        val rules = listOf(
            RuleCustomization(
                id = "rule1",
                path = "rule1",
                name = "rule1",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "Rule 1",
                category = RuleDiscoveryCategory.BUILTIN
            )
        )
        val skills = listOf(
            SkillCustomization(
                name = "skill1",
                path = "/path/skill1",
                description = "Desc 1",
                content = "Content 1"
            )
        )

        val combined = builder.buildPromptSections(rules, skills)
        assertTrue(combined.contains("<user_rules>"))
        assertTrue(combined.contains("<RULE[rule1]>"))
        assertTrue(combined.contains("<skills>"))
        assertTrue(combined.contains("- skill1 (/path/skill1): Desc 1"))
    }

    @Test
    fun testBuildPromptSections_handlesEmptySectionsGracefully() {
        assertEquals("", builder.buildPromptSections(emptyList(), emptyList()))

        val rulesOnly = builder.buildPromptSections(
            rules = listOf(
                RuleCustomization(
                    id = "r1",
                    path = "r1",
                    name = "r1",
                    trigger = RuleTrigger.ALWAYS_ON,
                    content = "Rule",
                    category = RuleDiscoveryCategory.BUILTIN
                )
            ),
            skills = emptyList()
        )
        assertTrue(rulesOnly.startsWith("<user_rules>"))
        assertFalse(rulesOnly.contains("<skills>"))
    }

    @Test
    fun testBuildUserRulesSection_skipsBlankRules() {
        val rules = listOf(
            RuleCustomization(
                id = "blank_rule",
                path = "/rules/blank.md",
                name = "blank",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "   \n\t  \n",
                category = RuleDiscoveryCategory.WORKSPACE
            )
        )
        val output = builder.buildUserRulesSection(rules)
        assertEquals("", output)
    }

    @Test
    fun testBuildUserRulesSection_deduplicatesByPath() {
        val rules = listOf(
            RuleCustomization(
                id = "rule1",
                path = "/rules/same.md",
                name = "Rule First",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "Content first",
                category = RuleDiscoveryCategory.WORKSPACE
            ),
            RuleCustomization(
                id = "rule2",
                path = "/rules/same.md",
                name = "Rule Duplicate",
                trigger = RuleTrigger.ALWAYS_ON,
                content = "Content duplicate",
                category = RuleDiscoveryCategory.WORKSPACE
            )
        )
        val output = builder.buildUserRulesSection(rules)
        // Should only contain the first instance
        assertTrue(output.contains("<RULE[rule1]>"))
        assertFalse(output.contains("<RULE[rule2]>"))
    }

    @Test
    fun testBuildSkillsSection_deduplicatesByNameWithPriorityPrecedence() {
        val skills = listOf(
            SkillCustomization(
                name = "duplicate-tool",
                path = "/builtin/skills/tool/SKILL.md",
                description = "Builtin version",
                content = "Builtin body",
                category = SkillDiscoveryCategory.BUILTIN
            ),
            SkillCustomization(
                name = "duplicate-tool",
                path = "/workspace/.agents/skills/tool/SKILL.md",
                description = "Workspace override",
                content = "Workspace body",
                category = SkillDiscoveryCategory.WORKSPACE
            )
        )
        val output = builder.buildSkillsSection(skills)
        // Workspace skill should win over builtin skill
        assertTrue(output.contains("- duplicate-tool (/workspace/.agents/skills/tool/SKILL.md): Workspace override"))
        assertFalse(output.contains("/builtin/skills/tool/SKILL.md"))
    }

    @Test
    fun testBuildUserRulesSection_zeroOrNegativeBudgetDemotesAllUserRules() {
        val rules = listOf(
            RuleCustomization(
                id = "heavy_rule",
                path = "/rules/heavy.md",
                name = "Heavy",
                trigger = RuleTrigger.ALWAYS_ON,
                description = "Heavy rule description",
                content = "Some content",
                category = RuleDiscoveryCategory.WORKSPACE
            )
        )
        val outputZero = builder.buildUserRulesSection(rules, tokenBudget = 0)
        assertTrue(outputZero.contains(CustomizationPromptBuilder.RULES_TRUNCATION_HEADER))
        assertTrue(outputZero.contains("- /rules/heavy.md: Heavy rule description"))
        assertFalse(outputZero.contains("Some content"))

        val outputNegative = builder.buildUserRulesSection(rules, tokenBudget = -50)
        assertTrue(outputNegative.contains(CustomizationPromptBuilder.RULES_TRUNCATION_HEADER))
        assertTrue(outputNegative.contains("- /rules/heavy.md: Heavy rule description"))
    }

    @Test
    fun testDiscoveryRules_triggerFiltering() {
        val tempDir = java.nio.file.Files.createTempDirectory("disc_test").toFile()
        try {
            java.io.File(tempDir, ".git").mkdirs()
            val agentsRulesDir = java.io.File(tempDir, ".agents/rules").apply { mkdirs() }
            java.io.File(agentsRulesDir, "glob_kt.md").writeText("""
                ---
                name: glob_kt
                trigger: glob
                globs: ["**/*.kt"]
                description: Kotlin rule
                ---
                Kotlin standard.
            """.trimIndent())
            java.io.File(agentsRulesDir, "glob_py.md").writeText("""
                ---
                name: glob_py
                trigger: glob
                globs: ["**/*.py"]
                description: Python rule
                ---
                Python standard.
            """.trimIndent())
            java.io.File(agentsRulesDir, "manual.md").writeText("""
                ---
                name: manual
                trigger: manual
                description: Manual rule
                ---
                Manual instructions.
            """.trimIndent())

            // 1. Without active files, glob and manual rules must be filtered out
            val rulesNoActive = dev.borich.agydroid.daemon.customizations.prompt.CustomizationDiscovery.discoverRules(
                workspace = tempDir,
                activeFiles = emptyList()
            )
            assertFalse(rulesNoActive.any { it.name == "glob_kt" })
            assertFalse(rulesNoActive.any { it.name == "glob_py" })
            assertFalse(rulesNoActive.any { it.name == "manual" })

            // 2. With Kotlin active file, glob_kt should be included
            val rulesWithKt = dev.borich.agydroid.daemon.customizations.prompt.CustomizationDiscovery.discoverRules(
                workspace = tempDir,
                activeFiles = listOf("MainActivity.kt")
            )
            assertTrue(rulesWithKt.any { it.name == "glob_kt" })
            assertFalse(rulesWithKt.any { it.name == "glob_py" })
            assertFalse(rulesWithKt.any { it.name == "manual" })
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
