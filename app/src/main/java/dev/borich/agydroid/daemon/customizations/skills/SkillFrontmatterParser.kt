package dev.borich.agydroid.daemon.customizations.skills

/**
 * Парсер Frontmatter SKILL.md со встроенной нормализацией неэкранированных двоеточий в description.
 * Реализован по спецификации реверса google3/third_party/jetski/cortex/utils/workflowparse.
 */
object SkillFrontmatterParser {

    /**
     * Регулярное выражение реверса agy для обнаружения неэкранированных значений description: с двоеточиями:
     * (?m)^([ \t]*description[ \t]*:[ \t]*)([^"'>|\-[{\s\n][^\n\r]*(?::[ \t][^\n\r]*|:))\r?$
     */
    private val DESCRIPTION_COLON_REGEX = Regex(
        """(?m)^([ \t]*description[ \t]*:[ \t]*)([^"'>|\-\[{\s\n][^\n\r]*(?::[ \t][^\n\r]*|:))\r?$"""
    )

    private val FRONTMATTER_OPEN_REGEX = Regex("""\A(?:[ \t\r\n]*\uFEFF?)?---\s*(?:\r?\n)""")
    private val FRONTMATTER_CLOSE_REGEX = Regex("""(?m)^(?:---|\.\.\.)\s*(?:\r?\n|\z)""")

    data class ParsedFrontmatter(
        val name: String?,
        val description: String,
        val disableModelInvocation: Boolean,
        val disableSlashCommand: Boolean,
        val body: String,
        val rawFrontmatter: String?
    )

    /**
     * Нормализация неэкранированных двоеточий в description перед парсингом.
     * Защищает от сбоев парсера при значениях вида:
     * `description: Tool: does something: and more` -> `description: "Tool: does something: and more"`
     */
    fun normalizeFrontmatterDescription(text: String): String {
        return DESCRIPTION_COLON_REGEX.replace(text) { match ->
            val prefix = match.groupValues[1]
            val value = match.groupValues[2].trimEnd()
            // Экранируем существующие кавычки и обратные слэши для валидного YAML скаляра
            val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
            """$prefix"$escaped""""
        }
    }

    /**
     * Удаление комментариев YAML (# comment) вне строковых литералов.
     */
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

    /**
     * Парсинг полного содержимого SKILL.md.
     * @param rawContent Сырое содержимое файла SKILL.md.
     * @param defaultName Имя по умолчанию (обычно имя папки со скиллом), если поле name отсутствует в frontmatter.
     */
    fun parse(rawContent: String, defaultName: String = ""): ParsedFrontmatter {
        val cleanContent = rawContent.removePrefix("\uFEFF")
        val openMatch = FRONTMATTER_OPEN_REGEX.find(cleanContent)

        if (openMatch == null) {
            // Frontmatter отсутствует — весь файл является инструкцией
            return ParsedFrontmatter(
                name = defaultName.ifBlank { null },
                description = "",
                disableModelInvocation = false,
                disableSlashCommand = false,
                body = cleanContent.trim(),
                rawFrontmatter = null
            )
        }

        val frontmatterStartIndex = openMatch.range.last + 1
        val afterOpen = cleanContent.substring(frontmatterStartIndex)
        val closeMatch = FRONTMATTER_CLOSE_REGEX.find(afterOpen)

        if (closeMatch == null) {
            // Закрывающий маркер --- или ... не найден
            return ParsedFrontmatter(
                name = defaultName.ifBlank { null },
                description = "",
                disableModelInvocation = false,
                disableSlashCommand = false,
                body = cleanContent.trim(),
                rawFrontmatter = null
            )
        }

        val rawFrontmatter = afterOpen.substring(0, closeMatch.range.first)
        val body = afterOpen.substring(closeMatch.range.last + 1).trim()

        val normalizedFrontmatter = normalizeFrontmatterDescription(rawFrontmatter)
        val parsedFields = parseYamlFields(normalizedFrontmatter)

        val name = parsedFields["name"]?.ifBlank { null } ?: defaultName.ifBlank { null }
        val description = parsedFields["description"] ?: ""
        val disableModelInvocation = parseBoolean(
            parsedFields["disable-model-invocation"]
                ?: parsedFields["disable_model_invocation"]
                ?: parsedFields["disablemodelinvocation"]
        )
        val disableSlashCommand = parseBoolean(
            parsedFields["disable-slash-command"]
                ?: parsedFields["disable_slash_command"]
                ?: parsedFields["disableslashcommand"]
        )

        return ParsedFrontmatter(
            name = name,
            description = description,
            disableModelInvocation = disableModelInvocation,
            disableSlashCommand = disableSlashCommand,
            body = body,
            rawFrontmatter = rawFrontmatter
        )
    }

    private fun parseBoolean(value: String?): Boolean {
        if (value == null) return false
        val clean = value.trim().lowercase().removeSurrounding("\"").removeSurrounding("'")
        return clean == "true" || clean == "yes" || clean == "1" || clean == "on"
    }

    private fun parseYamlFields(yamlText: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val lines = yamlText.lines()
        var currentKey: String? = null
        val multiLineBuilder = StringBuilder()
        var isBlockScalar = false
        var isFoldedBlock = false
        var blockIndent = -1
        var isPlainContinuation = false

        fun flushCurrent() {
            if (currentKey != null) {
                result[currentKey!!] = multiLineBuilder.toString().trim()
            }
            currentKey = null
            isBlockScalar = false
            isFoldedBlock = false
            isPlainContinuation = false
            blockIndent = -1
            multiLineBuilder.clear()
        }

        for (rawLine in lines) {
            val lineWithoutComment = stripYamlComment(rawLine)
            val trimmed = lineWithoutComment.trim()

            // 1. Если мы находимся внутри блочного скаляра (| или >)
            if (isBlockScalar) {
                val leadingSpaces = rawLine.takeWhile { it == ' ' || it == '\t' }.length
                if (trimmed.isEmpty()) {
                    multiLineBuilder.append("\n")
                    continue
                }
                if (blockIndent == -1) {
                    blockIndent = leadingSpaces
                }
                if (leadingSpaces >= blockIndent) {
                    val lineContent = if (rawLine.length >= blockIndent) rawLine.substring(blockIndent) else trimmed
                    if (isFoldedBlock) {
                        if (multiLineBuilder.isNotEmpty()) {
                            if (!multiLineBuilder.endsWith("\n")) {
                                multiLineBuilder.append(" ")
                            }
                        }
                    } else {
                        if (multiLineBuilder.isNotEmpty()) {
                            multiLineBuilder.append("\n")
                        }
                    }
                    multiLineBuilder.append(lineContent)
                    continue
                } else {
                    // Конец блочного скаляра
                    flushCurrent()
                }
            }

            // 2. Если мы собираем обычный многострочный plain скаляр (с отступами)
            if (isPlainContinuation) {
                val isIndented = rawLine.startsWith(" ") || rawLine.startsWith("\t")
                if (isIndented && trimmed.isNotEmpty()) {
                    if (multiLineBuilder.isNotEmpty()) {
                        multiLineBuilder.append(" ")
                    }
                    multiLineBuilder.append(trimmed)
                    continue
                } else if (trimmed.isEmpty()) {
                    continue
                } else {
                    // Конец plain continuation строки
                    flushCurrent()
                }
            }

            if (trimmed.isEmpty()) {
                continue
            }

            // Проверяем наличие ключа YAML (ключ начинается без отступа или имеет вид key:)
            val colonIndex = lineWithoutComment.indexOf(':')
            if (colonIndex > 0) {
                val key = lineWithoutComment.substring(0, colonIndex).trim().lowercase()
                val rawValue = lineWithoutComment.substring(colonIndex + 1).trim()

                flushCurrent()
                currentKey = key

                if (rawValue == "|" || rawValue == "|-" || rawValue == "|+" ||
                    rawValue == ">" || rawValue == ">-" || rawValue == ">+"
                ) {
                    isBlockScalar = true
                    isFoldedBlock = rawValue.startsWith(">")
                    blockIndent = -1
                } else if (rawValue.isEmpty()) {
                    // Значение начинается со следующей строки с отступом (plain скаляр или блок)
                    isPlainContinuation = true
                } else {
                    val cleaned = cleanScalarValue(rawValue)
                    multiLineBuilder.append(cleaned)
                    // Если значение не в кавычках, следующие строки с отступом могут быть продолжением
                    val wasQuoted = (rawValue.startsWith("\"") && rawValue.endsWith("\"")) ||
                            (rawValue.startsWith("'") && rawValue.endsWith("'"))
                    if (!wasQuoted) {
                        isPlainContinuation = true
                    } else {
                        flushCurrent()
                    }
                }
            } else if (isPlainContinuation && trimmed.isNotEmpty()) {
                if (multiLineBuilder.isNotEmpty()) {
                    multiLineBuilder.append(" ")
                }
                multiLineBuilder.append(trimmed)
            }
        }

        flushCurrent()
        return result
    }

    private fun cleanScalarValue(raw: String): String {
        var str = raw.trim()
        if (str.startsWith("\"") && str.endsWith("\"") && str.length >= 2) {
            str = str.substring(1, str.length - 1)
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\t", "\t")
                .replace("\\\\", "\\")
        } else if (str.startsWith("'") && str.endsWith("'") && str.length >= 2) {
            str = str.substring(1, str.length - 1).replace("''", "'")
        }
        return str
    }
}
