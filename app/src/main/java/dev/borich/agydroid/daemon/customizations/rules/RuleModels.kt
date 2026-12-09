package dev.borich.agydroid.daemon.customizations.rules

/**
 * Discovery source category mapped to Protobuf DiscoveryCategory.
 * Determines the baseline precedence rank of rules.
 */
enum class DiscoveryCategory(val priorityRank: Int, val protoTag: Int = priorityRank) {
    WORKSPACE(1, 1),
    INSTALLED(2, 3),
    CONFIG(3, 2),
    BUILTIN(4, 4);
}

/**
 * Rule activation trigger mapped to Protobuf CortexMemoryTrigger.
 */
enum class RuleTrigger {
    ALWAYS_ON,
    GLOB,
    MODEL_DECISION,
    MANUAL;

    companion object {
        fun fromString(value: String?): RuleTrigger {
            if (value.isNullOrBlank()) return ALWAYS_ON
            val normalized = value.trim().lowercase().replace("-", "_")
            return when (normalized) {
                "always_on", "alwayson", "always" -> ALWAYS_ON
                "glob", "globs" -> GLOB
                "model_decision", "modeldecision", "model" -> MODEL_DECISION
                "manual" -> MANUAL
                else -> ALWAYS_ON
            }
        }
    }
}

/**
 * Representation of a rule customization.
 *
 * @param id Unique identifier (path or custom frontmatter id)
 * @param path Canonical absolute path to the rule file
 * @param name Display or file name of the rule
 * @param trigger Rule activation trigger condition
 * @param globs Pattern list for GLOB triggers
 * @param description Short summary of rule purpose
 * @param content Normalized markdown body
 * @param category Origin category
 * @param priority Computed integer priority for sorting (higher = more specific/precedent)
 */
data class RuleCustomization(
    val id: String,
    val path: String,
    val name: String,
    val trigger: RuleTrigger = RuleTrigger.ALWAYS_ON,
    val globs: List<String> = emptyList(),
    val description: String = "",
    val content: String,
    val category: DiscoveryCategory,
    val priority: Int = 0,
    val isBuiltin: Boolean = (category == DiscoveryCategory.BUILTIN)
) {
    val isAlwaysOn: Boolean get() = trigger == RuleTrigger.ALWAYS_ON
    val isGlob: Boolean get() = trigger == RuleTrigger.GLOB
    val isModelDecision: Boolean get() = trigger == RuleTrigger.MODEL_DECISION
    val isManual: Boolean get() = trigger == RuleTrigger.MANUAL
}
