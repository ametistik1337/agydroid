package dev.borich.agydroid.daemon.customizations.skills

import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory
import java.io.File

/**
 * Сканер директорий файловой системы для обнаружения скиллов в соответствии со
 * спецификацией agy (Jetski cortex).
 *
 * Источники поиска:
 * 1. Воркспейс: обход от рабочей директории вверх до корня Git (.agents, .agent, _agents, _agent)
 * 2. Глобальный конфиг: ~/.gemini/config/skills/<name>/SKILL.md
 * 3. Плагины: ~/.gemini/config/plugins/<plugin>/skills/<name>/SKILL.md
 * 4. Встроенные: ~/.gemini/antigravity/builtin/skills/<name>/SKILL.md
 */
class SkillScanner(
    val customGeminiHome: File? = null
) {
    companion object {
        val AGENT_DIR_SYNONYMS = listOf(".agents", ".agent", "_agents", "_agent")
        const val SKILL_FILE_NAME = "SKILL.md"

        fun resolveGeminiHome(): File {
            System.getenv("GEMINI_HOME")?.let {
                val f = File(it)
                if (f.exists()) return f
            }
            System.getenv("HOME")?.let {
                val f = File(it, ".gemini")
                if (f.exists()) return f
            }
            System.getProperty("user.home")?.let {
                val f = File(it, ".gemini")
                if (f.exists()) return f
            }
            val agents = File("/agents/.gemini")
            if (agents.exists()) return agents

            val sdcard = File("/sdcard/.gemini")
            if (sdcard.exists()) return sdcard

            val tmpAgy = File("/data/local/tmp/agy_home/.gemini")
            if (tmpAgy.exists()) return tmpAgy

            try {
                val app = AgyApplication.instance
                val appGemini = File(app.filesDir, "gemini")
                if (appGemini.exists()) return appGemini
            } catch (e: Throwable) {
                // Игнорируем вне Android runtime
            }

            val userHome = System.getProperty("user.home")
            return if (userHome != null) File(userHome, ".gemini") else agents
        }
    }

    val geminiHome: File
        get() = customGeminiHome ?: resolveGeminiHome()

    /**
     * Поиск всех файлов SKILL.md в воркспейсе с обходом вверх до Git-корня.
     * Возвращает список пар (папка скилла, файл SKILL.md) в порядке от локального (CWD) к родительским.
     */
    fun scanWorkspace(workspaceDir: File?): List<SkillCustomization> {
        if (workspaceDir == null || !workspaceDir.exists()) return emptyList()

        val results = mutableListOf<SkillCustomization>()
        val seenNames = mutableSetOf<String>()
        val visitedDirs = collectWorkspaceDirsUpToGit(workspaceDir)

        for (dir in visitedDirs) {
            val agentDir = findAgentDir(dir) ?: continue
            val skillsParent = File(agentDir, "skills")
            if (!skillsParent.exists() || !skillsParent.isDirectory) continue

            val skillDirs = skillsParent.listFiles() ?: continue
            for (subDir in skillDirs) {
                if (!subDir.isDirectory || subDir.name.startsWith(".")) continue
                val skillMd = findSkillMd(subDir) ?: continue
                val skill = parseSkillFile(
                    skillMd = skillMd,
                    skillDir = subDir,
                    category = DiscoveryCategory.WORKSPACE
                ) ?: continue

                if (seenNames.add(skill.name)) {
                    results.add(skill)
                }
            }
        }

        return results
    }

    /**
     * Поиск скиллов в глобальном конфиге: ~/.gemini/config/skills/<name>/SKILL.md
     */
    fun scanGlobalConfig(): List<SkillCustomization> {
        val candidates = listOf(
            File(geminiHome, "config/skills"),
            File(geminiHome, "skills")
        )

        val results = mutableListOf<SkillCustomization>()
        val seenPaths = mutableSetOf<String>()

        for (configSkillsDir in candidates) {
            if (!configSkillsDir.exists() || !configSkillsDir.isDirectory) continue

            val entries = configSkillsDir.listFiles() ?: continue
            for (entry in entries) {
                if (entry.name.startsWith(".")) continue
                val skillMd = findSkillMd(entry) ?: continue
                val canonical = try { skillMd.canonicalPath } catch (e: Exception) { skillMd.absolutePath }
                if (!seenPaths.add(canonical)) continue

                val skill = parseSkillFile(
                    skillMd = skillMd,
                    skillDir = entry,
                    category = DiscoveryCategory.CONFIG
                ) ?: continue
                results.add(skill)
            }
        }

        return results
    }

    /**
     * Поиск скиллов в установленных плагинах: ~/.gemini/config/plugins/<plugin>/skills/<name>/SKILL.md
     */
    fun scanPlugins(): List<SkillCustomization> {
        val pluginsDir = File(geminiHome, "config/plugins")
        if (!pluginsDir.exists() || !pluginsDir.isDirectory) return emptyList()

        val results = mutableListOf<SkillCustomization>()
        val seenNames = mutableSetOf<String>()
        val pluginDirs = pluginsDir.listFiles() ?: return emptyList()

        for (pluginDir in pluginDirs) {
            if (!pluginDir.isDirectory || pluginDir.name.startsWith(".")) continue
            val skillsSubDir = File(pluginDir, "skills")

            // Вариант 1: <plugin>/skills/<skill-name>/SKILL.md
            if (skillsSubDir.exists() && skillsSubDir.isDirectory) {
                val subEntries = skillsSubDir.listFiles() ?: emptyArray()
                for (subEntry in subEntries) {
                    if (subEntry.isDirectory && !subEntry.name.startsWith(".")) {
                        val skillMd = findSkillMd(subEntry) ?: continue
                        val skill = parseSkillFile(
                            skillMd = skillMd,
                            skillDir = subEntry,
                            category = DiscoveryCategory.INSTALLED,
                            pluginName = pluginDir.name
                        ) ?: continue
                        if (seenNames.add(skill.name)) {
                            results.add(skill)
                        }
                    }
                }

                // Вариант 2: <plugin>/skills/SKILL.md (корневой скилл самого плагина)
                val directInSkills = findSkillMd(skillsSubDir)
                if (directInSkills != null && directInSkills.isFile) {
                    val defaultName = pluginDir.name.removeSuffix("-plugin")
                    val skill = parseSkillFile(
                        skillMd = directInSkills,
                        skillDir = skillsSubDir,
                        category = DiscoveryCategory.INSTALLED,
                        pluginName = pluginDir.name,
                        defaultNameOverride = defaultName
                    )
                    if (skill != null && seenNames.add(skill.name)) {
                        results.add(skill)
                    }
                }
            }

            // Вариант 3: <plugin>/SKILL.md напрямую в корне плагина
            val directSkillMd = findSkillMd(pluginDir)
            if (directSkillMd != null && directSkillMd.isFile) {
                val defaultName = pluginDir.name.removeSuffix("-plugin")
                val skill = parseSkillFile(
                    skillMd = directSkillMd,
                    skillDir = pluginDir,
                    category = DiscoveryCategory.INSTALLED,
                    pluginName = pluginDir.name,
                    defaultNameOverride = defaultName
                )
                if (skill != null && seenNames.add(skill.name)) {
                    results.add(skill)
                }
            }
        }

        return results
    }

    /**
     * Поиск встроенных скиллов: ~/.gemini/antigravity/builtin/skills/<name>/SKILL.md
     */
    fun scanBuiltin(): List<SkillCustomization> {
        val candidates = listOf(
            File(geminiHome, "antigravity/builtin/skills"),
            File(geminiHome, "builtin/skills")
        )

        val results = mutableListOf<SkillCustomization>()
        val seenNames = mutableSetOf<String>()

        for (builtinDir in candidates) {
            if (!builtinDir.exists() || !builtinDir.isDirectory) continue
            val entries = builtinDir.listFiles() ?: continue
            for (entry in entries) {
                if (!entry.isDirectory || entry.name.startsWith(".")) continue
                val skillMd = findSkillMd(entry) ?: continue
                val skill = parseSkillFile(
                    skillMd = skillMd,
                    skillDir = entry,
                    category = DiscoveryCategory.BUILTIN
                ) ?: continue
                if (seenNames.add(skill.name)) {
                    results.add(skill)
                }
            }
        }

        return results
    }

    /**
     * Поиск первой подходящей директории агентов в каталоге.
     */
    fun findAgentDir(dir: File): File? {
        for (synonym in AGENT_DIR_SYNONYMS) {
            val candidate = File(dir, synonym)
            if (candidate.exists() && candidate.isDirectory) {
                return candidate
            }
        }
        return null
    }

    /**
     * Поиск файла SKILL.md (с поддержкой разных регистров).
     */
    fun findSkillMd(dir: File): File? {
        val exact = File(dir, SKILL_FILE_NAME)
        if (exact.exists() && exact.isFile) return exact

        val lower = File(dir, "skill.md")
        if (lower.exists() && lower.isFile) return lower

        return dir.listFiles()?.firstOrNull {
            it.isFile && it.name.equals(SKILL_FILE_NAME, ignoreCase = true)
        }
    }

    private fun parseSkillFile(
        skillMd: File,
        skillDir: File,
        category: DiscoveryCategory,
        pluginName: String? = null,
        defaultNameOverride: String? = null
    ): SkillCustomization? {
        return try {
            val content = skillMd.readText(Charsets.UTF_8)
            val fallbackName = defaultNameOverride ?: skillDir.name
            val parsed = SkillFrontmatterParser.parse(content, defaultName = fallbackName)
            val finalName = parsed.name ?: fallbackName

            SkillCustomization(
                name = finalName,
                path = skillMd.canonicalPath,
                description = parsed.description,
                content = parsed.body,
                disableModelInvocation = parsed.disableModelInvocation,
                disableSlashCommand = parsed.disableSlashCommand,
                isPreloaded = false,
                category = category,
                dirPath = skillDir.canonicalPath,
                isEnabled = true,
                pluginName = pluginName
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Сбор цепочки директорий от workspaceDir вверх до корня Git (или корня ФС).
     */
    fun collectWorkspaceDirsUpToGit(startDir: File): List<File> {
        val dirs = mutableListOf<File>()
        var current: File? = try {
            startDir.canonicalFile
        } catch (e: Exception) {
            startDir.absoluteFile
        }

        var depth = 0
        while (current != null && depth < 30) {
            dirs.add(current)
            val gitMarker = File(current, ".git")
            if (gitMarker.exists()) {
                // Достигли корня репозитория Git
                break
            }
            val parent = current.parentFile
            if (parent == null || parent == current) {
                break
            }
            current = parent
            depth++
        }

        return dirs
    }
}
