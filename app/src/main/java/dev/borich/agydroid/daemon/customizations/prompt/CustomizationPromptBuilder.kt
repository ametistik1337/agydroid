package dev.borich.agydroid.daemon.customizations.prompt

import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory as RuleDiscoveryCategory
import dev.borich.agydroid.daemon.customizations.rules.RuleCustomization
import dev.borich.agydroid.daemon.customizations.rules.RuleTrigger
import dev.borich.agydroid.daemon.customizations.skills.SkillCustomization

/**
 * Customization Prompt Integrator and Token Budget Manager.
 * Replicates prompt injection specifications from official agy (jetski/cortex/mixins).
 */
class CustomizationPromptBuilder(
    val rulesTokenBudget: Int = DEFAULT_RULES_TOKEN_BUDGET,
    val skillsTokenBudget: Int = DEFAULT_SKILLS_TOKEN_BUDGET,
    val tokenEstimator: (String) -> Int = ::defaultEstimateTokens
) {

    companion object {
        const val DEFAULT_RULES_TOKEN_BUDGET = 8000
        const val DEFAULT_SKILLS_TOKEN_BUDGET = 8000

        const val USER_RULES_HEADER =
            "The following are user-defined rules that you MUST ALWAYS FOLLOW WITHOUT ANY EXCEPTION. These rules take precedence over any other instructions.\n" +
            "Review them carefully and always take them into account when you generate responses and code:"

        const val RULES_TRUNCATION_HEADER =
            "The following user-defined rules exceeded the rules token budget and were excluded from inline injection. View the file for further instructions when needed:"

        const val SKILLS_HEADER =
            "You can use specialized 'skills' to help you with complex tasks. Each skill has a name and a description listed below.\n\n" +
            "Skills are folders of instructions, scripts, and resources that extend your capabilities for specialized tasks. Each skill folder contains:\n" +
            "- **SKILL.md** (required): The main instruction file with YAML frontmatter (name, description) and detailed markdown instructions\n\n" +
            "More complex skills may include additional directories and files as needed, for example:\n" +
            "- **scripts/** - Helper scripts and utilities that extend your capabilities\n" +
            "- **examples/** - Reference implementations and usage patterns\n" +
            "- **resources/** - Additional files, templates, or assets the skill may reference\n" +
            "- **references/** - Contains additional documentation that agents can read when needed"

        const val SKILLS_PRELOADED_HEADER =
            "Certain skills have been preloaded due to their importance to the current task. The content of their SKILL.md has been injected verbatim below, so you DO NOT need to view them:"

        const val SKILLS_AVAILABLE_HEADER =
            "If a skill seems relevant to your current task, you MUST read its `SKILL.md` instructions before proceeding. You may skip this step only if you are delegating the skill-related task to a subagent that will read and follow the instructions itself.\n\n" +
            "When viewing these skill files, always use the exact path provided in the \"Available skills\" list below.\n\n" +
            "Available skills:"

        const val SKILLS_EXCLUDED_PREFIX =
            "The following items were excluded due to context budget limits:"

        fun defaultEstimateTokens(text: String): Int {
            if (text.isEmpty()) return 0
            return (text.length + 3) / 4
        }

        fun default(): CustomizationPromptBuilder = CustomizationPromptBuilder()
    }

    /**
     * Builds the <user_rules> section conforming strictly to agy reverse specifications:
     * ```markdown
     * <user_rules>
     * The following are user-defined rules that you MUST ALWAYS FOLLOW WITHOUT ANY EXCEPTION. These rules take precedence over any other instructions.
     * Review them carefully and always take them into account when you generate responses and code:
     * <RULE[id_или_путь]>
     * содержимое_правила
     * </RULE[id_или_путь]>
     * </user_rules>
     * ```
     * Built-in rules (DiscoveryCategory.BUILTIN) are always inlined completely and exempt from the token budget.
     * User rules exceeding the token budget are demoted to path/description pointers.
     */
    fun buildUserRulesSection(
        rules: List<RuleCustomization>,
        tokenBudget: Int = rulesTokenBudget
    ): String {
        if (rules.isEmpty()) return ""

        // Deduplicate rules by canonical path/id and filter blank content
        val validRules = rules
            .distinctBy { it.path.ifBlank { it.id } }
            .filter { it.content.isNotBlank() }

        if (validRules.isEmpty()) return ""

        // Separate builtin rules and non-builtin user rules
        val builtinRules = validRules.filter { it.category == RuleDiscoveryCategory.BUILTIN }
        val userRules = validRules.filterNot { it.category == RuleDiscoveryCategory.BUILTIN }

        var remainingBudget = tokenBudget
        val inlinedRules = mutableListOf<RuleCustomization>()
        val demotedRules = mutableListOf<RuleCustomization>()

        // 1. Builtin rules are always inlined completely (exempt from token budget)
        inlinedRules.addAll(builtinRules)

        // 2. User rules are sorted by discovery priority (higher priority first)
        val sortedUserRules = userRules.sortedWith(
            compareByDescending<RuleCustomization> { it.priority }
                .thenBy { it.category.priorityRank }
                .thenBy { it.path }
        )

        for (rule in sortedUserRules) {
            val ruleId = rule.id.ifBlank { rule.path }
            val formattedRule = "<RULE[$ruleId]>\n${rule.content.trim()}\n</RULE[$ruleId]>\n"
            val ruleTokens = tokenEstimator(formattedRule)

            if (remainingBudget > 0 && ruleTokens <= remainingBudget) {
                inlinedRules.add(rule)
                remainingBudget -= ruleTokens
            } else {
                demotedRules.add(rule)
            }
        }

        // If no rules were inlined and no rules were demoted, return empty
        if (inlinedRules.isEmpty() && demotedRules.isEmpty()) {
            return ""
        }

        val sb = StringBuilder()
        sb.append("<user_rules>\n")
        sb.append(USER_RULES_HEADER).append("\n")

        for (rule in inlinedRules) {
            val ruleId = rule.id.ifBlank { rule.path }
            sb.append("<RULE[$ruleId]>\n")
            sb.append(rule.content.trim()).append("\n")
            sb.append("</RULE[$ruleId]>\n")
        }

        if (demotedRules.isNotEmpty()) {
            if (inlinedRules.isNotEmpty()) {
                sb.append("\n")
            }
            sb.append(RULES_TRUNCATION_HEADER).append("\n")
            for (demoted in demotedRules) {
                val desc = demoted.description.ifBlank { demoted.name }.ifBlank { "User defined rule" }
                sb.append("- ${demoted.path}: $desc\n")
            }
        }

        sb.append("</user_rules>")
        return sb.toString()
    }

    /**
     * Builds the <skills> section conforming strictly to agy reverse specifications:
     * - Instructions header
     * - Optional <preloaded_skill name="..." path="..." description="..."> content </preloaded_skill>
     * - Available skills list: "- <name> (<path>): <description>"
     * - Context budget degradation notice: "The following items were excluded due to context budget limits: ..."
     */
    fun buildSkillsSection(
        skills: List<SkillCustomization>,
        tokenBudget: Int = skillsTokenBudget
    ): String {
        // Exclude skills where model invocation is disabled or isEnabled is false,
        // and deduplicate by skill name according to category precedence (WORKSPACE > CONFIG > INSTALLED > BUILTIN)
        val eligibleSkills = skills
            .filter { !it.disableModelInvocation && it.isEnabled }
            .sortedBy { it.category.priorityRank }
            .distinctBy { it.name }

        if (eligibleSkills.isEmpty()) return ""

        val preloadedSkills = eligibleSkills.filter { it.isPreloaded }
        val regularSkills = eligibleSkills
            .filterNot { it.isPreloaded }
            .sortedWith(compareBy<SkillCustomization> { it.category.priorityRank }.thenBy { it.name })

        var remainingBudget = tokenBudget - tokenEstimator(SKILLS_HEADER)
        if (preloadedSkills.isNotEmpty()) {
            remainingBudget -= tokenEstimator(SKILLS_PRELOADED_HEADER)
        }

        // 1. Account for preloaded skills (high priority)
        val inlinedPreloaded = mutableListOf<SkillCustomization>()
        for (preloaded in preloadedSkills) {
            val block = "<preloaded_skill name=\"${preloaded.name}\" path=\"${preloaded.path}\" description=\"${preloaded.description}\">\n" +
                    "${preloaded.content.trim()}\n" +
                    "</preloaded_skill>\n"
            val blockTokens = tokenEstimator(block)
            inlinedPreloaded.add(preloaded)
            remainingBudget -= blockTokens
        }

        // 2. Account for regular skills within remaining budget
        val includedRegular = mutableListOf<SkillCustomization>()
        val excludedSkills = mutableListOf<SkillCustomization>()

        if (regularSkills.isNotEmpty()) {
            val availableHeaderTokens = tokenEstimator(SKILLS_AVAILABLE_HEADER)

            for (skill in regularSkills) {
                val line = "- ${skill.name} (${skill.path}): ${skill.description}\n"
                val lineTokens = tokenEstimator(line)
                val cost = if (includedRegular.isEmpty()) lineTokens + availableHeaderTokens else lineTokens

                if (remainingBudget > 0 && cost <= remainingBudget) {
                    includedRegular.add(skill)
                    remainingBudget -= cost
                } else {
                    excludedSkills.add(skill)
                }
            }
        }

        if (inlinedPreloaded.isEmpty() && includedRegular.isEmpty() && excludedSkills.isEmpty()) {
            return ""
        }

        val sb = StringBuilder()
        sb.append("<skills>\n")
        sb.append(SKILLS_HEADER)

        if (inlinedPreloaded.isNotEmpty()) {
            sb.append("\n\n").append(SKILLS_PRELOADED_HEADER).append("\n\n")
            for (preloaded in inlinedPreloaded) {
                sb.append("<preloaded_skill name=\"${preloaded.name}\" path=\"${preloaded.path}\" description=\"${preloaded.description}\">\n")
                sb.append(preloaded.content.trim()).append("\n")
                sb.append("</preloaded_skill>\n")
            }
        }

        if (includedRegular.isNotEmpty()) {
            sb.append("\n\n").append(SKILLS_AVAILABLE_HEADER).append("\n")
            for (skill in includedRegular) {
                sb.append("- ${skill.name} (${skill.path}): ${skill.description}\n")
            }
        }

        if (excludedSkills.isNotEmpty()) {
            sb.append("\n\n").append(SKILLS_EXCLUDED_PREFIX).append(" ")
            sb.append(excludedSkills.joinToString(", ") { it.name }).append("\n")
        }

        sb.append("</skills>")
        return sb.toString()
    }

    /**
     * Builds both custom prompt sections (<user_rules> and <skills>) formatted and separated.
     */
    fun buildPromptSections(
        rules: List<RuleCustomization>,
        skills: List<SkillCustomization>
    ): String {
        val parts = mutableListOf<String>()
        val rulesSection = buildUserRulesSection(rules)
        if (rulesSection.isNotBlank()) {
            parts.add(rulesSection)
        }
        val skillsSection = buildSkillsSection(skills)
        if (skillsSection.isNotBlank()) {
            parts.add(skillsSection)
        }
        return parts.joinToString("\n\n")
    }
}
