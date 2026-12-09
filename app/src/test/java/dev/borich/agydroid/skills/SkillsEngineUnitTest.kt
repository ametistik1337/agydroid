package dev.borich.agydroid.skills

import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory
import dev.borich.agydroid.daemon.customizations.skills.SkillCustomization
import dev.borich.agydroid.daemon.customizations.skills.SkillFrontmatterParser
import dev.borich.agydroid.daemon.customizations.skills.SkillRepository
import dev.borich.agydroid.daemon.customizations.skills.SkillScanner
import dev.borich.agydroid.daemon.customizations.skills.SkillsState
import dev.borich.agydroid.daemon.customizations.skills.SkillsStateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SkillsEngineUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testFrontmatterParserWithUnquotedColonsInDescription() {
        val markdown = """
            ---
            name: sonner-skill
            description: Sonner: the React toast library: install and style
            disable-model-invocation: true
            disable-slash-command: false
            ---
            # Sonner Instructions
            Use sonner for toasts.
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(markdown, defaultName = "fallback-name")

        assertEquals("sonner-skill", parsed.name)
        assertEquals("Sonner: the React toast library: install and style", parsed.description)
        assertTrue(parsed.disableModelInvocation)
        assertFalse(parsed.disableSlashCommand)
        assertEquals("# Sonner Instructions\nUse sonner for toasts.", parsed.body)
    }

    @Test
    fun testFrontmatterParserQuotedAndMultilineDescription() {
        val multilineMarkdown = """
            ---
            name: data-cleaner
            description: |
              Line 1: first rule
              Line 2: second rule
            disable_model_invocation: false
            disable_slash_command: true
            ---
            Body content here.
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(multilineMarkdown, defaultName = "cleaner")
        assertEquals("data-cleaner", parsed.name)
        assertEquals("Line 1: first rule\nLine 2: second rule", parsed.description)
        assertFalse(parsed.disableModelInvocation)
        assertTrue(parsed.disableSlashCommand)
        assertEquals("Body content here.", parsed.body)
    }

    @Test
    fun testFrontmatterParserMultilinePlainScalar() {
        // Формат официальных плагинов Google (dbt-bigquery, dataform-bigquery)
        val markdown = """
            ---
            name: dbt-bigquery
            description: Expert guidance for creating, modifying, and optimizing dbt pipelines
              for BigQuery. Use this skill whenever user asks for generating or modifying a dbt
              model or project.
            license: Apache-2.0
            ---
            # Body instructions
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(markdown, defaultName = "fallback")
        assertEquals("dbt-bigquery", parsed.name)
        val expectedDesc = "Expert guidance for creating, modifying, and optimizing dbt pipelines for BigQuery. Use this skill whenever user asks for generating or modifying a dbt model or project."
        assertEquals(expectedDesc, parsed.description)
    }

    @Test
    fun testFrontmatterParserWithInlineComments() {
        val markdown = """
            ---
            name: commented-skill # this is an inline comment
            description: A cool skill # comment on description
            disable-model-invocation: true # don't invoke directly
            disable-slash-command: false # show in slash commands
            ---
            Instructions
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(markdown, defaultName = "fallback")
        assertEquals("commented-skill", parsed.name)
        assertEquals("A cool skill", parsed.description)
        assertTrue(parsed.disableModelInvocation)
        assertFalse(parsed.disableSlashCommand)
    }

    @Test
    fun testFrontmatterParserDocumentEndWithDots() {
        val markdown = """
            ---
            name: dots-closed-skill
            description: Closed with three dots
            ...
            Body after dots
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(markdown, defaultName = "fallback")
        assertEquals("dots-closed-skill", parsed.name)
        assertEquals("Closed with three dots", parsed.description)
        assertEquals("Body after dots", parsed.body)
    }

    @Test
    fun testFrontmatterParserEmbeddedColonsAndQuotes() {
        val markdown = """
            ---
            name: quotes-and-colons
            description: Tool: "special": test description
            ---
            Content
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(markdown, defaultName = "fallback")
        assertEquals("quotes-and-colons", parsed.name)
        assertEquals("""Tool: "special": test description""", parsed.description)
    }

    @Test
    fun testFrontmatterParserMissingFrontmatter() {
        val rawDoc = "# Pure Markdown\nNo frontmatter at all."
        val parsed = SkillFrontmatterParser.parse(rawDoc, defaultName = "default-dir")

        assertEquals("default-dir", parsed.name)
        assertEquals("", parsed.description)
        assertFalse(parsed.disableModelInvocation)
        assertFalse(parsed.disableSlashCommand)
        assertEquals(rawDoc, parsed.body)
    }

    @Test
    fun testSkillsStateManagerPersistence() {
        val configFile = File(tempFolder.root, "skills.json")
        val manager = SkillsStateManager(configFile)

        assertTrue(manager.isSkillEnabled("test-skill"))
        assertFalse(manager.isSkillPreloaded("test-skill"))

        // Disable skill
        manager.disableSkill("test-skill")
        assertFalse(manager.isSkillEnabled("test-skill"))

        // Reload state from disk in a fresh manager instance
        val freshManager = SkillsStateManager(configFile)
        assertFalse(freshManager.isSkillEnabled("test-skill"))

        // Re-enable skill
        freshManager.enableSkill("test-skill")
        assertTrue(freshManager.isSkillEnabled("test-skill"))

        // Set preload
        freshManager.setSkillPreloaded("test-skill", true)
        assertTrue(freshManager.isSkillPreloaded("test-skill"))

        val state = freshManager.loadState(forceReload = true)
        assertTrue(state.preload.contains("test-skill"))
        assertTrue(state.enabled.contains("test-skill"))
        assertFalse(state.disabled.contains("test-skill"))
    }

    @Test
    fun testSkillsStateManagerMarketplaceCompatibility() {
        val configFile = File(tempFolder.root, "marketplace_skills.json")

        // Симуляция записи skills.json компонентом MarketplaceRepository
        val marketplaceJson = """
            {
              "skills": {
                "active-skill": {
                  "enabled": true,
                  "version": "2.1.0",
                  "installedAt": 1700000000
                },
                "disabled-skill": {
                  "enabled": false,
                  "version": "1.0.0",
                  "installedAt": 1690000000
                }
              }
            }
        """.trimIndent()
        configFile.writeText(marketplaceJson)

        val manager = SkillsStateManager(configFile)
        assertTrue(manager.isSkillEnabled("active-skill"))
        assertFalse(manager.isSkillEnabled("disabled-skill"))

        // Отключаем active-skill через SkillsStateManager и сохраняем
        manager.disableSkill("active-skill")
        assertFalse(manager.isSkillEnabled("active-skill"))

        // Проверяем, что файл остался валидным JSON для MarketplaceRepository
        val savedText = configFile.readText()
        assertTrue(savedText.contains("\"skills\""))
        assertTrue(savedText.contains("\"active-skill\""))
        assertTrue(savedText.contains("\"disabled\""))
    }

    @Test
    fun testSkillScannerAndPriorityDeduplication() {
        val geminiHome = tempFolder.newFolder(".gemini")
        val workspaceRoot = tempFolder.newFolder("my_project")
        File(workspaceRoot, ".git").mkdirs()

        // 1. Встроенный скилл: "shared-skill" и "builtin-only"
        val builtinSkillsDir = File(geminiHome, "antigravity/builtin/skills")
        val builtinSharedDir = File(builtinSkillsDir, "shared-skill").apply { mkdirs() }
        File(builtinSharedDir, "SKILL.md").writeText("""
            ---
            name: shared-skill
            description: Builtin implementation
            ---
            Builtin body
        """.trimIndent())

        val builtinOnlyDir = File(builtinSkillsDir, "builtin-only").apply { mkdirs() }
        File(builtinOnlyDir, "SKILL.md").writeText("""
            ---
            name: builtin-only
            description: Only in builtin
            ---
            Builtin only body
        """.trimIndent())

        // 2. Плагин: "shared-skill" и "plugin-only"
        val pluginSkillsDir = File(geminiHome, "config/plugins/test-plugin/skills")
        val pluginSharedDir = File(pluginSkillsDir, "shared-skill").apply { mkdirs() }
        File(pluginSharedDir, "SKILL.md").writeText("""
            ---
            name: shared-skill
            description: Plugin implementation
            ---
            Plugin body
        """.trimIndent())

        val pluginOnlyDir = File(pluginSkillsDir, "plugin-only").apply { mkdirs() }
        File(pluginOnlyDir, "SKILL.md").writeText("""
            ---
            name: plugin-only
            description: Only in plugin
            ---
            Plugin only body
        """.trimIndent())

        // 3. Глобальный конфиг: "shared-skill" и "config-only"
        val configSkillsDir = File(geminiHome, "config/skills")
        val configSharedDir = File(configSkillsDir, "shared-skill").apply { mkdirs() }
        File(configSharedDir, "SKILL.md").writeText("""
            ---
            name: shared-skill
            description: Config implementation
            ---
            Config body
        """.trimIndent())

        val configOnlyDir = File(configSkillsDir, "config-only").apply { mkdirs() }
        File(configOnlyDir, "SKILL.md").writeText("""
            ---
            name: config-only
            description: Only in config
            ---
            Config only body
        """.trimIndent())

        // 4. Воркспейс: "shared-skill" в .agents/skills/shared-skill
        val workspaceSkillsDir = File(workspaceRoot, ".agents/skills/shared-skill").apply { mkdirs() }
        File(workspaceSkillsDir, "SKILL.md").writeText("""
            ---
            name: shared-skill
            description: Workspace implementation
            ---
            Workspace body
        """.trimIndent())

        val scanner = SkillScanner(customGeminiHome = geminiHome)
        val repository = SkillRepository(scanner = scanner)

        val discovered = repository.discoverSkills(workspaceDir = workspaceRoot)

        // Должно быть 4 скилла: shared-skill, config-only, plugin-only, builtin-only
        assertEquals(4, discovered.size)

        val shared = discovered.first { it.name == "shared-skill" }
        assertEquals(DiscoveryCategory.WORKSPACE, shared.category)
        assertEquals("Workspace implementation", shared.description)

        val configOnly = discovered.first { it.name == "config-only" }
        assertEquals(DiscoveryCategory.CONFIG, configOnly.category)

        val pluginOnly = discovered.first { it.name == "plugin-only" }
        assertEquals(DiscoveryCategory.INSTALLED, pluginOnly.category)

        val builtinOnly = discovered.first { it.name == "builtin-only" }
        assertEquals(DiscoveryCategory.BUILTIN, builtinOnly.category)
    }

    @Test
    fun testSkillsStateHierarchyWorkspaceOverridesGlobal() {
        val geminiHome = tempFolder.newFolder("gemini_hierarchy")
        val workspaceRoot = tempFolder.newFolder("workspace_hierarchy")
        File(workspaceRoot, ".git").mkdirs()

        // Создаем скилл в глобальном конфиге
        val configSkillDir = File(geminiHome, "config/skills/override-me").apply { mkdirs() }
        File(configSkillDir, "SKILL.md").writeText("""
            ---
            name: override-me
            description: Global skill
            ---
            Content
        """.trimIndent())

        // Отключаем скилл в глобальном skills.json
        val globalSkillsJson = File(geminiHome, "config/skills.json").apply { parentFile?.mkdirs() }
        val globalManager = SkillsStateManager(globalSkillsJson)
        globalManager.disableSkill("override-me")

        // В воркспейсе принудительно ВКЛЮЧАЕМ этот скилл
        val workspaceAgentsDir = File(workspaceRoot, ".agents").apply { mkdirs() }
        val workspaceSkillsJson = File(workspaceAgentsDir, "skills.json")
        val workspaceManager = SkillsStateManager(workspaceSkillsJson)
        workspaceManager.enableSkill("override-me")

        val scanner = SkillScanner(customGeminiHome = geminiHome)
        val repository = SkillRepository(scanner = scanner)

        val discovered = repository.discoverSkills(workspaceDir = workspaceRoot)
        val skill = discovered.first { it.name == "override-me" }

        // Локальный воркспейс имеет высший приоритет над глобальным конфигом
        assertTrue("Workspace enabled must override global disabled", skill.isEnabled)
    }

    @Test
    fun testWorkspaceParentDirectoryResolutionAndSynonyms() {
        val rootDir = tempFolder.newFolder("repo")
        File(rootDir, ".git").mkdirs()

        // Создаем скилл в корневом _agent/skills/root-skill
        val rootSkillDir = File(rootDir, "_agent/skills/root-skill").apply { mkdirs() }
        File(rootSkillDir, "SKILL.md").writeText("""
            ---
            name: root-skill
            description: Defined in root
            ---
            Root instructions
        """.trimIndent())

        // Создаем поддиректорию без .git
        val subDir = File(rootDir, "src/nested/module").apply { mkdirs() }
        val localSkillDir = File(subDir, ".agents/skills/local-skill").apply { mkdirs() }
        File(localSkillDir, "SKILL.md").writeText("""
            ---
            name: local-skill
            description: Defined locally
            ---
            Local instructions
        """.trimIndent())

        val scanner = SkillScanner(customGeminiHome = tempFolder.newFolder("empty_gemini"))
        val repository = SkillRepository(scanner = scanner)

        val skills = repository.discoverSkills(workspaceDir = subDir)

        assertEquals(2, skills.size)
        assertTrue(skills.any { it.name == "local-skill" })
        assertTrue(skills.any { it.name == "root-skill" })
    }

    @Test
    fun testWorkspaceParentExistingSkillsJsonResolution() {
        val rootDir = tempFolder.newFolder("repo_with_root_config")
        File(rootDir, ".git").mkdirs()

        // Создаем skills.json в корневом .agents/skills.json
        val rootAgentDir = File(rootDir, ".agents").apply { mkdirs() }
        val rootSkillsJson = File(rootAgentDir, "skills.json")
        val rootManager = SkillsStateManager(rootSkillsJson)
        rootManager.disableSkill("targeted-skill")

        // Поддиректория имеет .agents (например для rules), но не имеет skills.json
        val subDir = File(rootDir, "submodule").apply { mkdirs() }
        File(subDir, ".agents").apply { mkdirs() }

        val scanner = SkillScanner(customGeminiHome = tempFolder.newFolder("empty_gemini2"))
        val repository = SkillRepository(scanner = scanner)

        val resolvedManager = repository.getWorkspaceStateManager(subDir)
        assertNotNull(resolvedManager)
        assertEquals(rootSkillsJson.canonicalPath, resolvedManager!!.configFile.canonicalPath)
        assertFalse(resolvedManager.isSkillEnabled("targeted-skill"))
    }

    @Test
    fun testCompanionFileSecurityPathTraversalBlocked() {
        val rootDir = tempFolder.newFolder("workspace_security")
        val skillDir = File(rootDir, ".agents/skills/secure-tool").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("""
            ---
            name: secure-tool
            description: Security test
            ---
            Instructions
        """.trimIndent())

        // Секретный файл за пределами папки скилла
        val secretFile = File(rootDir, "secret.key").apply { writeText("super_secret_token") }
        assertTrue(secretFile.exists())

        val scanner = SkillScanner(customGeminiHome = tempFolder.newFolder("empty_home_sec"))
        val repository = SkillRepository(scanner = scanner)
        val skill = repository.getSkill("secure-tool", workspaceDir = rootDir)
        assertNotNull(skill)

        // Попытка Directory Traversal
        val leakedContent = repository.getCompanionFileContent(skill!!, "../../secret.key")
        assertNull("Path traversal must be strictly blocked and return null", leakedContent)
    }

    @Test
    fun testCompanionFileSymlinkCycleProtection() {
        val rootDir = tempFolder.newFolder("workspace_symlink_cycle")
        val skillDir = File(rootDir, ".agents/skills/cyclic-tool").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("""
            ---
            name: cyclic-tool
            description: Tool with cyclic symlink
            ---
            Instructions
        """.trimIndent())

        val scriptsDir = File(skillDir, "scripts").apply { mkdirs() }
        File(scriptsDir, "legit.sh").writeText("echo 'ok'")

        // Создаем циклическую символическую ссылку
        try {
            val linkPath = File(scriptsDir, "cycle_link").toPath()
            Files.createSymbolicLink(linkPath, scriptsDir.toPath())
        } catch (e: Throwable) {
            // Если ОС не поддерживает создание симлинков без привилегий, тест пропускает создание ссылки
        }

        val scanner = SkillScanner(customGeminiHome = tempFolder.newFolder("empty_home_cycle"))
        val repository = SkillRepository(scanner = scanner)
        val skill = repository.getSkill("cyclic-tool", workspaceDir = rootDir)
        assertNotNull(skill)

        // getCompanionFiles не должен упасть со StackOverflowError
        val companions = repository.getCompanionFiles(skill!!)
        assertTrue(companions.any { it.name == "legit.sh" })
    }

    @Test
    fun testCompanionFilesAndContentRetrieval() {
        val rootDir = tempFolder.newFolder("workspace_with_companions")
        val skillDir = File(rootDir, ".agents/skills/advanced-tool").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("""
            ---
            name: advanced-tool
            description: Advanced tool with companion scripts
            ---
            Main instructions
        """.trimIndent())

        val scriptsDir = File(skillDir, "scripts").apply { mkdirs() }
        File(scriptsDir, "deploy.py").writeText("print('deploying')")

        val referencesDir = File(skillDir, "references").apply { mkdirs() }
        File(referencesDir, "api.md").writeText("# API Reference")

        val scanner = SkillScanner(customGeminiHome = tempFolder.newFolder("empty_home"))
        val repository = SkillRepository(scanner = scanner)

        val skill = repository.getSkill("advanced-tool", workspaceDir = rootDir)
        assertNotNull(skill)

        val companions = repository.getCompanionFiles(skill!!)
        assertEquals(2, companions.size)

        val deployScript = companions.first { it.name == "deploy.py" }
        assertEquals("scripts/deploy.py", deployScript.relativePath)

        val apiRef = companions.first { it.name == "api.md" }
        assertEquals("references/api.md", apiRef.relativePath)

        val scriptContent = repository.getCompanionFileContent(skill, "scripts/deploy.py")
        assertEquals("print('deploying')", scriptContent)

        val rawFullContent = repository.getSkillFullContent(skill)
        assertTrue(rawFullContent.contains("Main instructions"))

        val body = repository.getSkillBody(skill)
        assertEquals("Main instructions", body)
    }

    @Test
    fun testFormatSkillsPromptSection() {
        val skill1 = SkillCustomization(
            name = "active-skill",
            path = "/path/to/SKILL.md",
            description = "Active description",
            content = "Active instructions",
            isEnabled = true,
            isPreloaded = false
        )
        val skill2 = SkillCustomization(
            name = "preloaded-skill",
            path = "/path/to/preloaded/SKILL.md",
            description = "Preloaded description",
            content = "Preloaded instructions verbatim",
            isEnabled = true,
            isPreloaded = true
        )
        val disabledSkill = SkillCustomization(
            name = "disabled-skill",
            path = "/path/to/disabled/SKILL.md",
            description = "Disabled description",
            content = "Should not appear",
            isEnabled = false
        )

        val repository = SkillRepository()
        val prompt = repository.formatSkillsPromptSection(
            skills = listOf(skill1, skill2, disabledSkill),
            excludedNames = listOf("huge-skill-1", "huge-skill-2")
        )

        assertTrue(prompt.contains("Available skills:"))
        assertTrue(prompt.contains("- active-skill (/path/to/SKILL.md): Active description"))
        assertTrue(prompt.contains("<preloaded_skill name=\"preloaded-skill\""))
        assertTrue(prompt.contains("Preloaded instructions verbatim"))
        assertFalse(prompt.contains("disabled-skill"))
        assertTrue(prompt.contains("The following items were excluded due to context budget limits: huge-skill-1, huge-skill-2"))
    }

    @Test
    fun testFormatSkillsPromptSectionEmptyWhenNoneAvailable() {
        val disabledSkill = SkillCustomization(
            name = "disabled-skill",
            path = "/path/to/disabled/SKILL.md",
            description = "Disabled description",
            content = "Should not appear",
            isEnabled = false
        )
        val repository = SkillRepository()
        val prompt = repository.formatSkillsPromptSection(listOf(disabledSkill))
        assertEquals("", prompt)
    }
}
