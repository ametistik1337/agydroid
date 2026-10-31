package dev.borich.agydroid.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import java.util.regex.Pattern

object CodeHighlighter {

    // Syntax Palette (VS Code / Dark Modern inspired)
    val COLOR_KEYWORD = Color(0xFF38BDF8)    // Sky Blue (fun, val, def, class, return...)
    val COLOR_CONTROL = Color(0xFFC084FC)    // Purple (if, else, while, for, match, try...)
    val COLOR_STRING = Color(0xFFFBBF24)     // Warm Amber ("hello", 'x')
    val COLOR_NUMBER = Color(0xFF34D399)     // Emerald (42, 3.14, 0xFF)
    val COLOR_COMMENT = Color(0xFF64748B)    // Slate / Muted (// comment, # comment)
    val COLOR_TYPE = Color(0xFF2DD4BF)       // Teal (String, Int, Boolean, Option...)
    val COLOR_FUNCTION = Color(0xFFFDE047)   // Yellow (foo(), println()...)
    val COLOR_ANNOTATION = Color(0xFFA855F7) // Purple/Magenta (@Composable, #[]...)
    val COLOR_OPERATOR = Color(0xFF94A3B8)   // Slate (->, =>, ::, =, +...)
    val COLOR_DEFAULT = Color(0xFFE2E8F0)    // Off-white / light slate

    private val KEYWORDS = setOf(
        // Kotlin / Java
        "fun", "val", "var", "class", "interface", "object", "package", "import", "return",
        "throw", "is", "as", "in", "out", "by", "lazy", "suspend", "override", "private",
        "protected", "public", "internal", "companion", "data", "sealed", "open", "abstract",
        "lateinit", "const", "typealias", "enum", "annotation", "it", "new", "this", "super",
        "static", "final", "void",
        // Python
        "def", "from", "with", "yield", "lambda", "pass", "raise", "except", "global", "nonlocal",
        "self", "cls",
        // Rust
        "fn", "let", "mut", "struct", "trait", "impl", "pub", "use", "mod", "where", "type",
        "crate", "ref", "move",
        // JS / TS
        "function", "const", "export", "default", "typeof", "instanceof", "async", "await",
        "undefined",
        // Go
        "func", "chan", "defer", "go",
        // Shell
        "echo", "export", "source", "local", "exit"
    )

    private val CONTROL_KEYWORDS = setOf(
        "if", "else", "elif", "when", "for", "while", "do", "loop", "match", "case", "switch",
        "break", "continue", "try", "catch", "finally", "then", "fi", "done", "esac"
    )

    private val LITERALS = setOf(
        "true", "false", "null", "nil", "None", "True", "False", "Some", "Ok", "Err"
    )

    // Precompiled Regexes
    private val PATTERN_COMMENT = Pattern.compile("(//.*)|(/\\*[\\s\\S]*?\\*/)|(#.*)|(--.*)")
    private val PATTERN_STRING = Pattern.compile("(\"\"\"[\\s\\S]*?\"\"\")|('''[\\s\\S]*?''')|(\"([^\"\\\\]|\\\\.)*\")|('([^'\\\\]|\\\\.)*')|(`([^`\\\\]|\\\\.)*`)")
    private val PATTERN_ANNOTATION = Pattern.compile("(@[a-zA-Z_][a-zA-Z0-9_]*)|(#\\[[^\\]]*\\])")
    private val PATTERN_NUMBER = Pattern.compile("\\b(0x[0-9a-fA-F_]+|0b[01_]+|\\d+[\\d_]*(\\.[\\d_]+)?([eE][+-]?\\d+)?([fFLluU]|ms|s)?)\\b")
    private val PATTERN_FUNC = Pattern.compile("\\b([a-zA-Z_][a-zA-Z0-9_]*)\\s*(?=\\()")
    private val PATTERN_WORD = Pattern.compile("\\b[a-zA-Z_][a-zA-Z0-9_]*\\b")
    private val PATTERN_OPERATOR = Pattern.compile("(->|=>|::|\\+=|-=|\\*=|/=|==|!=|<=|>=|&&|\\|\\||\\?|:)")

    private data class Span(val start: Int, val end: Int, val style: SpanStyle)

    fun highlight(code: String, language: String): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")

        val spans = mutableListOf<Span>()
        val protectedRanges = BooleanArray(code.length)

        // 1. Match Comments (highest priority)
        val commentMatcher = PATTERN_COMMENT.matcher(code)
        while (commentMatcher.find()) {
            val start = commentMatcher.start()
            val end = commentMatcher.end()
            spans.add(Span(start, end, SpanStyle(color = COLOR_COMMENT, fontStyle = FontStyle.Italic)))
            for (i in start until end) protectedRanges[i] = true
        }

        // 2. Match Strings
        val stringMatcher = PATTERN_STRING.matcher(code)
        while (stringMatcher.find()) {
            val start = stringMatcher.start()
            val end = stringMatcher.end()
            if (!protectedRanges[start]) {
                spans.add(Span(start, end, SpanStyle(color = COLOR_STRING)))
                for (i in start until end) protectedRanges[i] = true
            }
        }

        // 3. Match Annotations (@Composable, #[derive])
        val annMatcher = PATTERN_ANNOTATION.matcher(code)
        while (annMatcher.find()) {
            val start = annMatcher.start()
            val end = annMatcher.end()
            if (!protectedRanges[start]) {
                spans.add(Span(start, end, SpanStyle(color = COLOR_ANNOTATION, fontWeight = FontWeight.SemiBold)))
                for (i in start until end) protectedRanges[i] = true
            }
        }

        // 4. Match Numbers
        val numMatcher = PATTERN_NUMBER.matcher(code)
        while (numMatcher.find()) {
            val start = numMatcher.start()
            val end = numMatcher.end()
            if (!protectedRanges[start]) {
                spans.add(Span(start, end, SpanStyle(color = COLOR_NUMBER)))
                for (i in start until end) protectedRanges[i] = true
            }
        }

        // 5. Match Functions (word immediately before '(')
        val funcMatcher = PATTERN_FUNC.matcher(code)
        while (funcMatcher.find()) {
            val start = funcMatcher.start(1)
            val end = funcMatcher.end(1)
            if (start != -1 && !protectedRanges[start]) {
                val word = code.substring(start, end)
                if (word !in KEYWORDS && word !in CONTROL_KEYWORDS) {
                    spans.add(Span(start, end, SpanStyle(color = COLOR_FUNCTION)))
                    for (i in start until end) protectedRanges[i] = true
                }
            }
        }

        // 6. Match Words (Keywords, Types, Literals)
        val wordMatcher = PATTERN_WORD.matcher(code)
        while (wordMatcher.find()) {
            val start = wordMatcher.start()
            val end = wordMatcher.end()
            if (!protectedRanges[start]) {
                val word = code.substring(start, end)
                when {
                    word in CONTROL_KEYWORDS -> {
                        spans.add(Span(start, end, SpanStyle(color = COLOR_CONTROL, fontWeight = FontWeight.Bold)))
                        for (i in start until end) protectedRanges[i] = true
                    }
                    word in KEYWORDS -> {
                        spans.add(Span(start, end, SpanStyle(color = COLOR_KEYWORD, fontWeight = FontWeight.SemiBold)))
                        for (i in start until end) protectedRanges[i] = true
                    }
                    word in LITERALS -> {
                        spans.add(Span(start, end, SpanStyle(color = COLOR_KEYWORD, fontWeight = FontWeight.Bold)))
                        for (i in start until end) protectedRanges[i] = true
                    }
                    // Types & Classes start with uppercase letter
                    word[0].isUpperCase() -> {
                        spans.add(Span(start, end, SpanStyle(color = COLOR_TYPE, fontWeight = FontWeight.Medium)))
                        for (i in start until end) protectedRanges[i] = true
                    }
                }
            }
        }

        // 7. Match Operators
        val opMatcher = PATTERN_OPERATOR.matcher(code)
        while (opMatcher.find()) {
            val start = opMatcher.start()
            val end = opMatcher.end()
            if (!protectedRanges[start]) {
                spans.add(Span(start, end, SpanStyle(color = COLOR_OPERATOR)))
            }
        }

        // Build AnnotatedString
        return buildAnnotatedString {
            append(code)
            for (span in spans) {
                addStyle(span.style, span.start, span.end)
            }
        }
    }
}
