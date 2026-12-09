package dev.borich.agydroid.daemon.customizations.rules

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AdversarialRulesTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        VcsRootCache.clear()
        tempRoot = Files.createTempDirectory("adversarial_rules_test").toFile()
    }

    @Test
    fun testEmptyFile_andWhitespaceOnly() {
        val emptyResult = FrontmatterParser.parse("")
        assertEquals(RuleTrigger.ALWAYS_ON, emptyResult.trigger)
        assertEquals("", emptyResult.body)
        assertEquals("", emptyResult.description)

        val whitespaceResult = FrontmatterParser.parse("   \n\n  \t  \n")
        assertEquals(RuleTrigger.ALWAYS_ON, whitespaceResult.trigger)
        assertEquals("", whitespaceResult.description)
    }

    @Test
    fun testOnlyOpeningDashes_unclosedFrontmatter() {
        val input = "---\ntrigger: glob\nglob: *.rs\nNo closing dashes"
        val result = FrontmatterParser.parse(input)
        assertEquals(RuleTrigger.ALWAYS_ON, result.trigger)
        assertEquals(input, result.body)
    }

    @Test
    fun testGeminiMdIsDirectory_ignoredGracefully() = runBlocking {
        val repoDir = File(tempRoot, "repo").apply { mkdirs() }
        File(repoDir, ".git").mkdirs()

        // Create a directory named GEMINI.md instead of a file
        val fakeDir = File(repoDir, "GEMINI.md").apply { mkdirs() }
        assertTrue(fakeDir.isDirectory)

        val repository = DefaultRuleRepository(
            globalConfigDir = File(tempRoot, "empty_config").apply { mkdirs() },
            builtinRulesDir = null,
            additionalBuiltinRules = emptyList()
        )

        val rules = repository.discoverRules(cwd = repoDir, gitRoot = repoDir)
        assertTrue("GEMINI.md directory must not be treated as a rule file", rules.isEmpty())
    }

    @Test
    fun testSymlinkDeduplication() = runBlocking {
        val repoDir = File(tempRoot, "repo").apply { mkdirs() }
        File(repoDir, ".git").mkdirs()

        val serviceRulesDir = File(repoDir, ".agents/rules").apply { mkdirs() }
        val realRule = File(serviceRulesDir, "real_rule.md").apply {
            writeText("Rule text.")
        }

        // Create symlink pointing to the real rule inside .agents/rules
        val linkRule = File(serviceRulesDir, "link_rule.md")
        try {
            Files.createSymbolicLink(linkRule.toPath(), realRule.toPath())
        } catch (_: Exception) {
            // If filesystem/OS doesn't support symlink creation without elevated rights, skip symlink creation
            return@runBlocking
        }

        val repository = DefaultRuleRepository(
            globalConfigDir = File(tempRoot, "empty_config").apply { mkdirs() },
            builtinRulesDir = null,
            additionalBuiltinRules = emptyList()
        )

        // Both link and real file resolve to same canonical path: only 1 rule should be added
        val rules = repository.discoverRules(cwd = repoDir, gitRoot = repoDir)
        assertEquals("Canonical deduplication must deduplicate symlinks", 1, rules.size)
        assertEquals(realRule.canonicalFile.absolutePath, rules[0].path)
    }

    @Test
    fun testGlobMatcher_complexEdgeCases() {
        // Leading slashes and trailing slashes
        assertTrue(GlobMatcher.matches("/app/src/main/App.kt", "**/*.kt"))
        assertTrue(GlobMatcher.matches("///app/src/main/App.kt", "**/*.kt"))

        // Negation / character range
        assertTrue(GlobMatcher.matches("file3.txt", "file[0-9].txt"))
        assertFalse(GlobMatcher.matches("fileX.txt", "file[0-9].txt"))

        // Empty patterns
        assertFalse(GlobMatcher.matches("file.txt", ""))
        assertFalse(GlobMatcher.matches("", "*.txt"))

        // Dotfiles
        assertTrue(GlobMatcher.matches(".agents/rules/test.md", "**/*.md"))
        assertTrue(GlobMatcher.matches(".gitignore", ".*"))
    }

    @Test
    fun testTokenBudgetZeroOrNegative() {
        val rule = RuleCustomization(
            id = "test_id",
            path = "/repo/test.md",
            name = "test",
            trigger = RuleTrigger.ALWAYS_ON,
            description = "Test description",
            content = "Body content",
            category = DiscoveryCategory.WORKSPACE
        )

        val repository = DefaultRuleRepository(globalConfigDir = File(tempRoot, "config"))

        val result = repository.buildUserRulesSection(listOf(rule), tokenBudget = 0)
        assertTrue(result.contains("exceeded the rules token budget and were excluded from inline injection"))
        assertTrue(result.contains("- /repo/test.md: Test description"))
        assertFalse(result.contains("Body content"))
    }
}
