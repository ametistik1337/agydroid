package dev.borich.agydroid.daemon.customizations.rules

import java.io.File

/**
 * Scanner for global configuration rules (~/.gemini/config/rules),
 * installed plugin rules (~/.gemini/config/plugins/plugin_name/rules),
 * and builtin rules (~/.gemini/antigravity/builtin/rules).
 */
class GlobalRuleScanner(
    val globalConfigDir: File = File(System.getProperty("user.home") ?: "", ".gemini/config"),
    val builtinRulesDir: File? = File(System.getProperty("user.home") ?: "", ".gemini/antigravity/builtin/rules")
) {

    fun scanGlobalRules(): List<File> {
        val result = mutableListOf<File>()
        val seen = mutableSetOf<String>()

        // Check top-level GEMINI.md and AGENTS.md in config dir
        for (topLevelName in listOf("GEMINI.md", "AGENTS.md")) {
            val topFile = File(globalConfigDir, topLevelName)
            if (topFile.exists() && topFile.isFile) {
                if (seen.add(topFile.canonicalFile.absolutePath)) {
                    result.add(topFile)
                }
            }
        }

        val rulesDir = File(globalConfigDir, "rules")
        if (rulesDir.exists() && rulesDir.isDirectory) {
            val files = rulesDir.walkTopDown()
                .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
                .sortedBy { it.name }
                .toList()
            for (f in files) {
                if (seen.add(f.canonicalFile.absolutePath)) {
                    result.add(f)
                }
            }
        }

        return result
    }

    fun scanPluginRules(): List<File> {
        val pluginDirCandidates = listOfNotNull(
            File(globalConfigDir, "plugins"),
            globalConfigDir.parentFile?.let { File(it, "plugins") }
        ).distinctBy { it.canonicalPath }

        val result = mutableListOf<File>()
        val seen = mutableSetOf<String>()

        for (pluginsDir in pluginDirCandidates) {
            if (!pluginsDir.exists() || !pluginsDir.isDirectory) continue
            val pluginDirs = pluginsDir.listFiles { file -> file.isDirectory }?.sortedBy { it.name } ?: continue

            for (pluginDir in pluginDirs) {
                val rulesDir = File(pluginDir, "rules")
                if (rulesDir.exists() && rulesDir.isDirectory) {
                    val files = rulesDir.walkTopDown()
                        .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
                        .sortedBy { it.name }
                        .toList()
                    for (f in files) {
                        if (seen.add(f.canonicalFile.absolutePath)) {
                            result.add(f)
                        }
                    }
                }
            }
        }

        return result
    }

    fun scanBuiltinRules(): List<File> {
        val dir = builtinRulesDir ?: return emptyList()
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        return dir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .sortedBy { it.name }
            .toList()
    }
}
