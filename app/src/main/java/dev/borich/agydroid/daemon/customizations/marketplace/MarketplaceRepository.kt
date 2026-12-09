package dev.borich.agydroid.daemon.customizations.marketplace

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import dev.borich.agydroid.AgyApplication
import dev.borich.agydroid.daemon.customizations.skills.SkillFrontmatterParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Интерфейс репозитория магазина скиллов и плагинов (Skills & Plugins Marketplace).
 */
interface MarketplaceRepository {
    val baseConfigDir: File
    val skillsDir: File
    val pluginsDir: File
    val skillsJsonFile: File
    val pluginsJsonFile: File
    val configJsonFile: File

    val items: StateFlow<List<MarketplaceItem>> get() = kotlinx.coroutines.flow.MutableStateFlow(emptyList())
    val isRefreshing: StateFlow<Boolean> get() = kotlinx.coroutines.flow.MutableStateFlow(false)

    suspend fun refresh(): Result<List<MarketplaceItem>> = Result.success(emptyList())

    suspend fun loadCatalog(
        remoteUrl: String? = null,
        forceRefresh: Boolean = false
    ): List<MarketplaceItem>

    suspend fun getInstalledItems(): List<MarketplaceItem>

    suspend fun getItem(id: String): MarketplaceItem?

    fun checkInstalledStatus(item: MarketplaceItem): InstalledStatus

    fun getInstalledVersion(item: MarketplaceItem): String?

    fun isItemEnabled(item: MarketplaceItem): Boolean

    suspend fun installSkill(
        name: String,
        skillMdContent: String,
        extraFiles: Map<String, String> = emptyMap(),
        version: String = "1.0.0"
    ): Result<MarketplaceItem>

    suspend fun installSkill(item: MarketplaceItem): Result<MarketplaceItem>

    suspend fun installPlugin(
        name: String,
        manifest: PluginManifest,
        files: Map<String, String> = emptyMap(),
        mcpConfigContent: String? = null
    ): Result<MarketplaceItem>

    suspend fun installPluginFromZip(name: String, zipBytes: ByteArray): Result<MarketplaceItem>

    suspend fun installPlugin(item: MarketplaceItem): Result<MarketplaceItem>

    suspend fun installItem(id: String): Result<MarketplaceItem> =
        getItem(id)?.let { if (it.kind == MarketplaceItemKind.SKILL) installSkill(it) else installPlugin(it) }
            ?: Result.failure(IllegalArgumentException("Item not found: $id"))

    suspend fun deleteSkill(name: String): Result<Boolean>

    suspend fun deletePlugin(name: String): Result<Boolean>

    suspend fun deleteItem(item: MarketplaceItem): Result<Boolean>

    suspend fun uninstallItem(id: String): Result<Boolean> =
        getItem(id)?.let { deleteItem(it) }
            ?: Result.failure(IllegalArgumentException("Item not found: $id"))

    suspend fun toggleSkill(name: String, enabled: Boolean): Result<Boolean>

    suspend fun togglePlugin(name: String, enabled: Boolean): Result<Boolean>

    suspend fun toggleItem(item: MarketplaceItem, enabled: Boolean): Result<Boolean>

    suspend fun toggleItemEnabled(id: String, enabled: Boolean): Result<Boolean> =
        getItem(id)?.let { toggleItem(it, enabled) }
            ?: Result.failure(IllegalArgumentException("Item not found: $id"))
}

/**
 * Продакшен-реализация репозитория маркетплейса скиллов и плагинов.
 */
class DefaultMarketplaceRepository(
    override val baseConfigDir: File = resolveDefaultConfigDir(),
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val gson: Gson = createMarketplaceGson(),
    private val bundledCatalogProvider: (() -> String?)? = null,
    val defaultRemoteUrl: String? = DEFAULT_REMOTE_URL,
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
) : MarketplaceRepository {

    val localCatalogCacheFile: File get() = File(baseConfigDir, "marketplace_cache.json")

    override val skillsDir: File get() = File(baseConfigDir, "skills")
    override val pluginsDir: File get() = File(baseConfigDir, "plugins")
    override val skillsJsonFile: File get() = File(baseConfigDir, "skills.json")
    override val pluginsJsonFile: File get() = File(baseConfigDir, "plugins.json")
    override val configJsonFile: File get() = File(baseConfigDir, "config.json")

    private val mutex = Mutex()

    private val _items = MutableStateFlow<List<MarketplaceItem>>(emptyList())
    override val items: StateFlow<List<MarketplaceItem>> = _items.asStateFlow()

    private val _isRefreshing = MutableStateFlow<Boolean>(false)
    override val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    @Volatile
    private var cachedCatalog: List<MarketplaceItem>? = null

    @Volatile
    private var rawCatalogItems: List<MarketplaceItem>? = null

    companion object {
        private const val TAG = "MarketplaceRepo"

        const val DEFAULT_REMOTE_URL = "https://raw.githubusercontent.com/ametistik1337/agydroid/master/app/src/main/assets/gemini/marketplace_catalog.json"
        const val JSDELIVR_FALLBACK_URL = "https://cdn.jsdelivr.net/gh/ametistik1337/agydroid@master/app/src/main/assets/gemini/marketplace_catalog.json"

        @Volatile
        private var instance: MarketplaceRepository? = null

        fun getInstance(context: Context? = null): MarketplaceRepository {
            return instance ?: synchronized(this) {
                instance ?: DefaultMarketplaceRepository(
                    baseConfigDir = resolveDefaultConfigDir()
                ).also { instance = it }
            }
        }

        fun setInstanceForTesting(repo: MarketplaceRepository?) {
            instance = repo
        }

        fun createMarketplaceGson(): Gson = GsonBuilder()
            .registerTypeAdapter(PluginManifest::class.java, PluginManifestDeserializer())
            .registerTypeAdapter(CustomizationToggleState::class.java, CustomizationToggleStateDeserializer())
            .setPrettyPrinting()
            .create()

        /**
         * Разрешение каталога конфигурации ~/.gemini/config с учетом окружения (Android/Desktop/Root).
         */
        fun resolveDefaultConfigDir(): File {
            // 1. Стандартный домашний каталог пользователя (~/.gemini/config)
            val userHome = System.getProperty("user.home")
            if (!userHome.isNullOrBlank()) {
                val homeConfig = File(userHome, ".gemini/config")
                if (homeConfig.exists() || File(userHome, ".gemini").exists()) {
                    return homeConfig
                }
            }

            // 2. Основной каталог конфигурации в /agents (/agents/.gemini/config)
            val agentsConfig = File("/agents/.gemini/config")
            if (agentsConfig.exists() || File("/agents/.gemini").exists() || File("/agents").canWrite()) {
                return agentsConfig
            }

            // 3. Общий каталог на SD-карте Android (fallback: /sdcard/.gemini/config)
            val sdcardConfig = File("/sdcard/.gemini/config")
            if (sdcardConfig.exists() || File("/sdcard/.gemini").exists()) {
                return sdcardConfig
            }

            // 4. Локальный daemon home (/data/local/tmp/agy_home/.gemini/config)
            val tmpAgyConfig = File("/data/local/tmp/agy_home/.gemini/config")
            if (tmpAgyConfig.exists() || File("/data/local/tmp/agy_home/.gemini").exists()) {
                return tmpAgyConfig
            }

            // 5. Внутренняя память приложения (fallback для тестов и безрутового режима)
            try {
                val app = AgyApplication.instance
                val appConfig = File(app.filesDir, "gemini/config")
                return appConfig
            } catch (e: Throwable) {
                // Игнорируем вне Android Runtime
            }

            // 6. Дефолтный путь по умолчанию
            return agentsConfig
        }

        /**
         * Сравнение двух версий SemVer (например "1.2.0" и "1.1.5").
         * Возвращает положительное число если v1 > v2, 0 если равны, отрицательное если v1 < v2.
         */
        fun compareSemVer(v1: String?, v2: String?): Int {
            if (v1 == null && v2 == null) return 0
            if (v1 == null) return -1
            if (v2 == null) return 1

            val clean1 = v1.trim().removePrefix("v")
            val clean2 = v2.trim().removePrefix("v")

            val parts1 = clean1.split(".", "-")
            val parts2 = clean2.split(".", "-")

            val maxLen = maxOf(parts1.size, parts2.size)
            for (i in 0 until maxLen) {
                val p1 = parts1.getOrNull(i) ?: "0"
                val p2 = parts2.getOrNull(i) ?: "0"

                val num1 = p1.toLongOrNull()
                val num2 = p2.toLongOrNull()

                if (num1 != null && num2 != null) {
                    val cmp = num1.compareTo(num2)
                    if (cmp != 0) return cmp
                } else {
                    val cmp = p1.compareTo(p2, ignoreCase = true)
                    if (cmp != 0) return cmp
                }
            }
            return 0
        }
    }

    override suspend fun refresh(): Result<List<MarketplaceItem>> = withContext(Dispatchers.IO) {
        _isRefreshing.value = true
        try {
            val list = loadCatalog(remoteUrl = defaultRemoteUrl, forceRefresh = true)
            _items.value = list
            Result.success(list)
        } catch (e: Exception) {
            Log.e(TAG, "Failed refreshing catalog: ${e.message}", e)
            Result.failure(e)
        } finally {
            _isRefreshing.value = false
        }
    }

    override suspend fun loadCatalog(
        remoteUrl: String?,
        forceRefresh: Boolean
    ): List<MarketplaceItem> = withContext(Dispatchers.IO) {
        val effectiveRemoteUrl = remoteUrl ?: defaultRemoteUrl
        mutex.withLock {
            if (forceRefresh) {
                cachedCatalog = null
                rawCatalogItems = null
            } else if (cachedCatalog != null) {
                val enriched = enrichItems(cachedCatalog!!)
                _items.value = enriched
                return@withLock enriched
            }

            val baseItems = mutableMapOf<String, MarketplaceItem>()

            // 1. Загрузка встроенного манифеста каталога (или локального кэша)
            val raw = rawCatalogItems ?: run {
                val localCatalogJson = loadBundledCatalogJson()
                if (!localCatalogJson.isNullOrBlank()) {
                    parseCatalogJson(localCatalogJson)
                } else emptyList()
            }.also { rawCatalogItems = it }

            raw.forEach { baseItems[it.id] = it }

            // 2. Если forceRefresh и задан remoteUrl — синхронно запрашиваем удаленный каталог
            if (forceRefresh && !effectiveRemoteUrl.isNullOrBlank()) {
                val remoteItems = fetchRemoteCatalog(effectiveRemoteUrl)
                if (remoteItems != null && remoteItems.isNotEmpty()) {
                    remoteItems.forEach { baseItems[it.id] = it }
                    rawCatalogItems = baseItems.values.toList()
                }
            }

            // 3. Дискавери локально установленных скиллов и плагинов, которых нет в каталоге
            val localInstalled = discoverInstalledItems()
            localInstalled.forEach { installed ->
                if (!baseItems.containsKey(installed.id)) {
                    baseItems[installed.id] = installed
                }
            }

            val finalItems = baseItems.values.toList()
            cachedCatalog = finalItems
            val enriched = enrichItems(finalItems)
            _items.value = enriched

            // 4. Фоновое обновление каталога с публичного URL при наличии сети (не блокируя UI)
            if (!forceRefresh && !effectiveRemoteUrl.isNullOrBlank() && bundledCatalogProvider == null) {
                launchBackgroundCatalogUpdate(effectiveRemoteUrl)
            }

            enriched
        }
    }

    private fun fetchRemoteCatalog(url: String): List<MarketplaceItem>? {
        val urlsToTry = mutableListOf(url)
        if (url == DEFAULT_REMOTE_URL) {
            urlsToTry.add(JSDELIVR_FALLBACK_URL)
        }

        for (u in urlsToTry) {
            try {
                val request = Request.Builder()
                    .url(u)
                    .header("User-Agent", "AgyDroid-Marketplace/1.0")
                    .build()

                val bodyStr: String? = okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        response.body?.string()
                    } else {
                        Log.w(TAG, "Failed to fetch remote catalog from $u: HTTP ${response.code}")
                        null
                    }
                }
                if (!bodyStr.isNullOrBlank()) {
                    val parsed = parseCatalogJson(bodyStr)
                    if (parsed.isNotEmpty()) {
                        Log.i(TAG, "Successfully loaded ${parsed.size} items from $u")
                        saveCatalogCacheAtomic(bodyStr)
                        return parsed
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error fetching remote catalog from $u: ${e.message}")
            }
        }
        return null
    }

    private fun saveCatalogCacheAtomic(jsonStr: String) {
        runCatching {
            val parent = localCatalogCacheFile.parentFile ?: return@runCatching
            parent.mkdirs()
            val tempFile = File.createTempFile("mkt_cache_", ".tmp", parent)
            tempFile.writeText(jsonStr)
            if (!tempFile.renameTo(localCatalogCacheFile)) {
                tempFile.copyTo(localCatalogCacheFile, overwrite = true)
                tempFile.delete()
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed saving catalog cache atomically: ${e.message}")
        }
    }

    private fun launchBackgroundCatalogUpdate(url: String) {
        coroutineScope.launch {
            try {
                val remoteItems = fetchRemoteCatalog(url)
                if (remoteItems != null && remoteItems.isNotEmpty()) {
                    mutex.withLock {
                        val current = rawCatalogItems ?: emptyList()
                        val merged = current.associateBy { it.id }.toMutableMap()
                        remoteItems.forEach { merged[it.id] = it }
                        val updatedList = merged.values.toList()
                        rawCatalogItems = updatedList
                        val reloaded = loadCatalogInternal()
                        _items.value = reloaded
                        Log.i(TAG, "Background update complete. Catalog now has ${updatedList.size} items.")
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Background catalog update silent error: ${e.message}")
            }
        }
    }

    override suspend fun getInstalledItems(): List<MarketplaceItem> = withContext(Dispatchers.IO) {
        val all = loadCatalog(forceRefresh = false)
        all.filter { it.installedStatus != InstalledStatus.NOT_INSTALLED }
    }

    override suspend fun getItem(id: String): MarketplaceItem? = withContext(Dispatchers.IO) {
        loadCatalog().find { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) }
    }

    override fun checkInstalledStatus(item: MarketplaceItem): InstalledStatus {
        val targetDir = when (item.kind) {
            MarketplaceItemKind.SKILL -> resolveSkillDir(item.name)
            MarketplaceItemKind.PLUGIN -> resolvePluginDir(item.name)
        }

        val markerExists = when (item.kind) {
            MarketplaceItemKind.SKILL -> File(targetDir, "SKILL.md").exists()
            MarketplaceItemKind.PLUGIN -> File(targetDir, "plugin.json").exists()
        }

        if (!markerExists) {
            return InstalledStatus.NOT_INSTALLED
        }

        val installedVer = getInstalledVersion(item)
        if (installedVer != null && compareSemVer(item.version, installedVer) > 0) {
            return InstalledStatus.UPDATE_AVAILABLE
        }

        return InstalledStatus.INSTALLED
    }

    override fun getInstalledVersion(item: MarketplaceItem): String? {
        when (item.kind) {
            MarketplaceItemKind.SKILL -> {
                val skillsMap = loadSkillsConfig()
                skillsMap[item.name]?.version?.let { return it }
                skillsMap[item.id]?.version?.let { return it }

                // Парсинг фронтматтера SKILL.md
                val skillFile = File(resolveSkillDir(item.name), "SKILL.md")
                if (skillFile.exists()) {
                    val text = runCatching { skillFile.readText() }.getOrNull() ?: ""
                    val versionRegex = Regex("(?m)^version:\\s*[\"']?([^\"'\\s\\n\\r]+)[\"']?")
                    versionRegex.find(text)?.groupValues?.getOrNull(1)?.let { return it }
                }
                return if (skillFile.exists()) "1.0.0" else null
            }
            MarketplaceItemKind.PLUGIN -> {
                val pluginsMap = loadPluginsConfig()
                pluginsMap[item.name]?.version?.let { return it }
                pluginsMap[item.id]?.version?.let { return it }

                val pluginJsonFile = File(resolvePluginDir(item.name), "plugin.json")
                if (pluginJsonFile.exists()) {
                    try {
                        val manifest = gson.fromJson(pluginJsonFile.readText(), PluginManifest::class.java)
                        return manifest.version
                    } catch (e: Exception) {
                        Log.d(TAG, "Error parsing plugin.json for ${item.name}: ${e.message}")
                    }
                }
                return if (pluginJsonFile.exists()) "1.0.0" else null
            }
        }
    }

    override fun isItemEnabled(item: MarketplaceItem): Boolean {
        when (item.kind) {
            MarketplaceItemKind.SKILL -> {
                val map = loadSkillsConfig()
                val entry = map[item.name] ?: map[item.id]
                return entry?.enabled ?: true
            }
            MarketplaceItemKind.PLUGIN -> {
                val map = loadPluginsConfig()
                val entry = map[item.name] ?: map[item.id]
                if (entry != null) return entry.enabled

                // Проверяем config.json
                val configJson = loadJsonFile(configJsonFile)
                if (configJson != null && configJson.has("plugins") && configJson.get("plugins").isJsonObject) {
                    val pluginsObj = configJson.getAsJsonObject("plugins")
                    val pluginEntry = pluginsObj.get(item.name) ?: pluginsObj.get(item.id)
                    if (pluginEntry != null && pluginEntry.isJsonObject) {
                        val pObj = pluginEntry.asJsonObject
                        if (pObj.has("enabled")) {
                            return pObj.get("enabled").asBoolean
                        }
                    }
                }
                return true
            }
        }
    }

    private fun validateSafeName(name: String, kind: String) {
        if (name.isBlank()) {
            throw IllegalArgumentException("$kind name cannot be blank")
        }
        if (name.contains("..") || name.contains('/') || name.contains('\\') || name.contains('\u0000')) {
            throw SecurityException("Illegal directory traversal characters in $kind name: $name")
        }
    }

    private fun ensurePathContained(targetFile: File, parentDir: File, description: String) {
        val canonicalParent = parentDir.canonicalPath
        val canonicalTarget = targetFile.canonicalPath
        if (!canonicalTarget.startsWith(canonicalParent + File.separator) && canonicalTarget != canonicalParent) {
            throw SecurityException("Path traversal attempt in $description: ${targetFile.path}")
        }
    }

    private fun isZipArchive(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()
    }

    override suspend fun installSkill(
        name: String,
        skillMdContent: String,
        extraFiles: Map<String, String>,
        version: String
    ): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Skill")
                val targetDir = File(skillsDir, name)
                ensurePathContained(targetDir, skillsDir, "skill directory")
                if (!targetDir.exists()) {
                    targetDir.mkdirs()
                }

                // 1. Запись SKILL.md
                val skillMdFile = File(targetDir, "SKILL.md")
                skillMdFile.writeText(skillMdContent)

                // 2. Запись дополнительных файлов с проверкой на traversal
                for ((relPath, content) in extraFiles) {
                    val f = File(targetDir, relPath)
                    ensurePathContained(f, targetDir, "extra file $relPath")
                    f.parentFile?.mkdirs()
                    f.writeText(content)
                }

                val frontmatterVer = extractVersionFromSkillMd(skillMdContent)
                val effectiveVersion = if (version == "1.0.0" && frontmatterVer != null) frontmatterVer else version

                // 3. Регистрация в skills.json
                val skillsMap = loadSkillsConfig().toMutableMap()
                skillsMap[name] = CustomizationToggleState(
                    enabled = true,
                    version = effectiveVersion,
                    installedAt = System.currentTimeMillis()
                )
                saveSkillsConfig(skillsMap)

                val desc = extractDescriptionFromSkillMd(skillMdContent)

                val item = MarketplaceItem(
                    id = name,
                    name = name,
                    kind = MarketplaceItemKind.SKILL,
                    description = desc,
                    version = effectiveVersion,
                    author = "User",
                    installedStatus = InstalledStatus.INSTALLED,
                    isEnabled = true,
                    installedVersion = effectiveVersion
                )

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(item)
            } catch (e: Exception) {
                Log.e(TAG, "Failed installing skill $name: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    suspend fun installSkillFromZip(
        name: String,
        zipBytes: ByteArray,
        version: String = "1.0.0"
    ): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Skill")
                val targetDir = File(skillsDir, name)
                ensurePathContained(targetDir, skillsDir, "skill directory")
                if (!targetDir.exists()) {
                    targetDir.mkdirs()
                }

                ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val file = File(targetDir, entry.name)
                        ensurePathContained(file, targetDir, "zip entry ${entry.name}")
                        if (entry.isDirectory) {
                            file.mkdirs()
                        } else {
                            file.parentFile?.mkdirs()
                            FileOutputStream(file).use { fos ->
                                zis.copyTo(fos)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }

                val skillMdFile = File(targetDir, "SKILL.md")
                val desc = if (skillMdFile.exists()) {
                    extractDescriptionFromSkillMd(skillMdFile.readText())
                } else ""

                val frontmatterVer = if (skillMdFile.exists()) extractVersionFromSkillMd(skillMdFile.readText()) else null
                val effectiveVersion = if (version == "1.0.0" && frontmatterVer != null) frontmatterVer else version

                val skillsMap = loadSkillsConfig().toMutableMap()
                skillsMap[name] = CustomizationToggleState(
                    enabled = true,
                    version = effectiveVersion,
                    installedAt = System.currentTimeMillis()
                )
                saveSkillsConfig(skillsMap)

                val item = MarketplaceItem(
                    id = name,
                    name = name,
                    kind = MarketplaceItemKind.SKILL,
                    description = desc,
                    version = effectiveVersion,
                    author = "Remote",
                    installedStatus = InstalledStatus.INSTALLED,
                    isEnabled = true,
                    installedVersion = effectiveVersion
                )

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(item)
            } catch (e: Exception) {
                Log.e(TAG, "Failed installing skill $name from ZIP: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun installSkill(item: MarketplaceItem): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        // Если задан downloadUrl — пробуем скачать удаленно
        if (!item.downloadUrl.isNullOrBlank()) {
            try {
                val request = Request.Builder()
                    .url(item.downloadUrl)
                    .header("User-Agent", "AgyDroid-Marketplace/1.0")
                    .build()

                val bytes = okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} downloading skill from ${item.downloadUrl}")
                    }
                    response.body?.bytes() ?: throw IOException("Empty body from ${item.downloadUrl}")
                }

                if (isZipArchive(bytes) || item.downloadUrl.endsWith(".zip", ignoreCase = true)) {
                    return@withContext installSkillFromZip(item.name, bytes, item.version)
                } else {
                    val text = String(bytes, Charsets.UTF_8)
                    val extraFiles = item.files?.filterKeys { it != "SKILL.md" } ?: emptyMap()
                    return@withContext installSkill(item.name, text, extraFiles, item.version)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed downloading skill ${item.name} from ${item.downloadUrl}: ${e.message}")
                if (item.files == null || item.files.isEmpty()) {
                    return@withContext Result.failure(e)
                }
            }
        }

        val skillContent = item.files?.get("SKILL.md")
            ?: "---\nname: ${item.name}\ndescription: ${item.description}\nversion: ${item.version}\n---\n# ${item.effectiveDisplayName}\n\n${item.description}\n"

        val extraFiles = item.files?.filterKeys { it != "SKILL.md" } ?: emptyMap()
        installSkill(item.name, skillContent, extraFiles, item.version)
    }

    override suspend fun installPlugin(
        name: String,
        manifest: PluginManifest,
        files: Map<String, String>,
        mcpConfigContent: String?
    ): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Plugin")
                val targetDir = File(pluginsDir, name)
                ensurePathContained(targetDir, pluginsDir, "plugin directory")
                if (!targetDir.exists()) {
                    targetDir.mkdirs()
                }

                // 1. Запись plugin.json
                val pluginJsonFile = File(targetDir, "plugin.json")
                pluginJsonFile.writeText(gson.toJson(manifest))

                // 2. Запись mcp_config.json если задан
                if (!mcpConfigContent.isNullOrBlank()) {
                    val mcpFile = File(targetDir, "mcp_config.json")
                    ensurePathContained(mcpFile, targetDir, "mcp_config.json")
                    mcpFile.writeText(mcpConfigContent)
                }

                // 3. Запись сопутствующих файлов с проверкой на traversal
                for ((relPath, content) in files) {
                    val f = File(targetDir, relPath)
                    ensurePathContained(f, targetDir, "plugin file $relPath")
                    f.parentFile?.mkdirs()
                    f.writeText(content)
                }

                // 4. Регистрация в plugins.json
                val pluginsMap = loadPluginsConfig().toMutableMap()
                pluginsMap[name] = CustomizationToggleState(
                    enabled = true,
                    version = manifest.version,
                    installedAt = System.currentTimeMillis()
                )
                savePluginsConfig(pluginsMap)

                // 5. Синхронизация в config.json
                syncPluginWithConfigJson(name, enabled = true, version = manifest.version)

                val item = MarketplaceItem(
                    id = name,
                    name = name,
                    displayName = manifest.displayName ?: name,
                    kind = MarketplaceItemKind.PLUGIN,
                    description = manifest.description,
                    version = manifest.version,
                    author = manifest.author ?: "Unknown",
                    tags = manifest.keywords,
                    installedStatus = InstalledStatus.INSTALLED,
                    isEnabled = true,
                    installedVersion = manifest.version
                )

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(item)
            } catch (e: Exception) {
                Log.e(TAG, "Failed installing plugin $name: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun installPluginFromZip(name: String, zipBytes: ByteArray): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Plugin")
                val targetDir = File(pluginsDir, name)
                ensurePathContained(targetDir, pluginsDir, "plugin directory")
                if (!targetDir.exists()) {
                    targetDir.mkdirs()
                }

                // Безопасная распаковка ZIP с защитой от Zip Slip
                ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val file = File(targetDir, entry.name)
                        ensurePathContained(file, targetDir, "zip entry ${entry.name}")

                        if (entry.isDirectory) {
                            file.mkdirs()
                        } else {
                            file.parentFile?.mkdirs()
                            FileOutputStream(file).use { fos ->
                                zis.copyTo(fos)
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }

                // Проверяем наличие plugin.json
                val pluginJsonFile = File(targetDir, "plugin.json")
                val manifest = if (pluginJsonFile.exists()) {
                    gson.fromJson(pluginJsonFile.readText(), PluginManifest::class.java)
                } else {
                    PluginManifest(name = name, version = "1.0.0")
                }

                // Регистрация в plugins.json
                val pluginsMap = loadPluginsConfig().toMutableMap()
                pluginsMap[name] = CustomizationToggleState(
                    enabled = true,
                    version = manifest.version,
                    installedAt = System.currentTimeMillis()
                )
                savePluginsConfig(pluginsMap)
                syncPluginWithConfigJson(name, enabled = true, version = manifest.version)

                val item = MarketplaceItem(
                    id = name,
                    name = name,
                    displayName = manifest.displayName ?: name,
                    kind = MarketplaceItemKind.PLUGIN,
                    description = manifest.description,
                    version = manifest.version,
                    author = manifest.author ?: "Unknown",
                    installedStatus = InstalledStatus.INSTALLED,
                    isEnabled = true,
                    installedVersion = manifest.version
                )

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(item)
            } catch (e: Exception) {
                Log.e(TAG, "Failed installing plugin $name from ZIP: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun installPlugin(item: MarketplaceItem): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        // Если задан downloadUrl — пробуем скачать удаленно
        if (!item.downloadUrl.isNullOrBlank()) {
            try {
                val request = Request.Builder()
                    .url(item.downloadUrl)
                    .header("User-Agent", "AgyDroid-Marketplace/1.0")
                    .build()

                val bytes = okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} downloading plugin from ${item.downloadUrl}")
                    }
                    response.body?.bytes() ?: throw IOException("Empty body from ${item.downloadUrl}")
                }

                if (isZipArchive(bytes) || item.downloadUrl.endsWith(".zip", ignoreCase = true)) {
                    return@withContext installPluginFromZip(item.name, bytes)
                } else {
                    val text = String(bytes, Charsets.UTF_8)
                    val manifest = gson.fromJson(text, PluginManifest::class.java)
                    return@withContext installPlugin(item.name, manifest, item.files ?: emptyMap(), null)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed downloading plugin ${item.name} from ${item.downloadUrl}: ${e.message}")
                if (item.files == null || item.files.isEmpty()) {
                    return@withContext Result.failure(e)
                }
            }
        }

        val manifest = PluginManifest(
            name = item.name,
            displayName = item.effectiveDisplayName,
            version = item.version,
            description = item.description,
            author = item.author,
            homepage = item.homepage,
            repository = item.repository,
            license = item.license,
            keywords = item.tags
        )

        val files = item.files ?: emptyMap()
        installPlugin(item.name, manifest, files, null)
    }

    override suspend fun installItem(id: String): Result<MarketplaceItem> = withContext(Dispatchers.IO) {
        val all = loadCatalog()
        val item = all.find { it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true) }
            ?: return@withContext Result.failure(IllegalArgumentException("Item not found in catalog: $id"))

        when (item.kind) {
            MarketplaceItemKind.SKILL -> installSkill(item)
            MarketplaceItemKind.PLUGIN -> installPlugin(item)
        }
    }

    override suspend fun deleteSkill(name: String): Result<Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Skill")
                val targetDir = resolveSkillDir(name)
                ensurePathContained(targetDir, skillsDir, "skill directory")
                val deleted = if (targetDir.exists()) targetDir.deleteRecursively() else true

                val skillsMap = loadSkillsConfig().toMutableMap()
                skillsMap.remove(name)
                skillsMap.remove(name.lowercase())
                saveSkillsConfig(skillsMap)

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(deleted)
            } catch (e: Exception) {
                Log.e(TAG, "Failed deleting skill $name: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun deletePlugin(name: String): Result<Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                validateSafeName(name, "Plugin")
                val targetDir = resolvePluginDir(name)
                ensurePathContained(targetDir, pluginsDir, "plugin directory")
                val deleted = if (targetDir.exists()) targetDir.deleteRecursively() else true

                val pluginsMap = loadPluginsConfig().toMutableMap()
                pluginsMap.remove(name)
                pluginsMap.remove(name.lowercase())
                savePluginsConfig(pluginsMap)

                // Удаляем или отключаем в config.json
                removePluginFromConfigJson(name)

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(deleted)
            } catch (e: Exception) {
                Log.e(TAG, "Failed deleting plugin $name: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun deleteItem(item: MarketplaceItem): Result<Boolean> = when (item.kind) {
        MarketplaceItemKind.SKILL -> deleteSkill(item.name)
        MarketplaceItemKind.PLUGIN -> deletePlugin(item.name)
    }

    override suspend fun uninstallItem(id: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val item = getItem(id)
        if (item != null) {
            deleteItem(item)
        } else {
            // Если в каталоге не найден, пробуем удалить как скилл или как плагин
            val s = deleteSkill(id)
            if (s.isSuccess && s.getOrNull() == true) return@withContext s
            deletePlugin(id)
        }
    }

    override suspend fun toggleSkill(name: String, enabled: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val skillsMap = loadSkillsConfig().toMutableMap()
                val current = skillsMap[name] ?: CustomizationToggleState(enabled = !enabled)
                skillsMap[name] = current.copy(enabled = enabled)
                saveSkillsConfig(skillsMap)

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(true)
            } catch (e: Exception) {
                Log.e(TAG, "Failed toggling skill $name to $enabled: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun togglePlugin(name: String, enabled: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val pluginsMap = loadPluginsConfig().toMutableMap()
                val current = pluginsMap[name] ?: CustomizationToggleState(enabled = !enabled)
                pluginsMap[name] = current.copy(enabled = enabled)
                savePluginsConfig(pluginsMap)

                syncPluginWithConfigJson(name, enabled = enabled, version = current.version)

                val reloaded = loadCatalogInternal()
                _items.value = reloaded
                Result.success(true)
            } catch (e: Exception) {
                Log.e(TAG, "Failed toggling plugin $name to $enabled: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun toggleItem(item: MarketplaceItem, enabled: Boolean): Result<Boolean> = when (item.kind) {
        MarketplaceItemKind.SKILL -> toggleSkill(item.name, enabled)
        MarketplaceItemKind.PLUGIN -> togglePlugin(item.name, enabled)
    }

    override suspend fun toggleItemEnabled(id: String, enabled: Boolean): Result<Boolean> = withContext(Dispatchers.IO) {
        val item = getItem(id)
        if (item != null) {
            toggleItem(item, enabled)
        } else {
            val s = toggleSkill(id, enabled)
            if (s.isSuccess) return@withContext s
            togglePlugin(id, enabled)
        }
    }

    // --- Внутренние вспомогательные методы ---

    private fun loadCatalogInternal(): List<MarketplaceItem> {
        val baseItems = mutableMapOf<String, MarketplaceItem>()
        val raw = rawCatalogItems ?: run {
            val localCatalogJson = loadBundledCatalogJson()
            if (!localCatalogJson.isNullOrBlank()) {
                parseCatalogJson(localCatalogJson)
            } else emptyList()
        }.also { rawCatalogItems = it }

        raw.forEach { baseItems[it.id] = it }

        val localInstalled = discoverInstalledItems()
        localInstalled.forEach { installed ->
            if (!baseItems.containsKey(installed.id)) {
                baseItems[installed.id] = installed
            }
        }
        val all = baseItems.values.toList()
        cachedCatalog = all
        return enrichItems(all)
    }

    private fun resolveSkillDir(name: String): File {
        val byName = File(skillsDir, name)
        if (byName.exists()) return byName
        val byId = File(skillsDir, name.lowercase())
        return if (byId.exists()) byId else byName
    }

    private fun resolvePluginDir(name: String): File {
        val byName = File(pluginsDir, name)
        if (byName.exists()) return byName
        val byId = File(pluginsDir, name.lowercase())
        return if (byId.exists()) byId else byName
    }

    private fun enrichItems(items: List<MarketplaceItem>): List<MarketplaceItem> {
        val skillsConfig = loadSkillsConfig()
        val pluginsConfig = loadPluginsConfig()
        val configJson = loadJsonFile(configJsonFile)
        val pluginsObj = if (configJson != null && configJson.has("plugins") && configJson.get("plugins").isJsonObject) {
            configJson.getAsJsonObject("plugins")
        } else null

        val installedSkillNames = HashSet<String>()
        if (skillsDir.exists() && skillsDir.isDirectory) {
            skillsDir.listFiles()?.forEach { dir ->
                if (dir.isDirectory && File(dir, "SKILL.md").exists()) {
                    installedSkillNames.add(dir.name)
                    installedSkillNames.add(dir.name.lowercase())
                }
            }
        }

        val installedPluginNames = HashSet<String>()
        if (pluginsDir.exists() && pluginsDir.isDirectory) {
            pluginsDir.listFiles()?.forEach { dir ->
                if (dir.isDirectory && File(dir, "plugin.json").exists()) {
                    installedPluginNames.add(dir.name)
                    installedPluginNames.add(dir.name.lowercase())
                }
            }
        }

        return items.map { item ->
            when (item.kind) {
                MarketplaceItemKind.SKILL -> {
                    val isInstalledDir = installedSkillNames.contains(item.name) ||
                            installedSkillNames.contains(item.name.lowercase()) ||
                            installedSkillNames.contains(item.id) ||
                            installedSkillNames.contains(item.id.lowercase())
                    if (!isInstalledDir) {
                        item.copy(
                            installedStatus = InstalledStatus.NOT_INSTALLED,
                            isEnabled = true,
                            installedVersion = null
                        )
                    } else {
                        val state = skillsConfig[item.name] ?: skillsConfig[item.id]
                        val version = state?.version ?: run {
                            val skillFile = File(resolveSkillDir(item.name), "SKILL.md")
                            if (skillFile.exists()) {
                                extractVersionFromSkillMd(skillFile.readText()) ?: "1.0.0"
                            } else "1.0.0"
                        }
                        val enabled = state?.enabled ?: true
                        val status = if (compareSemVer(item.version, version) > 0) {
                            InstalledStatus.UPDATE_AVAILABLE
                        } else {
                            InstalledStatus.INSTALLED
                        }
                        item.copy(
                            installedStatus = status,
                            isEnabled = enabled,
                            installedVersion = version
                        )
                    }
                }
                MarketplaceItemKind.PLUGIN -> {
                    val isInstalledDir = installedPluginNames.contains(item.name) ||
                            installedPluginNames.contains(item.name.lowercase()) ||
                            installedPluginNames.contains(item.id) ||
                            installedPluginNames.contains(item.id.lowercase())
                    if (!isInstalledDir) {
                        item.copy(
                            installedStatus = InstalledStatus.NOT_INSTALLED,
                            isEnabled = true,
                            installedVersion = null
                        )
                    } else {
                        val state = pluginsConfig[item.name] ?: pluginsConfig[item.id]
                        val version = state?.version ?: run {
                            val pluginJsonFile = File(resolvePluginDir(item.name), "plugin.json")
                            if (pluginJsonFile.exists()) {
                                runCatching {
                                    gson.fromJson(pluginJsonFile.readText(), PluginManifest::class.java).version
                                }.getOrNull() ?: "1.0.0"
                            } else "1.0.0"
                        }
                        val enabled = state?.enabled ?: run {
                            val pluginEntry = pluginsObj?.get(item.name) ?: pluginsObj?.get(item.id)
                            if (pluginEntry != null && pluginEntry.isJsonObject && pluginEntry.asJsonObject.has("enabled")) {
                                pluginEntry.asJsonObject.get("enabled").asBoolean
                            } else true
                        }
                        val status = if (compareSemVer(item.version, version) > 0) {
                            InstalledStatus.UPDATE_AVAILABLE
                        } else {
                            InstalledStatus.INSTALLED
                        }
                        item.copy(
                            installedStatus = status,
                            isEnabled = enabled,
                            installedVersion = version
                        )
                    }
                }
            }
        }
    }

    private fun discoverInstalledItems(): List<MarketplaceItem> {
        val result = mutableListOf<MarketplaceItem>()

        // 1. Поиск установленных скиллов
        if (skillsDir.exists() && skillsDir.isDirectory) {
            skillsDir.listFiles()?.forEach { dir ->
                if (dir.isDirectory) {
                    val skillMd = File(dir, "SKILL.md")
                    if (skillMd.exists()) {
                        val name = dir.name
                        val skillText = runCatching { skillMd.readText() }.getOrNull() ?: ""
                        val desc = extractDescriptionFromSkillMd(skillText)
                        val dummyItem = MarketplaceItem(
                            id = name,
                            name = name,
                            kind = MarketplaceItemKind.SKILL,
                            description = desc,
                            version = "1.0.0",
                            author = "Local"
                        )
                        val detectedVer = getInstalledVersion(dummyItem) ?: "1.0.0"
                        val enabled = isItemEnabled(dummyItem)

                        result.add(
                            MarketplaceItem(
                                id = name,
                                name = name,
                                kind = MarketplaceItemKind.SKILL,
                                description = desc.ifBlank { "Локально установленный навык $name" },
                                version = detectedVer,
                                author = "Local",
                                installedStatus = InstalledStatus.INSTALLED,
                                isEnabled = enabled,
                                installedVersion = detectedVer
                            )
                        )
                    }
                }
            }
        }

        // 2. Поиск установленных плагинов
        if (pluginsDir.exists() && pluginsDir.isDirectory) {
            pluginsDir.listFiles()?.forEach { dir ->
                if (dir.isDirectory) {
                    val pluginJson = File(dir, "plugin.json")
                    if (pluginJson.exists()) {
                        val name = dir.name
                        try {
                            val manifest = gson.fromJson(pluginJson.readText(), PluginManifest::class.java)
                            val pluginName = manifest.name.ifBlank { name }
                            val dummyItem = MarketplaceItem(
                                id = pluginName,
                                name = pluginName,
                                kind = MarketplaceItemKind.PLUGIN,
                                description = manifest.description,
                                version = manifest.version,
                                author = manifest.author ?: "Local"
                            )
                            val detectedVer = getInstalledVersion(dummyItem) ?: manifest.version
                            val enabled = isItemEnabled(dummyItem)

                            result.add(
                                MarketplaceItem(
                                    id = pluginName,
                                    name = pluginName,
                                    displayName = manifest.displayName ?: name,
                                    kind = MarketplaceItemKind.PLUGIN,
                                    description = manifest.description.ifBlank { "Локально установленный плагин $name" },
                                    version = detectedVer,
                                    author = manifest.author ?: "Local",
                                    tags = manifest.keywords,
                                    installedStatus = InstalledStatus.INSTALLED,
                                    isEnabled = enabled,
                                    installedVersion = detectedVer
                                )
                            )
                        } catch (e: Exception) {
                            Log.d(TAG, "Error discovering plugin at ${dir.path}: ${e.message}")
                        }
                    }
                }
            }
        }

        return result
    }

    private fun extractDescriptionFromSkillMd(content: String): String {
        val parsed = runCatching { SkillFrontmatterParser.parse(content) }.getOrNull()
        if (parsed != null && parsed.description.isNotBlank()) {
            return parsed.description.trim()
        }

        val clean = content.removePrefix("\uFEFF").trim()
        if (clean.startsWith("---")) {
            val endIdx = clean.indexOf("---", 3)
            if (endIdx != -1) {
                val frontmatter = clean.substring(3, endIdx)
                for (line in frontmatter.lines()) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("description:")) {
                        var desc = trimmed.removePrefix("description:").trim()
                        if ((desc.startsWith("\"") && desc.endsWith("\"")) ||
                            (desc.startsWith("'") && desc.endsWith("'"))
                        ) {
                            desc = desc.substring(1, desc.length - 1)
                        }
                        if (desc.isNotBlank()) return desc
                    }
                }
            }
        }

        val firstHeaderLine = content.lines().firstOrNull { it.startsWith("# ") }
        if (firstHeaderLine != null) {
            return firstHeaderLine.removePrefix("# ").trim()
        }
        return ""
    }

    private fun extractVersionFromSkillMd(content: String): String? {
        val clean = content.removePrefix("\uFEFF").trim()
        if (clean.startsWith("---")) {
            val endIdx = clean.indexOf("---", 3)
            if (endIdx != -1) {
                val frontmatter = clean.substring(3, endIdx)
                for (line in frontmatter.lines()) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("version:")) {
                        var ver = trimmed.removePrefix("version:").trim()
                        if ((ver.startsWith("\"") && ver.endsWith("\"")) ||
                            (ver.startsWith("'") && ver.endsWith("'"))
                        ) {
                            ver = ver.substring(1, ver.length - 1)
                        }
                        if (ver.isNotBlank()) return ver
                    }
                }
            }
        }
        val versionRegex = Regex("(?m)^version:\\s*[\"']?([^\"'\\s\\n\\r]+)[\"']?")
        return versionRegex.find(content)?.groupValues?.getOrNull(1)
    }

    private fun parseCatalogJson(json: String): List<MarketplaceItem> {
        return try {
            val element = gson.fromJson(json, JsonElement::class.java)
            when {
                element.isJsonObject -> {
                    val obj = element.asJsonObject
                    if (obj.has("items") && obj.get("items").isJsonArray) {
                        val itemType = object : TypeToken<List<MarketplaceItem>>() {}.type
                        gson.fromJson<List<MarketplaceItem>>(obj.get("items"), itemType)
                    } else {
                        emptyList()
                    }
                }
                element.isJsonArray -> {
                    val itemType = object : TypeToken<List<MarketplaceItem>>() {}.type
                    gson.fromJson<List<MarketplaceItem>>(element, itemType)
                }
                else -> emptyList()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing catalog JSON: ${e.message}")
            emptyList()
        }
    }

    private fun loadBundledCatalogJson(): String? {
        // 1. Попытка получить из кастомного провайдера (тесты)
        try {
            val provided = bundledCatalogProvider?.invoke()
            if (!provided.isNullOrBlank()) return provided
        } catch (e: Exception) {
            Log.d(TAG, "bundledCatalogProvider failed: ${e.message}")
        }

        // 2. Локальный кэш (если ранее успешно обновлялся с GitHub/CDN)
        if (localCatalogCacheFile.exists()) {
            val cachedText = runCatching { localCatalogCacheFile.readText() }.getOrNull()
            if (!cachedText.isNullOrBlank()) {
                val parsed = parseCatalogJson(cachedText)
                if (parsed.isNotEmpty()) {
                    return cachedText
                } else {
                    Log.w(TAG, "Local catalog cache is invalid or empty, deleting and falling back to assets")
                    runCatching { localCatalogCacheFile.delete() }
                }
            }
        }

        // 3. Попытка прочесть из assets/gemini/marketplace_catalog.json
        try {
            val app = AgyApplication.instance
            app.assets.open("gemini/marketplace_catalog.json").bufferedReader().use {
                return it.readText()
            }
        } catch (e: Throwable) {
            Log.d(TAG, "assets/gemini/marketplace_catalog.json not accessible: ${e.message}")
        }

        // 4. Fallback: если assets недоступны (например в чисто JVM JUnit тестах), ищем в файловой системе
        val candidatePaths = listOf(
            "app/src/main/assets/gemini/marketplace_catalog.json",
            "../app/src/main/assets/gemini/marketplace_catalog.json",
            "src/main/assets/gemini/marketplace_catalog.json"
        )
        for (candidate in candidatePaths) {
            val fallbackAsset = File(candidate)
            if (fallbackAsset.exists()) {
                val text = runCatching { fallbackAsset.readText() }.getOrNull()
                if (!text.isNullOrBlank()) return text
            }
        }

        return null
    }

    private fun loadSkillsConfig(): Map<String, CustomizationToggleState> {
        val file = skillsJsonFile
        if (!file.exists()) return emptyMap()

        return try {
            val json = file.readText()
            val elem = gson.fromJson(json, JsonElement::class.java)
            if (!elem.isJsonObject) return emptyMap()

            val root = elem.asJsonObject
            val result = mutableMapOf<String, CustomizationToggleState>()

            val skillsElem = root.get("skills") ?: root
            if (skillsElem.isJsonObject) {
                for ((key, value) in skillsElem.asJsonObject.entrySet()) {
                    val state = when {
                        value.isJsonPrimitive && value.asJsonPrimitive.isBoolean -> {
                            CustomizationToggleState(enabled = value.asBoolean)
                        }
                        value.isJsonPrimitive && value.asJsonPrimitive.isString -> {
                            CustomizationToggleState(enabled = true, version = value.asString)
                        }
                        value.isJsonObject -> {
                            val obj = value.asJsonObject
                            CustomizationToggleState(
                                enabled = obj.get("enabled")?.asBoolean ?: true,
                                version = obj.get("version")?.asString,
                                installedAt = obj.get("installedAt")?.asLong
                            )
                        }
                        else -> CustomizationToggleState(enabled = true)
                    }
                    result[key] = state
                }
            }

            // Интеграция с disabled/enabled списками (SkillsStateManager совместимость)
            if (root.has("disabled") && root.get("disabled").isJsonArray) {
                for (item in root.getAsJsonArray("disabled")) {
                    if (item.isJsonPrimitive) {
                        val key = item.asString
                        val current = result[key] ?: CustomizationToggleState(enabled = false)
                        result[key] = current.copy(enabled = false)
                    }
                }
            }
            if (root.has("enabled") && root.get("enabled").isJsonArray) {
                for (item in root.getAsJsonArray("enabled")) {
                    if (item.isJsonPrimitive) {
                        val key = item.asString
                        val current = result[key] ?: CustomizationToggleState(enabled = true)
                        result[key] = current.copy(enabled = true)
                    }
                }
            }

            result
        } catch (e: Exception) {
            Log.w(TAG, "Error loading skills.json: ${e.message}")
            emptyMap()
        }
    }

    private fun saveSkillsConfig(map: Map<String, CustomizationToggleState>) {
        try {
            if (!baseConfigDir.exists()) {
                baseConfigDir.mkdirs()
            }
            val root = if (skillsJsonFile.exists()) {
                runCatching { gson.fromJson(skillsJsonFile.readText(), JsonObject::class.java) }.getOrNull() ?: JsonObject()
            } else {
                JsonObject()
            }

            val skillsObj = JsonObject()
            val disabledList = com.google.gson.JsonArray()
            val enabledList = com.google.gson.JsonArray()

            for ((k, v) in map) {
                val item = JsonObject()
                item.addProperty("enabled", v.enabled)
                if (v.version != null) item.addProperty("version", v.version)
                if (v.installedAt != null) item.addProperty("installedAt", v.installedAt)
                skillsObj.add(k, item)

                if (v.enabled) {
                    enabledList.add(k)
                } else {
                    disabledList.add(k)
                }
            }

            root.add("skills", skillsObj)
            root.add("enabled", enabledList)
            root.add("disabled", disabledList)

            skillsJsonFile.writeText(gson.toJson(root))
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving skills.json: ${e.message}")
        }
    }

    private fun loadPluginsConfig(): Map<String, CustomizationToggleState> {
        val file = pluginsJsonFile
        if (!file.exists()) return emptyMap()

        return try {
            val json = file.readText()
            val elem = gson.fromJson(json, JsonElement::class.java)
            if (!elem.isJsonObject) return emptyMap()

            val root = elem.asJsonObject
            val result = mutableMapOf<String, CustomizationToggleState>()

            val pluginsElem = root.get("plugins") ?: root
            if (pluginsElem.isJsonObject) {
                for ((key, value) in pluginsElem.asJsonObject.entrySet()) {
                    val state = when {
                        value.isJsonPrimitive && value.asJsonPrimitive.isBoolean -> {
                            CustomizationToggleState(enabled = value.asBoolean)
                        }
                        value.isJsonPrimitive && value.asJsonPrimitive.isString -> {
                            CustomizationToggleState(enabled = true, version = value.asString)
                        }
                        value.isJsonObject -> {
                            val obj = value.asJsonObject
                            CustomizationToggleState(
                                enabled = obj.get("enabled")?.asBoolean ?: true,
                                version = obj.get("version")?.asString,
                                installedAt = obj.get("installedAt")?.asLong
                            )
                        }
                        else -> CustomizationToggleState(enabled = true)
                    }
                    result[key] = state
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "Error loading plugins.json: ${e.message}")
            emptyMap()
        }
    }

    private fun savePluginsConfig(map: Map<String, CustomizationToggleState>) {
        try {
            if (!baseConfigDir.exists()) {
                baseConfigDir.mkdirs()
            }
            val root = if (pluginsJsonFile.exists()) {
                runCatching { gson.fromJson(pluginsJsonFile.readText(), JsonObject::class.java) }.getOrNull() ?: JsonObject()
            } else {
                JsonObject()
            }

            val pluginsObj = JsonObject()
            for ((k, v) in map) {
                val item = JsonObject()
                item.addProperty("enabled", v.enabled)
                if (v.version != null) item.addProperty("version", v.version)
                if (v.installedAt != null) item.addProperty("installedAt", v.installedAt)
                pluginsObj.add(k, item)
            }
            root.add("plugins", pluginsObj)
            pluginsJsonFile.writeText(gson.toJson(root))
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving plugins.json: ${e.message}")
        }
    }

    private fun syncPluginWithConfigJson(name: String, enabled: Boolean, version: String?) {
        try {
            if (!baseConfigDir.exists()) {
                baseConfigDir.mkdirs()
            }
            val root = if (configJsonFile.exists()) {
                val jsonStr = configJsonFile.readText()
                gson.fromJson(jsonStr, JsonObject::class.java) ?: JsonObject()
            } else {
                JsonObject()
            }

            val pluginsObj = if (root.has("plugins") && root.get("plugins").isJsonObject) {
                root.getAsJsonObject("plugins")
            } else {
                val p = JsonObject()
                root.add("plugins", p)
                p
            }

            val entry = if (pluginsObj.has(name) && pluginsObj.get(name).isJsonObject) {
                pluginsObj.getAsJsonObject(name)
            } else {
                val e = JsonObject()
                pluginsObj.add(name, e)
                e
            }

            entry.addProperty("enabled", enabled)
            if (version != null) {
                if (entry.has("installedFrom") && entry.get("installedFrom").isJsonObject) {
                    entry.getAsJsonObject("installedFrom").addProperty("version", version)
                } else {
                    val installedFrom = JsonObject()
                    installedFrom.addProperty("id", "antigravity-plugins-official/plugin/$name")
                    installedFrom.addProperty("marketplace", "antigravity-plugins-official")
                    installedFrom.addProperty("version", version)
                    entry.add("installedFrom", installedFrom)
                }
            }

            configJsonFile.writeText(gson.toJson(root))
        } catch (e: Exception) {
            Log.w(TAG, "Failed syncing plugin $name into config.json: ${e.message}")
        }
    }

    private fun removePluginFromConfigJson(name: String) {
        if (!configJsonFile.exists()) return
        try {
            val jsonStr = configJsonFile.readText()
            val root = gson.fromJson(jsonStr, JsonObject::class.java) ?: return
            if (root.has("plugins") && root.get("plugins").isJsonObject) {
                val pluginsObj = root.getAsJsonObject("plugins")
                pluginsObj.remove(name)
                pluginsObj.remove(name.lowercase())
                configJsonFile.writeText(gson.toJson(root))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed removing plugin $name from config.json: ${e.message}")
        }
    }

    private fun loadJsonFile(file: File): JsonObject? {
        if (!file.exists()) return null
        return try {
            gson.fromJson(file.readText(), JsonObject::class.java)
        } catch (e: Exception) {
            null
        }
    }
}
