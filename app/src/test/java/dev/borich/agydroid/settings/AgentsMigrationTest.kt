package dev.borich.agydroid.settings

import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.buffer.BufferManager
import dev.borich.agydroid.daemon.AgyAccountManager
import dev.borich.agydroid.daemon.AgyProcessManager
import dev.borich.agydroid.daemon.NativeAgentEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AgentsMigrationTest {

    @Test
    fun testDefaultWorkspacesAcrossComponents() {
        val defaultSettings = AppSettings()
        assertEquals("/agents", defaultSettings.defaultWorkspace)
        assertEquals(listOf("/agents", "/agents/projects", "/data/local/tmp", "/sdcard"), defaultSettings.recentWorkspaces)

        assertEquals("/agents/.gemini/oauth_creds.json", AgyAccountManager.HOST_OAUTH_PATH)
        assertEquals("/agents/.gemini/google_accounts.json", AgyAccountManager.HOST_ACCOUNTS_PATH)
        assertEquals("/sdcard/.gemini/oauth_creds.json", AgyAccountManager.FALLBACK_HOST_OAUTH_PATH)
        assertEquals("/sdcard/.gemini/google_accounts.json", AgyAccountManager.FALLBACK_HOST_ACCOUNTS_PATH)
    }

    @Test
    fun testBufferManagerPopularFolders() {
        val bufferManager = BufferManager()
        val popular = bufferManager.getPopularFolders()
        assertTrue(popular.contains("/agents"))
        assertTrue(popular.contains("/agents/projects"))
        assertTrue(popular.contains("/agents/Pictures"))
        assertTrue(popular.contains("/agents/Download"))
        // Legacy fallback retained
        assertTrue(popular.contains("/sdcard/Download"))
    }

    @Test
    fun testBufferManagerRegexMatchesAgentsDirectory() {
        val regex = Regex("""(?<![\w/])(/(?:agents|data|sdcard|storage|tmp)[a-zA-Z0-9_\-./]+[a-zA-Z0-9_\-])""")
        val sampleText = "Created file at /agents/projects/myapp/index.js and /data/local/tmp/run.sh"
        val matches = regex.findAll(sampleText).map { it.groupValues[1] }.toList()

        assertEquals(2, matches.size)
        assertEquals("/agents/projects/myapp/index.js", matches[0])
        assertEquals("/data/local/tmp/run.sh", matches[1])
    }

    @Test
    fun testGeminiRulesManagerProjectDefault() {
        val projectFile = GeminiRulesManager.getProjectFile("")
        assertEquals("/agents/GEMINI.md", projectFile.absolutePath)

        val globalTemplate = GeminiRulesManager.getDefaultTemplate(GeminiRulesManager.TargetScope.GLOBAL)
        assertTrue(globalTemplate.contains("/agents"))
    }

    @Test
    fun testEnsureAgentsDirectorySafeExecution() {
        val dir = AgyApplication.ensureAgentsDirectory(null)
        assertNotNull(dir)
        assertTrue(dir.path.contains("agents"))
    }
}
