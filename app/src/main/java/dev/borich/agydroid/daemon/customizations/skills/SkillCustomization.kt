package dev.borich.agydroid.daemon.customizations.skills

import com.google.gson.annotations.SerializedName
import dev.borich.agydroid.daemon.customizations.rules.DiscoveryCategory
import java.io.File

/**
 * Модель кастомизации скилла (Skills Engine).
 */
data class SkillCustomization(
    @SerializedName("name")
    val name: String,
    @SerializedName("path")
    val path: String,
    @SerializedName("description")
    val description: String,
    @SerializedName("content")
    val content: String,
    @SerializedName("disable_model_invocation")
    val disableModelInvocation: Boolean = false,
    @SerializedName("disable_slash_command")
    val disableSlashCommand: Boolean = false,
    @SerializedName("is_preloaded")
    val isPreloaded: Boolean = false,
    @SerializedName("category")
    val category: DiscoveryCategory = DiscoveryCategory.WORKSPACE,
    @SerializedName("dir_path")
    val dirPath: String = "",
    @SerializedName("is_enabled")
    val isEnabled: Boolean = true,
    @SerializedName("plugin_name")
    val pluginName: String? = null
) {
    val skillDirectory: File
        get() = if (dirPath.isNotBlank()) {
            File(dirPath)
        } else {
            File(path).parentFile ?: File(".")
        }

    val skillFile: File
        get() = File(path)
}

/**
 * Сопутствующий файл скилла (scripts/, references/, examples/, resources/ и т.д.).
 */
data class SkillCompanionFile(
    val name: String,
    val relativePath: String,
    val file: File,
    val sizeBytes: Long,
    val isDirectory: Boolean = false
)
