package dev.borich.agydroid.daemon.customizations.skills

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import java.io.File

/**
 * Состояние конфигурации скиллов.
 */
data class SkillsState(
    @SerializedName("disabled")
    val disabled: Set<String> = emptySet(),
    @SerializedName("enabled")
    val enabled: Set<String> = emptySet(),
    @SerializedName("preload")
    val preload: Set<String> = emptySet(),
    @SerializedName("exclude")
    val exclude: Set<String> = emptySet()
)

/**
 * Менеджер состояния включения/выключения скиллов и управления skills.json.
 * Полностью совместим с нативным форматом Google Antigravity (disabled/enabled массивы)
 * и форматом MarketplaceRepository (объект skills с CustomizationToggleState).
 */
class SkillsStateManager(
    val configFile: File
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val lock = Any()

    @Volatile
    private var cachedState: SkillsState? = null

    @Volatile
    private var lastModifiedTime: Long = -1L

    @Volatile
    private var lastFileLength: Long = -1L

    /**
     * Загружает текущее состояние из skills.json (или возвращает кэшированное).
     * Проверяет время изменения файла на диске для автоматической инвалидации кэша.
     */
    fun loadState(forceReload: Boolean = false): SkillsState = synchronized(lock) {
        val currentMtime = if (configFile.exists()) configFile.lastModified() else -1L
        val currentLength = if (configFile.exists()) configFile.length() else -1L

        if (!forceReload && cachedState != null && currentMtime == lastModifiedTime && currentLength == lastFileLength) {
            return cachedState!!
        }

        if (!configFile.exists() || !configFile.isFile) {
            val empty = SkillsState()
            cachedState = empty
            lastModifiedTime = -1L
            lastFileLength = -1L
            return empty
        }

        try {
            val content = configFile.readText(Charsets.UTF_8).trim()
            if (content.isBlank()) {
                val empty = SkillsState()
                cachedState = empty
                lastModifiedTime = currentMtime
                lastFileLength = currentLength
                return empty
            }

            val rootElem = gson.fromJson(content, JsonElement::class.java)
            if (rootElem == null || !rootElem.isJsonObject) {
                val empty = SkillsState()
                cachedState = empty
                lastModifiedTime = currentMtime
                lastFileLength = currentLength
                return empty
            }

            val rootObj = rootElem.asJsonObject
            val disabledSet = mutableSetOf<String>()
            val enabledSet = mutableSetOf<String>()
            val preloadSet = mutableSetOf<String>()
            val excludeSet = mutableSetOf<String>()

            // 1. Чтение массивов disabled, enabled, preload, exclude
            readStringArray(rootObj, "disabled", disabledSet)
            readStringArray(rootObj, "enabled", enabledSet)
            readStringArray(rootObj, "exclude", excludeSet)
            readStringArray(rootObj, "preload", preloadSet)
            readStringArray(rootObj, "preload_skill_names", preloadSet)

            // 2. Чтение полиморфного объекта skills (поддержка boolean и объектов с "enabled")
            if (rootObj.has("skills") && rootObj.get("skills").isJsonObject) {
                val skillsObj = rootObj.getAsJsonObject("skills")
                for ((skillName, valueElem) in skillsObj.entrySet()) {
                    val isSkillActive = when {
                        valueElem.isJsonPrimitive && valueElem.asJsonPrimitive.isBoolean -> {
                            valueElem.asBoolean
                        }
                        valueElem.isJsonObject -> {
                            val innerObj = valueElem.asJsonObject
                            if (innerObj.has("enabled")) {
                                innerObj.get("enabled").asBoolean
                            } else {
                                true
                            }
                        }
                        valueElem.isJsonPrimitive && valueElem.asJsonPrimitive.isString -> {
                            valueElem.asString.equals("true", ignoreCase = true)
                        }
                        else -> true
                    }

                    if (isSkillActive) {
                        enabledSet.add(skillName)
                        disabledSet.remove(skillName)
                    } else {
                        disabledSet.add(skillName)
                        enabledSet.remove(skillName)
                    }
                }
            }

            val state = SkillsState(
                disabled = disabledSet,
                enabled = enabledSet,
                preload = preloadSet,
                exclude = excludeSet
            )
            cachedState = state
            lastModifiedTime = currentMtime
            lastFileLength = currentLength
            state
        } catch (e: Exception) {
            val fallback = SkillsState()
            cachedState = fallback
            lastModifiedTime = currentMtime
            lastFileLength = currentLength
            fallback
        }
    }

    private fun readStringArray(obj: JsonObject, property: String, target: MutableSet<String>) {
        if (obj.has(property) && obj.get(property).isJsonArray) {
            val arr = obj.getAsJsonArray(property)
            for (elem in arr) {
                if (elem.isJsonPrimitive) {
                    target.add(elem.asString)
                }
            }
        }
    }

    /**
     * Сохраняет состояние в skills.json.
     * Сохраняет оба формата: нативные массивы disabled/enabled/preload/exclude
     * и объект skills для гарантированной совместимости с MarketplaceRepository.
     */
    fun saveState(state: SkillsState) = synchronized(lock) {
        cachedState = state
        try {
            configFile.parentFile?.mkdirs()

            // Пытаемся сохранить существующие метаданные в объекте skills (version, installedAt)
            val rootObj = if (configFile.exists() && configFile.isFile) {
                try {
                    val existing = gson.fromJson(configFile.readText(Charsets.UTF_8), JsonElement::class.java)
                    if (existing != null && existing.isJsonObject) existing.asJsonObject else JsonObject()
                } catch (e: Exception) {
                    JsonObject()
                }
            } else {
                JsonObject()
            }

            // Массивы верхнего уровня
            val disabledArr = JsonArray()
            state.disabled.sorted().forEach { disabledArr.add(it) }
            rootObj.add("disabled", disabledArr)

            val enabledArr = JsonArray()
            state.enabled.sorted().forEach { enabledArr.add(it) }
            rootObj.add("enabled", enabledArr)

            val preloadArr = JsonArray()
            state.preload.sorted().forEach { preloadArr.add(it) }
            rootObj.add("preload", preloadArr)

            if (state.exclude.isNotEmpty()) {
                val excludeArr = JsonArray()
                state.exclude.sorted().forEach { excludeArr.add(it) }
                rootObj.add("exclude", excludeArr)
            } else {
                rootObj.remove("exclude")
            }

            // Объект skills для MarketplaceRepository
            val skillsObj = if (rootObj.has("skills") && rootObj.get("skills").isJsonObject) {
                rootObj.getAsJsonObject("skills")
            } else {
                JsonObject()
            }

            for (disabledName in state.disabled) {
                val existingItem = if (skillsObj.has(disabledName) && skillsObj.get(disabledName).isJsonObject) {
                    skillsObj.getAsJsonObject(disabledName)
                } else {
                    JsonObject()
                }
                existingItem.addProperty("enabled", false)
                skillsObj.add(disabledName, existingItem)
            }

            for (enabledName in state.enabled) {
                val existingItem = if (skillsObj.has(enabledName) && skillsObj.get(enabledName).isJsonObject) {
                    skillsObj.getAsJsonObject(enabledName)
                } else {
                    JsonObject()
                }
                existingItem.addProperty("enabled", true)
                skillsObj.add(enabledName, existingItem)
            }

            rootObj.add("skills", skillsObj)

            val jsonText = gson.toJson(rootObj)

            // Атомарная запись через временный файл
            val tempFile = File(configFile.parentFile, "${configFile.name}.tmp")
            tempFile.writeText(jsonText, Charsets.UTF_8)
            if (!tempFile.renameTo(configFile)) {
                configFile.writeText(jsonText, Charsets.UTF_8)
                tempFile.delete()
            }

            lastModifiedTime = configFile.lastModified()
            lastFileLength = configFile.length()
        } catch (e: Exception) {
            // Игнорируем или пробрасываем ошибку ввода/вывода при необходимости
        }
    }

    /**
     * Проверяет, включен ли скилл. По умолчанию скиллы включены,
     * если явно не отключены в disabled или exclude.
     */
    fun isSkillEnabled(skillName: String): Boolean {
        val state = loadState()
        if (state.disabled.contains(skillName) || state.exclude.contains(skillName)) {
            return false
        }
        return true
    }

    /**
     * Включает указанный скилл.
     */
    fun enableSkill(skillName: String) = synchronized(lock) {
        val current = loadState()
        val newDisabled = current.disabled - skillName
        val newExclude = current.exclude - skillName
        val newEnabled = current.enabled + skillName
        saveState(current.copy(disabled = newDisabled, exclude = newExclude, enabled = newEnabled))
    }

    /**
     * Отключает указанный скилл.
     */
    fun disableSkill(skillName: String) = synchronized(lock) {
        val current = loadState()
        val newDisabled = current.disabled + skillName
        val newEnabled = current.enabled - skillName
        saveState(current.copy(disabled = newDisabled, enabled = newEnabled))
    }

    /**
     * Проверяет, помечен ли скилл для предзагрузки в контекст.
     */
    fun isSkillPreloaded(skillName: String): Boolean {
        val state = loadState()
        return state.preload.contains(skillName)
    }

    /**
     * Устанавливает статус предзагрузки скилла.
     */
    fun setSkillPreloaded(skillName: String, preloaded: Boolean) = synchronized(lock) {
        val current = loadState()
        val newPreload = if (preloaded) {
            current.preload + skillName
        } else {
            current.preload - skillName
        }
        saveState(current.copy(preload = newPreload))
    }
}
