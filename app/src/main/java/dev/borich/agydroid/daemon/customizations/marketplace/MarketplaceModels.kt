package dev.borich.agydroid.daemon.customizations.marketplace

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

/**
 * Тип элемента маркетплейса: отдельный скилл или комплексный плагин.
 */
enum class MarketplaceItemKind {
    @SerializedName("SKILL", alternate = ["skill", "Skill"])
    SKILL,

    @SerializedName("PLUGIN", alternate = ["plugin", "Plugin"])
    PLUGIN
}

/**
 * Псевдоним для совместимости с UI слоем.
 */
typealias CustomizationType = MarketplaceItemKind

/**
 * Статус установки элемента маркетплейса в локальной конфигурации ~/.gemini/config/.
 */
enum class InstalledStatus {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE
}

/**
 * Состояние операции над элементом (установка, удаление) для UI индикаторов.
 */
enum class ItemOperationState {
    IDLE,
    INSTALLING,
    UNINSTALLING,
    ERROR
}

/**
 * Вкладки экрана маркетплейса.
 */
enum class MarketplaceTab {
    EXPLORE,
    INSTALLED
}

/**
 * Модель элемента каталога маркетплейса (скилл или плагин).
 */
data class MarketplaceItem(
    val id: String,
    val name: String,
    val kind: MarketplaceItemKind,
    val description: String,
    val version: String,
    val author: String,
    val downloadUrl: String? = null,
    val tags: List<String> = emptyList(),
    val installedStatus: InstalledStatus = InstalledStatus.NOT_INSTALLED,
    val isEnabled: Boolean = true,
    val installedVersion: String? = null,
    val displayName: String? = null,
    val iconUrl: String? = null,
    val homepage: String? = null,
    val repository: String? = null,
    val license: String? = null,
    val downloadsCount: Int = 0,
    val files: Map<String, String>? = null
) {
    val type: MarketplaceItemKind get() = kind
    val isInstalled: Boolean get() = installedStatus != InstalledStatus.NOT_INSTALLED
    val effectiveDisplayName: String get() = displayName ?: name
}

/**
 * Модель манифеста плагина (`plugin.json`).
 */
data class PluginManifest(
    val name: String,
    val description: String = "",
    val version: String = "1.0.0",
    val skills: List<String> = emptyList(),
    val rules: List<String> = emptyList(),
    val mcpServers: List<String> = emptyList(),
    val displayName: String? = null,
    val logo: String? = null,
    val author: String? = null,
    val homepage: String? = null,
    val repository: String? = null,
    val license: String? = null,
    val keywords: List<String> = emptyList()
) {
    val effectiveDisplayName: String get() = displayName ?: name
}

/**
 * Каталог элементов маркетплейса.
 */
data class MarketplaceCatalog(
    val version: String = "1.0.0",
    val items: List<MarketplaceItem> = emptyList()
)

/**
 * Состояние активности скилла или плагина в конфигурации (skills.json / plugins.json).
 */
data class CustomizationToggleState(
    val enabled: Boolean = true,
    val version: String? = null,
    val installedAt: Long? = null
)

/**
 * Кастомный десериализатор для CustomizationToggleState, поддерживающий:
 * - Булевы литералы: `true` / `false`
 * - Строковые литералы: `"1.0.0"`
 * - Объекты: `{"enabled": true, "version": "1.0.0", "installedAt": 123456}`
 */
class CustomizationToggleStateDeserializer : JsonDeserializer<CustomizationToggleState> {
    override fun deserialize(
        json: JsonElement,
        typeOfT: Type,
        context: JsonDeserializationContext
    ): CustomizationToggleState {
        if (json.isJsonPrimitive) {
            val prim = json.asJsonPrimitive
            return if (prim.isBoolean) {
                CustomizationToggleState(enabled = prim.asBoolean)
            } else {
                CustomizationToggleState(enabled = true, version = prim.asString)
            }
        }
        if (json.isJsonObject) {
            val obj = json.asJsonObject
            val enabled = obj.get("enabled")?.asBoolean ?: true
            val version = obj.get("version")?.asString
            val installedAt = obj.get("installedAt")?.asLong
            return CustomizationToggleState(
                enabled = enabled,
                version = version,
                installedAt = installedAt
            )
        }
        return CustomizationToggleState(enabled = true)
    }
}

/**
 * Кастомный десериализатор для PluginManifest, устойчивый к разным форматам author
 * (объект {"name": "..."} или строка "..."), а также к отсутствующим полям.
 */
class PluginManifestDeserializer : JsonDeserializer<PluginManifest> {
    override fun deserialize(
        json: JsonElement,
        typeOfT: Type,
        context: JsonDeserializationContext
    ): PluginManifest {
        if (!json.isJsonObject) {
            return PluginManifest(name = "unknown")
        }

        val obj = json.asJsonObject
        val name = obj.get("name")?.asString ?: ""
        val description = obj.get("description")?.asString ?: ""
        val version = obj.get("version")?.asString ?: "1.0.0"
        val displayName = obj.get("displayName")?.asString
        val logo = obj.get("logo")?.asString
        val homepage = obj.get("homepage")?.asString
        val repository = obj.get("repository")?.asString
        val license = obj.get("license")?.asString

        val authorStr = when {
            obj.has("author") && obj.get("author").isJsonObject -> {
                val authorObj = obj.getAsJsonObject("author")
                authorObj.get("name")?.asString ?: authorObj.toString()
            }
            obj.has("author") && obj.get("author").isJsonPrimitive -> {
                obj.get("author").asString
            }
            else -> null
        }

        val skills = parseStringList(obj.get("skills"))
        val rules = parseStringList(obj.get("rules"))
        val mcpServers = parseStringList(obj.get("mcpServers"))
        val keywords = parseStringList(obj.get("keywords"))

        return PluginManifest(
            name = name,
            description = description,
            version = version,
            skills = skills,
            rules = rules,
            mcpServers = mcpServers,
            displayName = displayName,
            logo = logo,
            author = authorStr,
            homepage = homepage,
            repository = repository,
            license = license,
            keywords = keywords
        )
    }

    private fun parseStringList(elem: JsonElement?): List<String> {
        if (elem == null) return emptyList()
        if (elem.isJsonArray) {
            return elem.asJsonArray.mapNotNull {
                if (it.isJsonPrimitive) it.asString else null
            }
        }
        if (elem.isJsonObject) {
            return elem.asJsonObject.keySet().toList()
        }
        return emptyList()
    }
}
