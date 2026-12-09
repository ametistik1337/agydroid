package dev.borich.agydroid.daemon.customizations.skills

import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory
import java.io.File

/**
 * Репозиторий скиллов.
 * Отвечает за обнаружение, дедупликацию по приоритетам, управление состоянием (enable/disable),
 * получение содержимого SKILL.md и сопутствующих файлов.
 */
class SkillRepository(
    val scanner: SkillScanner = SkillScanner()
) {
    val globalStateManager = SkillsStateManager(
        File(scanner.geminiHome, "config/skills.json")
    )

    /**
     * Возвращает менеджер состояния для конкретного воркспейса.
     * Приоритетно ищет существующий skills.json вверх по цепочке директорий до Git-корня.
     */
    fun getWorkspaceStateManager(workspaceDir: File?): SkillsStateManager? {
        if (workspaceDir == null || !workspaceDir.exists()) return null
        val visited = scanner.collectWorkspaceDirsUpToGit(workspaceDir)

        // 1. Поиск первого фактически существующего skills.json
        for (dir in visited) {
            val agentDir = scanner.findAgentDir(dir)
            if (agentDir != null) {
                val candidateFile = File(agentDir, "skills.json")
                if (candidateFile.exists()) {
                    return SkillsStateManager(candidateFile)
                }
            }
        }

        // 2. Если ни одного skills.json еще нет, целимся в ближайшую существующую папку агента
        for (dir in visited) {
            val agentDir = scanner.findAgentDir(dir)
            if (agentDir != null) {
                return SkillsStateManager(File(agentDir, "skills.json"))
            }
        }

        // 3. Fallback в .agents в корне воркспейса
        return SkillsStateManager(File(workspaceDir, ".agents/skills.json"))
    }

    /**
     * Обнаружение всех доступных скиллов с учетом строгой дедупликации:
     * Приоритет источников: WORKSPACE > CONFIG > INSTALLED > BUILTIN.
     * Внутри WORKSPACE: каталоги, более близкие к CWD, переопределяют родительские.
     * Иерархия состояния: настройки локального воркспейса переопределяют глобальные.
     */
    fun discoverSkills(workspaceDir: File? = null): List<SkillCustomization> {
        val workspaceSkills = scanner.scanWorkspace(workspaceDir)
        val configSkills = scanner.scanGlobalConfig()
        val pluginSkills = scanner.scanPlugins()
        val builtinSkills = scanner.scanBuiltin()

        val workspaceState = getWorkspaceStateManager(workspaceDir)?.loadState()
        val globalState = globalStateManager.loadState()

        val deduplicatedMap = LinkedHashMap<String, SkillCustomization>()

        // 1. Воркспейс (наивысший приоритет)
        for (skill in workspaceSkills) {
            deduplicatedMap.putIfAbsent(skill.name, skill)
        }

        // 2. Глобальный конфиг
        for (skill in configSkills) {
            deduplicatedMap.putIfAbsent(skill.name, skill)
        }

        // 3. Установленные плагины
        for (skill in pluginSkills) {
            deduplicatedMap.putIfAbsent(skill.name, skill)
        }

        // 4. Встроенные
        for (skill in builtinSkills) {
            deduplicatedMap.putIfAbsent(skill.name, skill)
        }

        // Применяем флаги состояния (isEnabled, isPreloaded) с учетом приоритета воркспейса над глобальным
        return deduplicatedMap.values.map { skill ->
            val isExplicitlyDisabled = when {
                workspaceState?.disabled?.contains(skill.name) == true -> true
                workspaceState?.exclude?.contains(skill.name) == true -> true
                workspaceState?.enabled?.contains(skill.name) == true -> false
                globalState.disabled.contains(skill.name) -> true
                globalState.exclude.contains(skill.name) -> true
                globalState.enabled.contains(skill.name) -> false
                else -> false // По умолчанию включено
            }

            val isExplicitlyPreloaded = when {
                workspaceState?.preload?.contains(skill.name) == true -> true
                globalState.preload.contains(skill.name) -> true
                else -> false
            }

            skill.copy(
                isEnabled = !isExplicitlyDisabled,
                isPreloaded = isExplicitlyPreloaded
            )
        }
    }

    /**
     * Поиск конкретного скилла по имени.
     */
    fun getSkill(name: String, workspaceDir: File? = null): SkillCustomization? {
        return discoverSkills(workspaceDir).firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    /**
     * Получение полного исходного содержимого SKILL.md.
     */
    fun getSkillFullContent(skill: SkillCustomization): String {
        val file = File(skill.path)
        return if (file.exists() && file.isFile) {
            file.readText(Charsets.UTF_8)
        } else {
            skill.content
        }
    }

    /**
     * Получение содержимого тела SKILL.md (без Frontmatter).
     */
    fun getSkillBody(skill: SkillCustomization): String {
        val raw = getSkillFullContent(skill)
        return SkillFrontmatterParser.parse(raw, defaultName = skill.name).body
    }

    /**
     * Получение всех сопутствующих файлов скилла (scripts/, references/, examples/, resources/ и т.д.).
     * Защищено от бесконечных циклов символических ссылок и переполнения стека.
     */
    fun getCompanionFiles(skill: SkillCustomization): List<SkillCompanionFile> {
        val baseDir = skill.skillDirectory
        if (!baseDir.exists() || !baseDir.isDirectory) return emptyList()

        val results = mutableListOf<SkillCompanionFile>()
        val visitedCanonicalPaths = mutableSetOf<String>()
        val canonicalRoot = try { baseDir.canonicalPath } catch (e: Exception) { baseDir.absolutePath }
        visitedCanonicalPaths.add(canonicalRoot)

        collectCompanionFilesRecursively(baseDir, baseDir, results, visitedCanonicalPaths, 0)
        return results
    }

    private fun collectCompanionFilesRecursively(
        rootDir: File,
        currentDir: File,
        results: MutableList<SkillCompanionFile>,
        visitedCanonicalPaths: MutableSet<String>,
        depth: Int
    ) {
        if (depth > 15) return
        val children = currentDir.listFiles() ?: return

        for (file in children) {
            val name = file.name
            // Пропускаем служебные файлы и сам SKILL.md
            if (name.startsWith(".") || name.equals(SkillScanner.SKILL_FILE_NAME, ignoreCase = true)) {
                continue
            }

            val canonical = try { file.canonicalPath } catch (e: Exception) { file.absolutePath }
            if (!visitedCanonicalPaths.add(canonical)) {
                // Циклическая символическая ссылка обнаружена — пропускаем
                continue
            }

            val relativePath = file.relativeTo(rootDir).path.replace(File.separatorChar, '/')
            if (file.isDirectory) {
                collectCompanionFilesRecursively(rootDir, file, results, visitedCanonicalPaths, depth + 1)
            } else if (file.isFile) {
                results.add(
                    SkillCompanionFile(
                        name = name,
                        relativePath = relativePath,
                        file = file,
                        sizeBytes = file.length(),
                        isDirectory = false
                    )
                )
            }
        }
    }

    /**
     * Безопасное чтение содержимого сопутствующего файла по относительному пути (например, "scripts/setup.sh").
     * Включает строгую проверку Path Traversal для защиты от несанкционированного доступа к файлам системы.
     */
    fun getCompanionFileContent(skill: SkillCustomization, relativePath: String): String? {
        val baseDir = skill.skillDirectory
        if (!baseDir.exists() || !baseDir.isDirectory) return null

        val target = File(baseDir, relativePath)
        val canonicalBase = try { baseDir.canonicalFile } catch (e: Exception) { baseDir.absoluteFile }
        val canonicalTarget = try { target.canonicalFile } catch (e: Exception) { target.absoluteFile }

        // Защита от Directory Traversal (например, "../../etc/passwd")
        if (!canonicalTarget.toPath().startsWith(canonicalBase.toPath())) {
            return null
        }

        if (!canonicalTarget.exists() || !canonicalTarget.isFile) return null

        return try {
            canonicalTarget.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Включение скилла. При наличии workspaceDir изменения вносятся в локальный skills.json,
     * иначе в глобальный.
     */
    fun enableSkill(skillName: String, workspaceDir: File? = null, globalOnly: Boolean = false) {
        val targetManager = if (workspaceDir != null && !globalOnly) {
            getWorkspaceStateManager(workspaceDir) ?: globalStateManager
        } else {
            globalStateManager
        }
        targetManager.enableSkill(skillName)
    }

    /**
     * Отключение скилла.
     */
    fun disableSkill(skillName: String, workspaceDir: File? = null, globalOnly: Boolean = false) {
        val targetManager = if (workspaceDir != null && !globalOnly) {
            getWorkspaceStateManager(workspaceDir) ?: globalStateManager
        } else {
            globalStateManager
        }
        targetManager.disableSkill(skillName)
    }

    /**
     * Установка статуса предзагрузки скилла в контекст.
     */
    fun setSkillPreloaded(
        skillName: String,
        preloaded: Boolean,
        workspaceDir: File? = null,
        globalOnly: Boolean = false
    ) {
        val targetManager = if (workspaceDir != null && !globalOnly) {
            getWorkspaceStateManager(workspaceDir) ?: globalStateManager
        } else {
            globalStateManager
        }
        targetManager.setSkillPreloaded(skillName, preloaded)
    }

    /**
     * Форматирование секции <skills> для системного промпта в соответствии со спецификацией Jetski.
     * Возвращает пустую строку, если нет активных доступных или предзагруженных скиллов.
     */
    fun formatSkillsPromptSection(
        skills: List<SkillCustomization>,
        excludedNames: List<String> = emptyList()
    ): String {
        val enabledSkills = skills.filter { it.isEnabled }
        val preloaded = enabledSkills.filter { it.isPreloaded }
        val available = enabledSkills.filter { !it.isPreloaded && !it.disableModelInvocation }

        if (preloaded.isEmpty() && available.isEmpty()) {
            return ""
        }

        val sb = StringBuilder()
        sb.append("You can use specialized 'skills' to help you with complex tasks. Each skill has a name and a description listed below.\n\n")
        sb.append("Skills are folders of instructions, scripts, and resources that extend your capabilities for specialized tasks. Each skill folder contains:\n")
        sb.append("- **SKILL.md** (required): The main instruction file with YAML frontmatter (name, description) and detailed markdown instructions\n\n")
        sb.append("More complex skills may include additional directories and files as needed, for example:\n")
        sb.append("- **scripts/** - Helper scripts and utilities that extend your capabilities\n")
        sb.append("- **examples/** - Reference implementations and usage patterns\n")
        sb.append("- **resources/** - Additional files, templates, or assets the skill may reference\n")
        sb.append("- **references/** - Contains additional documentation that agents can read when needed\n\n")

        if (preloaded.isNotEmpty()) {
            sb.append("Certain skills have been preloaded due to their importance to the current task. The content of their SKILL.md has been injected verbatim below, so you DO NOT need to view them:\n\n")
            for (skill in preloaded) {
                sb.append("<preloaded_skill name=\"${skill.name}\" path=\"${skill.path}\" description=\"${skill.description}\">\n")
                sb.append(getSkillFullContent(skill).trim())
                sb.append("\n</preloaded_skill>\n\n")
            }
        }

        if (available.isNotEmpty()) {
            sb.append("If a skill seems relevant to your current task, you MUST read its `SKILL.md` instructions before proceeding. You may skip this step only if you are delegating the skill-related task to a subagent that will read and follow the instructions itself.\n\n")
            sb.append("When viewing these skill files, always use the exact path provided in the \"Available skills\" list below.\n\n")
            sb.append("Available skills:\n")
            for (skill in available) {
                sb.append("- ${skill.name} (${skill.path}): ${skill.description}\n")
            }
        }

        if (excludedNames.isNotEmpty()) {
            sb.append("\nThe following items were excluded due to context budget limits: ${excludedNames.joinToString(", ")}\n")
        }

        return sb.toString().trimEnd()
    }
}
