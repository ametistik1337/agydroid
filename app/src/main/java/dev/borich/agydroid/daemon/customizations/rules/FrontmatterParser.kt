package dev.borich.agydroid.daemon.customizations.rules

import java.io.File

/**
 * Parsed rule information extracted from markdown and optional YAML frontmatter.
 */
data class ParsedRuleInfo(
    val trigger: RuleTrigger,
    val globs: List<String>,
    val description: String,
    val name: String?,
    val id: String?,
    val body: String
)

/**
 * Robust markdown frontmatter parser.
 * Implements NormalizeFrontmatterDescription regex from reverse engineered Jetski CLI
 * to prevent YAML syntax issues when descriptions contain colons.
 */
object FrontmatterParser {

    /**
     * Regex from reverse engineered Jetski workflowparse package:
     * Identifies unquoted description values containing colons and quotes them.
     */
    val NORMALIZE_DESCRIPTION_REGEX = Regex(
        """(?m)^([ \t]*description[ \t]*:[ \t]*)([^"'>|\-\[{\s\n][^\n\r]*(?::[ \t][^\n\r]*|:))\r?$"""
    )

    fun normalizeFrontmatterDescription(yaml: String): String {
        return NORMALIZE_DESCRIPTION_REGEX.replace(yaml) { mr ->
            val prefix = mr.groupValues[1]
            val rawValue = mr.groupValues[2].trimEnd()
            val escaped = rawValue.replace("\"", "\\\"")
            "$prefix\"$escaped\""
        }
    }

    fun stripYamlComment(line: String): String {
        var inSingleQuote = false
        var inDoubleQuote = false
        var isEscaped = false
        for (i in line.indices) {
            val c = line[i]
            if (isEscaped) {
                isEscaped = false
                continue
            }
            if (c == '\\' && inDoubleQuote) {
                isEscaped = true
                continue
            }
            if (c == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote
            } else if (c == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote
            } else if (c == '#' && !inSingleQuote && !inDoubleQuote) {
                return line.substring(0, i)
            }
        }
        return line
    }

    fun parse(rawMarkdown: String, defaultName: String? = null, defaultId: String? = null): ParsedRuleInfo {
        val cleanMarkdown = rawMarkdown.removePrefix("\uFEFF").trimStart('\r', '\n')
        val lines = cleanMarkdown.lines()

        if (lines.isEmpty() || lines[0].trim() != "---") {
            // Frontmatter missing -> default trigger is ALWAYS_ON
            return ParsedRuleInfo(
                trigger = RuleTrigger.ALWAYS_ON,
                globs = emptyList(),
                description = "",
                name = defaultName,
                id = defaultId,
                body = cleanMarkdown.trim()
            )
        }

        var closingIndex = -1
        for (i in 1 until lines.size) {
            val line = lines[i].trim()
            if (line == "---" || line == "...") {
                closingIndex = i
                break
            }
        }

        if (closingIndex == -1) {
            // Unclosed frontmatter -> treat entire file as body
            return ParsedRuleInfo(
                trigger = RuleTrigger.ALWAYS_ON,
                globs = emptyList(),
                description = "",
                name = defaultName,
                id = defaultId,
                body = cleanMarkdown.trim()
            )
        }

        val frontmatterLines = lines.subList(1, closingIndex)
        val bodyLines = lines.subList(closingIndex + 1, lines.size)
        val rawYaml = frontmatterLines.joinToString("\n")
        val body = bodyLines.joinToString("\n").trim()

        val normalizedYaml = normalizeFrontmatterDescription(rawYaml)
        val parsed = parseYamlLines(normalizedYaml)

        val trigger = when {
            parsed.trigger != null -> parsed.trigger
            parsed.globs.isNotEmpty() -> RuleTrigger.GLOB
            else -> RuleTrigger.ALWAYS_ON
        }

        return ParsedRuleInfo(
            trigger = trigger,
            globs = parsed.globs,
            description = parsed.description,
            name = parsed.name ?: defaultName,
            id = parsed.id ?: defaultId,
            body = body
        )
    }

    private data class IntermediateYaml(
        val trigger: RuleTrigger?,
        val globs: List<String>,
        val description: String,
        val name: String?,
        val id: String?
    )

    private fun parseYamlLines(yaml: String): IntermediateYaml {
        val lines = yaml.lines()
        var trigger: RuleTrigger? = null
        val globs = mutableListOf<String>()
        var description: String? = null
        var name: String? = null
        var id: String? = null

        var currentListKey: String? = null
        var blockScalarKey: String? = null
        val blockScalarLines = mutableListOf<String>()

        for (rawLine in lines) {
            val lineWithoutComment = stripYamlComment(rawLine)
            val trimmed = lineWithoutComment.trim()
            if (trimmed.isEmpty()) continue

            if (blockScalarKey != null) {
                if (rawLine.startsWith("  ") || rawLine.startsWith("\t")) {
                    blockScalarLines.add(lineWithoutComment.trim())
                    continue
                } else {
                    if (blockScalarKey == "description") {
                        description = blockScalarLines.joinToString(" ")
                    }
                    blockScalarKey = null
                    blockScalarLines.clear()
                }
            }

            if (currentListKey != null) {
                if (trimmed.startsWith("- ")) {
                    val item = unquote(trimmed.removePrefix("- ").trim())
                    if (currentListKey == "globs" && item.isNotEmpty()) {
                        globs.add(item)
                    }
                    continue
                } else if (rawLine.startsWith(" ") || rawLine.startsWith("\t")) {
                    continue
                } else {
                    currentListKey = null
                }
            }

            val colonIdx = lineWithoutComment.indexOf(':')
            if (colonIdx != -1) {
                val key = lineWithoutComment.substring(0, colonIdx).trim().lowercase()
                val value = lineWithoutComment.substring(colonIdx + 1).trim()

                when (key) {
                    "trigger" -> {
                        trigger = RuleTrigger.fromString(unquote(value))
                    }
                    "glob" -> {
                        val unquoted = unquote(value)
                        if (unquoted.isNotEmpty()) {
                            globs.add(unquoted)
                        }
                    }
                    "globs" -> {
                        if (value.startsWith("[") && value.endsWith("]")) {
                            val inner = value.substring(1, value.length - 1)
                            val items = inner.split(",")
                                .map { unquote(it.trim()) }
                                .filter { it.isNotEmpty() }
                            globs.addAll(items)
                        } else if (value.isEmpty()) {
                            currentListKey = "globs"
                        } else {
                            val unquoted = unquote(value)
                            if (unquoted.isNotEmpty()) {
                                globs.add(unquoted)
                            }
                        }
                    }
                    "description" -> {
                        if (value == "|" || value == ">") {
                            blockScalarKey = "description"
                            blockScalarLines.clear()
                        } else {
                            description = unquote(value)
                        }
                    }
                    "name" -> {
                        name = unquote(value)
                    }
                    "id" -> {
                        id = unquote(value)
                    }
                }
            }
        }

        if (blockScalarKey == "description") {
            description = blockScalarLines.joinToString(" ")
        }

        return IntermediateYaml(
            trigger = trigger,
            globs = globs.distinct(),
            description = description ?: "",
            name = name,
            id = id
        )
    }

    private fun unquote(str: String): String {
        val trimmed = str.trim()
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
            (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            if (trimmed.length >= 2) {
                val inner = trimmed.substring(1, trimmed.length - 1)
                return inner.replace("\\\"", "\"").replace("\\'", "'")
            }
        }
        return trimmed
    }

    fun parseRuleFile(
        file: File,
        category: DiscoveryCategory,
        priority: Int
    ): RuleCustomization {
        val content = file.readText(Charsets.UTF_8)
        val canonicalPath = file.canonicalFile.absolutePath
        val parsed = parse(content, defaultName = file.name, defaultId = canonicalPath)

        return RuleCustomization(
            id = parsed.id ?: canonicalPath,
            path = canonicalPath,
            name = parsed.name ?: file.name,
            trigger = parsed.trigger,
            globs = parsed.globs,
            description = parsed.description,
            content = parsed.body,
            category = category,
            priority = priority
        )
    }
}
