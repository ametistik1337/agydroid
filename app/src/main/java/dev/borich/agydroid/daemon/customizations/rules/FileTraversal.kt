package dev.borich.agydroid.daemon.customizations.rules

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe cache for VCS / Git repository root lookups.
 */
object VcsRootCache {
    private val NO_ROOT = File("//NO_VCS_ROOT//")
    private val cache = ConcurrentHashMap<String, File>()

    fun getVcsAndRepoRootCached(dir: File): File? {
        val canonical = dir.canonicalFile
        val path = canonical.absolutePath
        val cached = cache[path]
        if (cached != null) {
            return if (cached === NO_ROOT) null else cached
        }

        var curr: File? = canonical
        val visited = mutableListOf<File>()
        var foundRoot: File? = null

        while (curr != null) {
            val currPath = curr.absolutePath
            val c = cache[currPath]
            if (c != null) {
                foundRoot = if (c === NO_ROOT) null else c
                break
            }
            visited.add(curr)
            val gitEntry = File(curr, ".git")
            if (gitEntry.exists()) {
                foundRoot = curr
                break
            }
            val parent = curr.parentFile?.canonicalFile
            if (parent == null || parent.absolutePath == curr.absolutePath) {
                break
            }
            curr = parent
        }

        val toStore = foundRoot ?: NO_ROOT
        for (v in visited) {
            cache[v.absolutePath] = toStore
        }

        return foundRoot
    }

    fun clear() {
        cache.clear()
    }
}

/**
 * Represents a directory level in the workspace hierarchy during parent traversal.
 * [distance] = 0 corresponds to CWD (highest priority in workspace).
 */
data class WorkspaceLevel(
    val directory: File,
    val distance: Int
)

/**
 * File system traversal algorithm (visitParentDirs):
 * Climbs upwards from CWD to the Git repository root (or filesystem root/user home).
 */
object FileTraversal {
    val SERVICE_DIR_CANDIDATES = listOf(".agents", ".agent", "_agents", "_agent")
    val SERVICE_RULES_DIRS = listOf(".agents/rules", ".agent/rules", "_agents/rules", "_agent/rules", "rules")
    val TOP_LEVEL_FILES = listOf("GEMINI.md", "AGENTS.md")

    fun visitParentDirs(
        cwd: File,
        gitRoot: File? = VcsRootCache.getVcsAndRepoRootCached(cwd)
    ): List<WorkspaceLevel> {
        val canonicalCwd = cwd.canonicalFile
        val resolvedGitRoot = gitRoot?.canonicalFile
        val rawHome = System.getProperty("user.home")
        val userHome = if (!rawHome.isNullOrBlank()) File(rawHome).canonicalFile else null

        val levels = mutableListOf<WorkspaceLevel>()
        var current: File? = canonicalCwd
        var distance = 0

        while (current != null) {
            levels.add(WorkspaceLevel(directory = current, distance = distance))

            if (resolvedGitRoot != null && current.absolutePath == resolvedGitRoot.absolutePath) {
                break
            }

            if (resolvedGitRoot == null && (current.parentFile == null || (userHome != null && current.absolutePath == userHome.absolutePath))) {
                break
            }

            distance++
            val parent = current.parentFile?.canonicalFile
            if (parent == null || parent.absolutePath == current.absolutePath) {
                break
            }
            current = parent
        }

        return levels
    }
}
