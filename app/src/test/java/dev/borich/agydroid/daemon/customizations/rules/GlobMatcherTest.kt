package dev.borich.agydroid.daemon.customizations.rules

import org.junit.Assert.*
import org.junit.Test

class GlobMatcherTest {

    @Test
    fun testBasenameMatching() {
        // Pattern without slash matches filename in any subdirectory
        assertTrue(GlobMatcher.matches("src/main.rs", "*.rs"))
        assertTrue(GlobMatcher.matches("app/src/main/java/Main.kt", "*.kt"))
        assertFalse(GlobMatcher.matches("src/main.rs", "*.kt"))
    }

    @Test
    fun testRecursiveDirectoryMatching() {
        assertTrue(GlobMatcher.matches("src/models/user.ts", "**/*.ts"))
        assertTrue(GlobMatcher.matches("user.ts", "**/*.ts"))
        assertTrue(GlobMatcher.matches("a/b/c/d/test.py", "**/*.py"))
        assertFalse(GlobMatcher.matches("src/models/user.js", "**/*.ts"))
    }

    @Test
    fun testSingleDirectoryWildcard() {
        assertTrue(GlobMatcher.matches("src/main.rs", "src/*.rs"))
        assertFalse(GlobMatcher.matches("src/sub/main.rs", "src/*.rs"))
    }

    @Test
    fun testSuffixMatching() {
        assertTrue(GlobMatcher.matches("/home/user/project/src/main.rs", "src/main.rs"))
        assertTrue(GlobMatcher.matches("src/main.rs", "src/main.rs"))
        assertFalse(GlobMatcher.matches("/home/user/project/test/main.rs", "src/main.rs"))
    }

    @Test
    fun testQuestionMarkWildcard() {
        assertTrue(GlobMatcher.matches("file1.txt", "file?.txt"))
        assertTrue(GlobMatcher.matches("fileA.txt", "file?.txt"))
        assertFalse(GlobMatcher.matches("file12.txt", "file?.txt"))
    }

    @Test
    fun testBraceExpansion() {
        assertTrue(GlobMatcher.matches("index.ts", "*.{ts,js}"))
        assertTrue(GlobMatcher.matches("index.js", "*.{ts,js}"))
        assertFalse(GlobMatcher.matches("index.py", "*.{ts,js}"))
    }

    @Test
    fun testWindowsBackslashNormalization() {
        assertTrue(GlobMatcher.matches("src\\models\\user.ts", "**/*.ts"))
        assertTrue(GlobMatcher.matches("src\\models\\user.ts", "src/models/*.ts"))
    }

    @Test
    fun testMatchesAny() {
        val patterns = listOf("*.kt", "*.java", "src/**/*.rs")
        assertTrue(GlobMatcher.matchesAny("App.kt", patterns))
        assertTrue(GlobMatcher.matchesAny("src/core/engine.rs", patterns))
        assertFalse(GlobMatcher.matchesAny("styles.css", patterns))
    }

    @Test
    fun testRelativePathWithWildcardMatching() {
        assertTrue(GlobMatcher.matches("/home/user/project/src/main.rs", "src/*.rs"))
        assertTrue(GlobMatcher.matches("src/main.rs", "src/*.rs"))
        assertFalse(GlobMatcher.matches("/home/user/project/test/main.rs", "src/*.rs"))
        assertTrue(GlobMatcher.matches("/repo/app/src/main/Main.kt", "app/src/**/*.kt"))
    }

    @Test
    fun testLiteralCommaOutsideBraces() {
        assertTrue(GlobMatcher.matches("file,1.txt", "file,1.txt"))
        assertFalse(GlobMatcher.matches("file|1.txt", "file,1.txt"))
    }

    @Test
    fun testNegatedCharacterClass() {
        assertTrue(GlobMatcher.matches("fileA.txt", "file[!0-9].txt"))
        assertFalse(GlobMatcher.matches("file5.txt", "file[!0-9].txt"))
    }
}
