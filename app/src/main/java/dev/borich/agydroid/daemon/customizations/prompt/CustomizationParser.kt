package dev.borich.agydroid.daemon.customizations.prompt

import dev.borich.agydroid.daemon.customizations.DiscoveryCategory as SkillDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory as RuleDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.RuleCustomization
import dev.borich.agydroid.daemon.customizations.rules.RuleTrigger
import dev.borich.agydroid.daemon.customizations.skills.SkillCustomization
import java.io.File

/**
 * Parser for Markdown frontmatter and customization metadata, replicating
 * google3/third_party/jetski/cortex/utils/workflowparse logic.
 */
object CustomizationParser {

    /**
     * Regex discovered in binary reverse engineering (0x8104480 / workflowparse).
     * Quotes unquoted description fields containing colons to prevent YAML parse failures.
     */
    private val DESCRIPTION_NORMALIZE_REGEX =
        Regex("""(?m)^([ \t]*description[ \t]*:[ \t]*)([^"'>|\-\[{\s\n][^\n\r]*(?::[ \t][^\n\r]*|:))\r?$""")

    data class ParsedMarkdown(
        val frontmatter: Map<String, Any>,
        val content: String
    )

    fun normalizeFrontmatter(text: String): String {
        return DESCRIPTION_NORMALIZE_REGEX.replace(text) { match ->
            val prefix = match.groupValues[1]
            val value = match.groupValues[2].trim()
            """$prefix"$value""""
        }
    }

    /**
     * Splits Markdown file into frontmatter YAML and markdown body.
     * If frontmatter is absent, returns empty map and the full text.
     */
    fun splitFrontmatter(rawContent: String): ParsedMarkdown {
        val trimmed = rawContent.trimStart()
        if (!trimmed.startsWith("---")) {
            return ParsedMarkdown(emptyMap(), rawContent.trim())
        }
        val endIdx = trimmed.indexOf("\n---", startIndex = 3)
        if (endIdx == -1) {
            return ParsedMarkdown(emptyMap(), rawContent.trim())
        }
        val frontmatterStr = trimmed.substring(3, endIdx).trim()
        val afterEnd = trimmed.indexOf('\n', startIndex = endIdx + 4)
        val body = if (afterEnd != -1) trimmed.substring(afterEnd + 1).trim() else ""

        val normalizedFm = normalizeFrontmatter(frontmatterStr)
        val map = parseSimpleYaml(normalizedFm)
        return ParsedMarkdown(map, body)
    }

    /**
     * Lightweight YAML parser for frontmatter keys:
     * trigger, glob, globs, description, name, disable-model-invocation, disable-slash-command.
     */
    fun parseSimpleYaml(yaml: String): Map<String, Any> {
        val result = mutableMapOf<String, Any>()
        val lines = yaml.lines()
        var currentListKey: String? = null
        val currentList = mutableListOf<String>()

        for (rawLine in lines) {
            val unescapedLine = rawLine.removePrefix("\uFEFF")
            val cleanLine = dev.borich.agydroid.daemon.customizations.rules.FrontmatterParser.stripYamlComment(unescapedLine).trim()
            if (cleanLine.isEmpty()) continue

            if (cleanLine.startsWith("- ") && currentListKey != null) {
                val item = cleanLine.removePrefix("- ").trim().trim('"', '\'')
                currentList.add(item)
                continue
            }

            if (currentListKey != null && currentList.isNotEmpty()) {
                result[currentListKey] = currentList.toList()
                currentListKey = null
                currentList.clear()
            }

            val colonIndex = cleanLine.indexOf(':')
            if (colonIndex != -1) {
                val key = cleanLine.substring(0, colonIndex).trim().lowercase()
                val rawValue = cleanLine.substring(colonIndex + 1).trim()

                if (rawValue.isEmpty()) {
                    currentListKey = key
                    currentList.clear()
                } else if (rawValue.startsWith("[") && rawValue.endsWith("]")) {
                    val items = rawValue.removeSurrounding("[", "]")
                        .split(",")
                        .map { it.trim().trim('"', '\'') }
                        .filter { it.isNotEmpty() }
                    result[key] = items
                } else {
                    val cleanValue = rawValue.trim('"', '\'')
                    when (cleanValue.lowercase()) {
                        "true" -> result[key] = true
                        "false" -> result[key] = false
                        else -> result[key] = cleanValue
                    }
                }
            }
        }

        if (currentListKey != null && currentList.isNotEmpty()) {
            result[currentListKey] = currentList.toList()
        }

        return result
    }

    /**
     * Parses a RuleCustomization from markdown text using FrontmatterParser.
     */
    fun parseRule(
        id: String,
        path: String,
        rawText: String,
        category: RuleDiscoveryCategory = RuleDiscoveryCategory.WORKSPACE,
        defaultName: String = "",
        priority: Int = 0
    ): RuleCustomization {
        val parsed = dev.borich.agydroid.daemon.customizations.rules.FrontmatterParser.parse(
            rawMarkdown = rawText,
            defaultName = defaultName,
            defaultId = id
        )
        return RuleCustomization(
            id = parsed.id ?: id,
            path = path,
            name = parsed.name ?: defaultName,
            trigger = parsed.trigger,
            globs = parsed.globs,
            description = parsed.description,
            content = parsed.body,
            category = category,
            priority = priority
        )
    }

    /**
     * Parses a SkillCustomization from SKILL.md markdown text using SkillFrontmatterParser.
     */
    fun parseSkill(
        name: String,
        path: String,
        rawText: String,
        category: SkillDiscoveryCategory = SkillDiscoveryCategory.WORKSPACE,
        isPreloaded: Boolean = false,
        dirPath: String = ""
    ): SkillCustomization {
        val parsed = dev.borich.agydroid.daemon.customizations.skills.SkillFrontmatterParser.parse(
            rawContent = rawText,
            defaultName = name
        )
        return SkillCustomization(
            name = parsed.name ?: name,
            path = path,
            description = parsed.description,
            content = parsed.body,
            disableModelInvocation = parsed.disableModelInvocation,
            disableSlashCommand = parsed.disableSlashCommand,
            isPreloaded = isPreloaded,
            category = category,
            dirPath = dirPath
        )
    }
}
