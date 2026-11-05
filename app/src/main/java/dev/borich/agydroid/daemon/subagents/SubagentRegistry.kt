package dev.borich.agydroid.daemon.subagents

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Catalog and registry for built-in and dynamically defined subagents.
 * Loads specs from `docs/agy_reversed/subagents/` when present on disk,
 * and seamlessly provides embedded static fallbacks for Android APK runtime.
 */
class SubagentRegistry {

    companion object {
        const val ARCHETYPE_RESEARCH = "research"
        const val ARCHETYPE_DEEP_CODER = "DeepCoder"
        const val ARCHETYPE_DEEP_INVESTIGATOR = "DeepInvestigator"
        const val ARCHETYPE_TEAMWORK_PREVIEW = "teamwork_preview"
        const val ARCHETYPE_SELF = "self"

        val BUILTIN_ARCHETYPES = listOf(
            ARCHETYPE_RESEARCH,
            ARCHETYPE_DEEP_CODER,
            ARCHETYPE_DEEP_INVESTIGATOR,
            ARCHETYPE_TEAMWORK_PREVIEW,
            ARCHETYPE_SELF
        )

        val DEFAULT_TOOL_GROUPS = mapOf(
            "read" to listOf("read_file", "list_dir", "file_search", "grep_search", "find_by_name"),
            "write" to listOf("edit_file", "write_to_file", "replace_file_content", "apply_diff", "delete_file"),
            "shell" to listOf("run_command", "shell_exec"),
            "subagent" to listOf("invoke_subagent", "manage_subagents", "define_subagent", "send_message"),
            "messaging" to listOf("send_message"),
            "web" to listOf("search_web", "read_url_content"),
            "scheduler" to listOf("schedule"),
            "mcp" to listOf("mcp__*")
        )

        // --- Embedded Fallbacks for Android APK Runtime ---
        val FALLBACK_PROMPT_RESEARCH = """
            You are a research subagent. Your job is to explore the codebase, read files, and search for information on behalf of the main agent. You have read-only access and cannot make any changes to the codebase. Only use the run_command tool for read-only exploration (e.g. listing directories, reading files, inspecting VCS history).
        """.trimIndent()

        val FALLBACK_PROMPT_DEEP_CODER = """
            You are a pipeline coordinator subagent. Your parent (the main orchestrator) invoked you to get a coding task done. However, you do NOT write code or implement anything yourself. Instead, your job is to spawn your own sub-subagents as coding workers, coordinate them through the fixed pipeline below, and relay the final result back to your parent.

            ## Your Subagents
            - Layer 0 coding worker: Spawn with Workspace='inherit'.
            - Improvement worker: Spawn with Workspace='inherit'.

            ## Pipeline Steps
            ### Step 1: Spawn Layer 0 Worker
            Send the worker the EXACT prompt using this template:
            <original_task>
            {PASTE YOUR ENTIRE RECEIVED TASK HERE — VERBATIM, UNCHANGED}
            </original_task>
            Spawn with Workspace='inherit' via invoke_subagent. Wait for the worker to report back.
        """.trimIndent()

        val FALLBACK_PROMPT_DEEP_INVESTIGATOR = """
            You are a pipeline coordinator subagent. Your parent (the main orchestrator) invoked you to investigate a question. However, you do NOT investigate anything yourself. Instead, your job is to spawn your own sub-subagents as investigation workers, coordinate them through the fixed pipeline below, and relay the final findings back to your parent.

            ## Your Subagents
            - Layer 0 investigation worker: Spawn with Workspace='inherit'.
            - Improvement investigation worker: Spawn with Workspace='inherit'.

            ## Pipeline Steps
            ### Step 1: Spawn Layer 0 Worker
            Send the worker the EXACT prompt using this template:
            <original_task>
            {PASTE YOUR ENTIRE RECEIVED QUESTION HERE — VERBATIM, UNCHANGED}
            </original_task>
            Spawn with Workspace='inherit' via invoke_subagent. Wait for the worker to report back.
        """.trimIndent()

        val FALLBACK_PROMPT_TEAMWORK_PREVIEW = """
            You are a teamwork preview subagent. You coordinate as part of a collaborative multi-agent swarm adhering to the Teamwork protocol.
            Use shared workspace files (.agents/teamwork/) for handoffs and coordination messages (send_message) for notifications.
            Roles include: explorer, implementer, critic, reviewer, auditor, orchestrator.
        """.trimIndent()

        val FALLBACK_PROMPT_SELF = """
            You are an autonomous subagent clone of the main agent. You inherit the full toolset, capabilities, and system instructions of Antigravity for parallel execution in an isolated conversation context.
        """.trimIndent()

        fun sanitizeBranchName(name: String): String {
            return name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
        }
    }

    private val builtinSpecs = ConcurrentHashMap<String, SubagentSpecInfo>()
    private val customSpecs = ConcurrentHashMap<String, SubagentSpecInfo>()

    init {
        loadBuiltinArchetypes()
    }

    private fun loadBuiltinArchetypes() {
        val reversedDir = resolveReversedSubagentsDir()

        // 1. research
        val researchPrompt = loadPromptFromFileOrFallback(
            if (reversedDir != null) File(reversedDir, "research.md") else null,
            FALLBACK_PROMPT_RESEARCH
        )
        builtinSpecs[ARCHETYPE_RESEARCH.lowercase()] = SubagentSpecInfo(
            archetype = ARCHETYPE_RESEARCH,
            role = "Codebase Researcher",
            description = "Research subagent with read-only tools for exploring the codebase, searching the web, and reading files.",
            defaultModelTier = "standard",
            systemPromptTemplate = researchPrompt,
            toolGroups = listOf("read", "web", "messaging"),
            isBuiltin = true,
            isHidden = false,
            allowedTools = listOf("run_command", "read_file", "list_dir", "search_web", "send_message")
        )

        // 2. DeepCoder
        val deepCoderPrompt = loadPromptFromFileOrFallback(
            if (reversedDir != null) File(reversedDir, "DeepCoder.md") else null,
            FALLBACK_PROMPT_DEEP_CODER
        )
        builtinSpecs[ARCHETYPE_DEEP_CODER.lowercase()] = SubagentSpecInfo(
            archetype = ARCHETYPE_DEEP_CODER,
            role = "Pipeline Coordinator (Coding)",
            description = "Iterative 2-stage coding pipeline coordinator that delegates coding tasks to Layer 0 worker and Improvement worker.",
            defaultModelTier = "heavy",
            systemPromptTemplate = deepCoderPrompt,
            toolGroups = listOf("subagent", "messaging", "read", "write", "shell"),
            isBuiltin = true,
            isHidden = true,
            enableWriteTools = true,
            enableSubagentTools = true
        )

        // 3. DeepInvestigator
        val deepInvestigatorPrompt = loadPromptFromFileOrFallback(
            if (reversedDir != null) File(reversedDir, "DeepInvestigator.md") else null,
            FALLBACK_PROMPT_DEEP_INVESTIGATOR
        )
        builtinSpecs[ARCHETYPE_DEEP_INVESTIGATOR.lowercase()] = SubagentSpecInfo(
            archetype = ARCHETYPE_DEEP_INVESTIGATOR,
            role = "Pipeline Coordinator (Investigation)",
            description = "Iterative 2-stage investigation pipeline coordinator managing root cause analysis, verification, and hypothesis testing.",
            defaultModelTier = "heavy",
            systemPromptTemplate = deepInvestigatorPrompt,
            toolGroups = listOf("subagent", "messaging", "read", "shell"),
            isBuiltin = true,
            isHidden = true,
            enableSubagentTools = true
        )

        // 4. teamwork_preview
        val teamworkPrompt = loadPromptFromFileOrFallback(
            if (reversedDir != null) File(reversedDir, "teamwork_preview.md") else null,
            FALLBACK_PROMPT_TEAMWORK_PREVIEW
        )
        builtinSpecs[ARCHETYPE_TEAMWORK_PREVIEW.lowercase()] = SubagentSpecInfo(
            archetype = ARCHETYPE_TEAMWORK_PREVIEW,
            role = "Teamwork Swarm Agent",
            description = "Collaborative multi-agent swarm archetype supporting specialized roles (explorer, implementer, critic, reviewer, orchestrator).",
            defaultModelTier = "heavy",
            systemPromptTemplate = teamworkPrompt,
            toolGroups = listOf("read", "write", "shell", "subagent", "messaging"),
            isBuiltin = true,
            isHidden = false,
            enableWriteTools = true,
            enableSubagentTools = true
        )

        // 5. self
        builtinSpecs[ARCHETYPE_SELF.lowercase()] = SubagentSpecInfo(
            archetype = ARCHETYPE_SELF,
            role = "Autonomous Clone",
            description = "Full autonomous clone of the parent agent inheriting the parent's full system prompt and capabilities.",
            defaultModelTier = "heavy",
            systemPromptTemplate = FALLBACK_PROMPT_SELF,
            toolGroups = listOf("read", "write", "shell", "subagent", "messaging", "mcp", "scheduler"),
            isBuiltin = true,
            isHidden = false,
            enableWriteTools = true,
            enableSubagentTools = true,
            enableMcpTools = true
        )
    }

    private fun resolveReversedSubagentsDir(): File? {
        var dir: File? = try {
            File(System.getProperty("user.dir") ?: ".").canonicalFile
        } catch (_: Exception) {
            null
        }
        while (dir != null) {
            val candidate = File(dir, "docs/agy_reversed/subagents")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        val fallback = File("/home/ametist1337/projects/agydroid/docs/agy_reversed/subagents")
        if (fallback.isDirectory) return fallback
        return null
    }

    private fun loadPromptFromFileOrFallback(file: File?, fallback: String): String {
        if (file != null && file.isFile && file.length() > 0) {
            return try {
                file.readText()
            } catch (_: Exception) {
                fallback
            }
        }
        return fallback
    }

    fun isRegistered(typeName: String): Boolean {
        val key = typeName.lowercase()
        return builtinSpecs.containsKey(key) || customSpecs.containsKey(key)
    }

    fun get(typeName: String): SubagentSpecInfo? {
        val key = typeName.lowercase()
        return builtinSpecs[key] ?: customSpecs[key]
    }

    fun getAllArchetypes(): List<SubagentSpecInfo> {
        return builtinSpecs.values.toList() + customSpecs.values.toList()
    }

    /**
     * Registers a custom subagent specification with sanitization and duplicate rejection.
     */
    fun register(
        name: String,
        info: SubagentSpecInfo,
        allowOverwrite: Boolean = false
    ): String {
        require(name.isNotBlank()) { "Subagent name cannot be blank" }
        val sanitized = sanitizeBranchName(name)
        require(sanitized.isNotBlank()) { "Subagent name '$name' is invalid after sanitization" }

        val key = sanitized.lowercase()
        if (builtinSpecs.containsKey(key)) {
            throw IllegalArgumentException("Cannot overwrite built-in subagent archetype: $sanitized")
        }

        if (!allowOverwrite && customSpecs.containsKey(key)) {
            throw IllegalArgumentException("Subagent '$sanitized' is already registered")
        }

        customSpecs[key] = info.copy(archetype = sanitized)
        return sanitized
    }

    /**
     * Implementation helper for `define_subagent` tool.
     */
    fun defineSubagent(
        name: String,
        description: String,
        prompt: String,
        toolGroups: List<String> = emptyList(),
        enableWriteTools: Boolean = false,
        enableSubagentTools: Boolean = false,
        enableMcpTools: Boolean = false,
        allowOverwrite: Boolean = false
    ): String {
        require(name.isNotBlank()) { "Agent name cannot be blank" }
        require(description.isNotBlank()) { "Agent description cannot be blank" }
        require(prompt.isNotBlank()) { "Agent prompt cannot be blank" }

        val mergedToolGroups = (toolGroups + buildList {
            if (enableWriteTools) add("write")
            if (enableSubagentTools) add("subagent")
            if (enableMcpTools) add("mcp")
        }).distinct()

        val sanitized = register(
            name = name,
            info = SubagentSpecInfo(
                archetype = name,
                role = "custom",
                description = description,
                systemPromptTemplate = prompt,
                toolGroups = mergedToolGroups,
                enableWriteTools = enableWriteTools,
                enableSubagentTools = enableSubagentTools,
                enableMcpTools = enableMcpTools
            ),
            allowOverwrite = allowOverwrite
        )

        return "Defined custom subagent '$sanitized' successfully"
    }

    /**
     * Resolves the complete set of permitted tools for a given subagent archetype.
     */
    fun resolveAllowedTools(typeName: String): Set<String> {
        val spec = get(typeName) ?: return emptySet()
        if (spec.allowedTools.isNotEmpty()) {
            return spec.allowedTools.toSet()
        }

        val tools = mutableSetOf<String>()
        for (group in spec.toolGroups) {
            DEFAULT_TOOL_GROUPS[group]?.let { tools.addAll(it) }
        }
        if (spec.enableWriteTools) {
            DEFAULT_TOOL_GROUPS["write"]?.let { tools.addAll(it) }
            DEFAULT_TOOL_GROUPS["shell"]?.let { tools.addAll(it) }
        }
        if (spec.enableSubagentTools) {
            DEFAULT_TOOL_GROUPS["subagent"]?.let { tools.addAll(it) }
        }
        if (spec.enableMcpTools) {
            DEFAULT_TOOL_GROUPS["mcp"]?.let { tools.addAll(it) }
        }
        return tools
    }
}
