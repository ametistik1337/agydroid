package dev.borich.agydroid.daemon.customizations.rules

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileTraversalTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        VcsRootCache.clear()
        tempRoot = Files.createTempDirectory("file_traversal_test").toFile()
    }

    @Test
    fun testVcsRootCache_detectsGitDir() {
        val repo = File(tempRoot, "my_repo").apply { mkdirs() }
        val gitDir = File(repo, ".git").apply { mkdirs() }
        val subDir = File(repo, "src/main/kotlin").apply { mkdirs() }

        val root = VcsRootCache.getVcsAndRepoRootCached(subDir)
        assertNotNull(root)
        assertEquals(repo.canonicalFile, root?.canonicalFile)

        // Cache hit test
        val rootCached = VcsRootCache.getVcsAndRepoRootCached(subDir)
        assertEquals(root?.canonicalFile, rootCached?.canonicalFile)
    }

    @Test
    fun testVcsRootCache_detectsGitFileForSubmodules() {
        val repo = File(tempRoot, "submodule_repo").apply { mkdirs() }
        val gitFile = File(repo, ".git").apply { writeText("gitdir: ../../.git/modules/submodule_repo") }
        val subDir = File(repo, "src").apply { mkdirs() }

        val root = VcsRootCache.getVcsAndRepoRootCached(subDir)
        assertNotNull(root)
        assertEquals(repo.canonicalFile, root?.canonicalFile)
    }

    @Test
    fun testVisitParentDirs_stopsAtGitRoot() {
        val repo = File(tempRoot, "repo").apply { mkdirs() }
        File(repo, ".git").mkdirs()
        val appDir = File(repo, "app").apply { mkdirs() }
        val srcDir = File(appDir, "src").apply { mkdirs() }

        val levels = FileTraversal.visitParentDirs(srcDir, repo)

        assertEquals(3, levels.size)
        assertEquals(srcDir.canonicalFile, levels[0].directory.canonicalFile)
        assertEquals(0, levels[0].distance)

        assertEquals(appDir.canonicalFile, levels[1].directory.canonicalFile)
        assertEquals(1, levels[1].distance)

        assertEquals(repo.canonicalFile, levels[2].directory.canonicalFile)
        assertEquals(2, levels[2].distance)
    }

    @Test
    fun testServiceDirPrecedence_agentsOverAgent() {
        val dir = File(tempRoot, "project").apply { mkdirs() }
        val agentsDir = File(dir, ".agents").apply { mkdirs() }
        val agentDir = File(dir, ".agent").apply { mkdirs() }

        val found = FileTraversal.SERVICE_DIR_CANDIDATES
            .map { File(dir, it) }
            .firstOrNull { it.exists() && it.isDirectory }

        assertEquals(agentsDir.canonicalFile, found?.canonicalFile)
    }

    @Test
    fun testVcsRootCache_noGitRootDoesNotThrowNpe() {
        val nonGitDir = File(tempRoot, "no_git/deep/sub/dir").apply { mkdirs() }
        val root = VcsRootCache.getVcsAndRepoRootCached(nonGitDir)
        assertNull(root)

        // Second call tests cache hit for non-git root
        val rootCached = VcsRootCache.getVcsAndRepoRootCached(nonGitDir)
        assertNull(rootCached)
    }

    @Test
    fun testServiceRulesDirs_orderAndCandidates() {
        assertEquals(
            listOf(".agents/rules", ".agent/rules", "_agents/rules", "_agent/rules", "rules"),
            FileTraversal.SERVICE_RULES_DIRS
        )
    }
}
