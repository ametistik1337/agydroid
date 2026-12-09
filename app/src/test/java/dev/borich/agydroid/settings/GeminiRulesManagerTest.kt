package dev.borich.agydroid.settings

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class GeminiRulesManagerTest {

    private lateinit var tempDir: File
    private lateinit var workspaceDir: File

    @Before
    fun setUp() {
        tempDir = File.createTempFile("gemini_global_test_", "")
        tempDir.delete()
        tempDir.mkdirs()

        workspaceDir = File.createTempFile("gemini_ws_test_", "")
        workspaceDir.delete()
        workspaceDir.mkdirs()

        GeminiRulesManager.customGlobalDir = tempDir
    }

    @After
    fun tearDown() {
        GeminiRulesManager.customGlobalDir = null
        tempDir.deleteRecursively()
        workspaceDir.deleteRecursively()
    }

    @Test
    fun testFilePathsResolution() {
        val globalFile = GeminiRulesManager.getGlobalFile()
        assertEquals(File(tempDir, "GEMINI.md").absolutePath, globalFile.absolutePath)

        val projectFile = GeminiRulesManager.getProjectFile(workspaceDir.absolutePath)
        assertEquals(File(workspaceDir, "GEMINI.md").absolutePath, projectFile.absolutePath)
    }

    @Test
    fun testNonExistentFileReturnsEmptyAndFalse() {
        assertFalse(GeminiRulesManager.fileExists(GeminiRulesManager.TargetScope.GLOBAL))
        assertFalse(GeminiRulesManager.fileExists(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath))

        assertEquals("", GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.GLOBAL))
        assertEquals("", GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath))

        val info = GeminiRulesManager.getFileInfo(GeminiRulesManager.TargetScope.GLOBAL)
        assertFalse(info.exists)
        assertEquals(0L, info.sizeBytes)
        assertEquals(0, info.lineCount)
    }

    @Test
    fun testSaveAndLoadGlobalFile() {
        val sampleText = "# Global Instructions\n- Instruction 1\n- Instruction 2"
        val result = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, sampleText)

        assertTrue(result.isSuccess)
        val file = result.getOrThrow()
        assertTrue(file.exists())

        assertTrue(GeminiRulesManager.fileExists(GeminiRulesManager.TargetScope.GLOBAL))
        val loaded = GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.GLOBAL)
        assertEquals(sampleText, loaded)

        val info = GeminiRulesManager.getFileInfo(GeminiRulesManager.TargetScope.GLOBAL)
        assertTrue(info.exists)
        assertEquals(sampleText.toByteArray(Charsets.UTF_8).size.toLong(), info.sizeBytes)
        assertEquals(3, info.lineCount)
    }

    @Test
    fun testSaveAndLoadProjectFile() {
        val sampleText = "# Project Rules\nLine 1\nLine 2\nLine 3\nLine 4"
        val result = GeminiRulesManager.saveContent(
            GeminiRulesManager.TargetScope.PROJECT,
            sampleText,
            workspaceDir.absolutePath
        )

        assertTrue(result.isSuccess)
        assertTrue(GeminiRulesManager.fileExists(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath))

        val loaded = GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertEquals(sampleText, loaded)

        val info = GeminiRulesManager.getFileInfo(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertTrue(info.exists)
        assertEquals(5, info.lineCount)
    }

    @Test
    fun testDefaultTemplatesNonEmpty() {
        val globalTmpl = GeminiRulesManager.getDefaultTemplate(GeminiRulesManager.TargetScope.GLOBAL)
        assertTrue(globalTmpl.contains("GEMINI.md"))
        assertTrue(globalTmpl.contains("Глобальные инструкции"))

        val projTmpl = GeminiRulesManager.getDefaultTemplate(
            GeminiRulesManager.TargetScope.PROJECT,
            "/home/user/projects/CoolApp"
        )
        assertTrue(projTmpl.contains("CoolApp"))
        assertTrue(projTmpl.contains("Руководство проекта"))
    }

    @Test
    fun testOverwritingExistingContent() {
        val initialText = "First version"
        GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, initialText)
        assertEquals(initialText, GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.GLOBAL))

        val updatedText = "Updated version with more details"
        val saveResult = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, updatedText)
        assertTrue(saveResult.isSuccess)
        assertEquals(updatedText, GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.GLOBAL))
    }

    @Test
    fun testExceedingMaxSizeReturnsFailure() {
        val giantContent = "a".repeat(GeminiRulesManager.MAX_FILE_SIZE_BYTES + 1024)
        val result = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, giantContent)
        assertTrue(result.isFailure)
    }

    @Test
    fun testNestedDirectoriesCreatedOnSave() {
        val nestedWorkspace = File(workspaceDir, "nested/sub/dir")
        assertFalse(nestedWorkspace.exists())

        val content = "# Nested GEMINI.md\nContent here"
        val res = GeminiRulesManager.saveContent(
            GeminiRulesManager.TargetScope.PROJECT,
            content,
            nestedWorkspace.absolutePath
        )

        assertTrue(res.isSuccess)
        val file = res.getOrThrow()
        assertTrue(file.exists())
        assertEquals(content, GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, nestedWorkspace.absolutePath))
    }

    @Test
    fun testSpecialCharactersAndUtf8Preservation() {
        val complexMarkdown = """
# Инженерный гайд (GEMINI.md)
| Таблица | Значение |
|---|---|
| Строка 1 | Привет, мир! Тест UTF-8 |
| Символы | -> <- # @ $ % ^ & * ( ) _ + |

```kotlin
fun test() {
    println("Проверка кода: " + "OK")
}
```
""".trimIndent()

        val saveRes = GeminiRulesManager.saveContent(
            GeminiRulesManager.TargetScope.PROJECT,
            complexMarkdown,
            workspaceDir.absolutePath
        )
        assertTrue(saveRes.isSuccess)

        val loaded = GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertEquals(complexMarkdown, loaded)
    }

    @Test
    fun testEmptyFileSaveAndLoad() {
        val result = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.PROJECT, "", workspaceDir.absolutePath)
        assertTrue(result.isSuccess)
        val file = result.getOrThrow()
        assertTrue(file.exists())
        assertEquals(0L, file.length())

        assertTrue(GeminiRulesManager.fileExists(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath))
        val loaded = GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertEquals("", loaded)

        val info = GeminiRulesManager.getFileInfo(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertTrue(info.exists)
        assertEquals(0L, info.sizeBytes)
        assertEquals(0, info.lineCount)
    }

    @Test
    fun testAtomicWriteCleansUpAllTempFiles() {
        for (i in 1..5) {
            val res = GeminiRulesManager.saveContent(
                GeminiRulesManager.TargetScope.GLOBAL,
                "Content round $i"
            )
            assertTrue(res.isSuccess)
        }

        val danglingTmps = tempDir.listFiles { f -> f.name.endsWith(".tmp") }
        assertTrue("No temporary .tmp files must remain after saves", danglingTmps == null || danglingTmps.isEmpty())
    }

    @Test
    fun testExact5MBBoundary() {
        val exact5MB = ByteArray(GeminiRulesManager.MAX_FILE_SIZE_BYTES) { 'x'.code.toByte() }.toString(Charsets.UTF_8)
        val okResult = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, exact5MB)
        assertTrue("Exact 5MB must succeed", okResult.isSuccess)

        val over5MB = exact5MB + "!"
        val failResult = GeminiRulesManager.saveContent(GeminiRulesManager.TargetScope.GLOBAL, over5MB)
        assertTrue("5MB + 1 byte must fail", failResult.isFailure)
    }

    @Test
    fun testWorkspacePathVariations() {
        val pathWithSlash = "/storage/emulated/0/my_project/"
        val projFile1 = GeminiRulesManager.getProjectFile(pathWithSlash)
        assertEquals("/storage/emulated/0/my_project/GEMINI.md", projFile1.absolutePath)

        val blankPath = "   "
        val projFile2 = GeminiRulesManager.getProjectFile(blankPath)
        assertEquals("/agents/GEMINI.md", projFile2.absolutePath)
    }

    @Test
    fun testConcurrentSavesDoNotCorrupt() {
        val threads = (1..10).map { id ->
            Thread {
                GeminiRulesManager.saveContent(
                    GeminiRulesManager.TargetScope.PROJECT,
                    "Concurrent content from worker $id",
                    workspaceDir.absolutePath
                )
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        val target = GeminiRulesManager.getProjectFile(workspaceDir.absolutePath)
        assertTrue(target.exists())
        val content = GeminiRulesManager.loadContent(GeminiRulesManager.TargetScope.PROJECT, workspaceDir.absolutePath)
        assertTrue(content.startsWith("Concurrent content from worker "))

        val tmps = workspaceDir.listFiles { f -> f.name.contains(".tmp") }
        assertTrue("No dangling temp files on concurrent writes", tmps == null || tmps.isEmpty())
    }

    @Test
    fun testSlashCommandsRegistration() {
        val geminiCmd = dev.borich.agydroid.model.SlashCommands.find("/gemini")
        assertTrue(geminiCmd != null)
        assertTrue(geminiCmd!!.isInstant)
        assertEquals("/gemini", geminiCmd.command)

        val instructionsAlias = dev.borich.agydroid.model.SlashCommands.find("/instructions")
        assertEquals(geminiCmd, instructionsAlias)

        val rulesAlias = dev.borich.agydroid.model.SlashCommands.find("/rules")
        assertEquals(geminiCmd, rulesAlias)

        val filtered = dev.borich.agydroid.model.SlashCommands.filter("/gem")
        assertTrue(filtered.any { it.command == "/gemini" })
    }
}
