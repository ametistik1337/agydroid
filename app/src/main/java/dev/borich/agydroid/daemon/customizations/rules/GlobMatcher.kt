package dev.borich.agydroid.daemon.customizations.rules

/**
 * Glob pattern matching engine supporting standard wildcard matching:
 * - `*` matches any characters within a single path segment (non-slash)
 * - `**` matches zero or more path segments recursively
 * - `?` matches a single character (non-slash)
 * - `{a,b}` matches either pattern
 * - `[abc]` matches character class
 * - Basename matching if pattern contains no slash
 */
object GlobMatcher {

    private val regexCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    fun matches(path: String, pattern: String): Boolean {
        if (pattern.isBlank() || path.isBlank()) return false
        val normalizedPath = normalize(path)
        val normalizedPattern = normalize(pattern)

        // Basename matching: if the pattern contains no slash, check matching against filename
        if (!normalizedPattern.contains('/')) {
            val filename = normalizedPath.substringAfterLast('/')
            val regex = getOrCreateRegex(normalizedPattern, allowLeadingDirs = false)
            if (regex.matches(filename)) return true
        }

        // Full path matching
        val fullRegex = getOrCreateRegex(normalizedPattern, allowLeadingDirs = false)
        if (fullRegex.matches(normalizedPath)) return true

        // Relative path suffix matching: if pattern is "src/*.rs", match against ".../src/main.rs"
        if (!normalizedPattern.startsWith("**/") && !normalizedPattern.startsWith("/")) {
            val suffixRegex = getOrCreateRegex(normalizedPattern, allowLeadingDirs = true)
            if (suffixRegex.matches(normalizedPath)) return true
        }

        return false
    }

    fun matchesAny(path: String, patterns: Collection<String>): Boolean {
        return patterns.any { matches(path, it) }
    }

    private fun normalize(p: String): String {
        return p.replace('\\', '/').trim().trimStart('/')
    }

    private fun getOrCreateRegex(glob: String, allowLeadingDirs: Boolean): Regex {
        val cacheKey = if (allowLeadingDirs) "lead:$glob" else "exact:$glob"
        return regexCache.computeIfAbsent(cacheKey) { globToRegex(glob, allowLeadingDirs) }
    }

    private fun globToRegex(glob: String, allowLeadingDirs: Boolean): Regex {
        val sb = StringBuilder()
        if (allowLeadingDirs) {
            sb.append("^(?:.*/)?")
        } else {
            sb.append("^")
        }

        var i = 0
        val len = glob.length
        var braceDepth = 0

        while (i < len) {
            when (val c = glob[i]) {
                '*' -> {
                    if (i + 1 < len && glob[i + 1] == '*') {
                        i++
                        if (i + 1 < len && glob[i + 1] == '/') {
                            i++
                            sb.append("(?:.*/)?")
                        } else {
                            sb.append(".*")
                        }
                    } else {
                        sb.append("[^/]*")
                    }
                }
                '?' -> sb.append("[^/]")
                '.' -> sb.append("\\.")
                '\\' -> {
                    if (i + 1 < len) {
                        i++
                        sb.append(Regex.escape(glob[i].toString()))
                    } else {
                        sb.append("\\\\")
                    }
                }
                '{' -> {
                    braceDepth++
                    sb.append("(?:")
                }
                '}' -> {
                    if (braceDepth > 0) braceDepth--
                    sb.append(")")
                }
                ',' -> {
                    if (braceDepth > 0) {
                        sb.append("|")
                    } else {
                        sb.append(",")
                    }
                }
                '+', '(', ')', '^', '$', '|' -> {
                    sb.append("\\").append(c)
                }
                '[' -> {
                    val close = glob.indexOf(']', i + 1)
                    if (close != -1) {
                        val inner = glob.substring(i + 1, close)
                        if (inner.startsWith("!")) {
                            sb.append("[^").append(inner.substring(1)).append("]")
                        } else {
                            sb.append("[").append(inner).append("]")
                        }
                        i = close
                    } else {
                        sb.append("\\[")
                    }
                }
                else -> sb.append(c)
            }
            i++
        }
        sb.append("$")
        return Regex(sb.toString())
    }
}
