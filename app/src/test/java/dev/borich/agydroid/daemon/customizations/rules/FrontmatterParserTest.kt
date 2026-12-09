package dev.borich.agydroid.daemon.customizations.rules

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FrontmatterParserTest {

    @Test
    fun testNormalizeFrontmatterDescription_unquotedWithColons() {
        val input = """
            trigger: glob
            description: Routing: map for Google Cloud: and tools
            glob: "**/*.kt"
        """.trimIndent()

        val normalized = FrontmatterParser.normalizeFrontmatterDescription(input)
        assertTrue(normalized.contains("description: \"Routing: map for Google Cloud: and tools\""))
    }

    @Test
    fun testNormalizeFrontmatterDescription_alreadyQuotedDouble() {
        val input = """
            trigger: always_on
            description: "Already: quoted: content"
        """.trimIndent()

        val normalized = FrontmatterParser.normalizeFrontmatterDescription(input)
        assertEquals(input, normalized)
    }

    @Test
    fun testNormalizeFrontmatterDescription_alreadyQuotedSingle() {
        val input = """
            trigger: always_on
            description: 'Single: quoted: content'
        """.trimIndent()

        val normalized = FrontmatterParser.normalizeFrontmatterDescription(input)
        assertEquals(input, normalized)
    }

    @Test
    fun testNormalizeFrontmatterDescription_blockScalar() {
        val input = """
            trigger: always_on
            description: |
              Line 1: with colon
              Line 2: another colon
        """.trimIndent()

        val normalized = FrontmatterParser.normalizeFrontmatterDescription(input)
        assertEquals(input, normalized)
    }

    @Test
    fun testNormalizeFrontmatterDescription_noColons() {
        val input = """
            trigger: always_on
            description: Simple description without colons
        """.trimIndent()

        val normalized = FrontmatterParser.normalizeFrontmatterDescription(input)
        assertEquals(input, normalized)
    }

    @Test
    fun testParse_missingFrontmatter_defaultsToAlwaysOn() {
        val markdown = """
            # Project Guidelines
            This is a standard GEMINI.md file without frontmatter.
            Must be always active.
        """.trimIndent()

        val result = FrontmatterParser.parse(markdown, defaultName = "GEMINI.md", defaultId = "/workspace/GEMINI.md")

        assertEquals(RuleTrigger.ALWAYS_ON, result.trigger)
        assertTrue(result.globs.isEmpty())
        assertEquals("", result.description)
        assertEquals("GEMINI.md", result.name)
        assertEquals("/workspace/GEMINI.md", result.id)
        assertEquals(markdown, result.body)
    }

    @Test
    fun testParse_validFrontmatter_withInlineGlobs() {
        val markdown = """
            ---
            trigger: glob
            globs: ["*.ts", "*.js"]
            description: TypeScript and JS rules: react native
            name: ts-rules
            id: custom_ts_id
            ---
            # TypeScript Code Style
            Always use strict mode.
        """.trimIndent()

        val result = FrontmatterParser.parse(markdown)

        assertEquals(RuleTrigger.GLOB, result.trigger)
        assertEquals(listOf("*.ts", "*.js"), result.globs)
        assertEquals("TypeScript and JS rules: react native", result.description)
        assertEquals("ts-rules", result.name)
        assertEquals("custom_ts_id", result.id)
        assertEquals("# TypeScript Code Style\nAlways use strict mode.", result.body)
    }

    @Test
    fun testParse_validFrontmatter_withMultilineGlobs() {
        val markdown = """
            ---
            globs:
              - "**/*.rs"
              - "Cargo.toml"
            description: Rust code conventions
            ---
            # Rust Rules
            Use clippy and rustfmt.
        """.trimIndent()

        val result = FrontmatterParser.parse(markdown)

        assertEquals(RuleTrigger.GLOB, result.trigger)
        assertEquals(listOf("**/*.rs", "Cargo.toml"), result.globs)
        assertEquals("Rust code conventions", result.description)
        assertEquals("# Rust Rules\nUse clippy and rustfmt.", result.body)
    }

    @Test
    fun testParse_modelDecisionAndManualTriggers() {
        val modelDecisionMd = """
            ---
            trigger: model_decision
            description: Invoke when optimizing database performance
            ---
            DB rules...
        """.trimIndent()

        val modelResult = FrontmatterParser.parse(modelDecisionMd)
        assertEquals(RuleTrigger.MODEL_DECISION, modelResult.trigger)

        val manualMd = """
            ---
            trigger: manual
            description: Manual rule only
            ---
            Manual rules...
        """.trimIndent()

        val manualResult = FrontmatterParser.parse(manualMd)
        assertEquals(RuleTrigger.MANUAL, manualResult.trigger)
    }

    @Test
    fun testParse_withBomAndTrailingSpaces() {
        val markdown = "\uFEFF---\r\ntrigger: always_on\r\ndescription: Test BOM\r\n---\r\nContent line 1\r\nContent line 2"
        val result = FrontmatterParser.parse(markdown)

        assertEquals(RuleTrigger.ALWAYS_ON, result.trigger)
        assertEquals("Test BOM", result.description)
        assertTrue(result.body.contains("Content line 1"))
    }

    @Test
    fun testParseRuleFile() {
        val tempFile = File.createTempFile("test_rule", ".md")
        try {
            tempFile.writeText("""
                ---
                trigger: glob
                glob: "**/*.py"
                description: Python PEP8 rules: strict
                ---
                Follow PEP8.
            """.trimIndent())

            val rule = FrontmatterParser.parseRuleFile(
                file = tempFile,
                category = DiscoveryCategory.WORKSPACE,
                priority = 10000
            )

            assertEquals(tempFile.canonicalFile.absolutePath, rule.path)
            assertEquals(tempFile.name, rule.name)
            assertEquals(RuleTrigger.GLOB, rule.trigger)
            assertEquals(listOf("**/*.py"), rule.globs)
            assertEquals("Python PEP8 rules: strict", rule.description)
            assertEquals("Follow PEP8.", rule.content)
            assertEquals(DiscoveryCategory.WORKSPACE, rule.category)
            assertEquals(10000, rule.priority)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun testParse_yamlWithComments() {
        val markdown = """
            ---
            trigger: glob # inline trigger comment
            globs: # inline list comment
              - "*.kt" # inline item comment
              - "*.java"
            description: Rule with comments # desc comment
            ---
            Body text
        """.trimIndent()

        val result = FrontmatterParser.parse(markdown)
        assertEquals(RuleTrigger.GLOB, result.trigger)
        assertEquals(listOf("*.kt", "*.java"), result.globs)
        assertEquals("Rule with comments", result.description)
        assertEquals("Body text", result.body)
    }

    @Test
    fun testParse_leadingNewlinesBeforeFrontmatter() {
        val markdown = "\n\n---\ntrigger: glob\nglob: \"*.kt\"\ndescription: Leading newline test\n---\nBody text"
        val result = FrontmatterParser.parse(markdown)
        assertEquals(RuleTrigger.GLOB, result.trigger)
        assertEquals(listOf("*.kt"), result.globs)
        assertEquals("Leading newline test", result.description)
        assertEquals("Body text", result.body)
    }

    @Test
    fun testStripYamlComment_handlesQuotesAndEscapes() {
        assertEquals("key: value ", FrontmatterParser.stripYamlComment("key: value # comment"))
        assertEquals("key: \"value # not comment\" ", FrontmatterParser.stripYamlComment("key: \"value # not comment\" # comment"))
        assertEquals("key: 'value # not comment' ", FrontmatterParser.stripYamlComment("key: 'value # not comment' # comment"))
        assertEquals("key: \"escaped \\\" # not comment\" ", FrontmatterParser.stripYamlComment("key: \"escaped \\\" # not comment\" # comment"))
    }
}
