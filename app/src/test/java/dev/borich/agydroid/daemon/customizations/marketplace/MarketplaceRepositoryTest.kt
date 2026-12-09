package dev.borich.agydroid.daemon.customizations.marketplace

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MarketplaceRepositoryTest {

    private lateinit var tempDir: File
    private lateinit var repository: DefaultMarketplaceRepository

    private val sampleCatalogJson = """
    {
      "version": "1.0.0",
      "items": [
        {
          "id": "test-skill",
          "name": "test-skill",
          "kind": "SKILL",
          "description": "Тестовый навык для проверки установки",
          "version": "1.2.0",
          "author": "Tester",
          "tags": ["test", "skill"],
          "files": {
            "SKILL.md": "---\nname: test-skill\ndescription: Тестовый навык\nversion: 1.2.0\n---\n# Test Skill Instructions\n",
            "scripts/helper.sh": "#!/bin/bash\necho ok\n"
          }
        },
        {
          "id": "test-plugin",
          "name": "test-plugin",
          "kind": "PLUGIN",
          "description": "Тестовый плагин для проверки",
          "version": "2.0.0",
          "author": "Tester",
          "tags": ["test", "plugin"],
          "files": {
            "plugin.json": "{\"name\":\"test-plugin\",\"version\":\"2.0.0\",\"description\":\"Тестовый плагин\"}"
          }
        }
      ]
    }
    """.trimIndent()

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("agydroid_marketplace_test").toFile()
        repository = DefaultMarketplaceRepository(
            baseConfigDir = tempDir,
            bundledCatalogProvider = { sampleCatalogJson }
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testSemVerComparison() {
        assertEquals(0, DefaultMarketplaceRepository.compareSemVer("1.0.0", "1.0.0"))
        assertEquals(0, DefaultMarketplaceRepository.compareSemVer("v1.2.0", "1.2.0"))
        assertEquals(0, DefaultMarketplaceRepository.compareSemVer("1.2", "1.2.0"))

        assertTrue(DefaultMarketplaceRepository.compareSemVer("1.2.0", "1.1.9") > 0)
        assertTrue(DefaultMarketplaceRepository.compareSemVer("2.0.0", "1.99.99") > 0)
        assertTrue(DefaultMarketplaceRepository.compareSemVer("1.0.16625370", "1.0.16625369") > 0)

        assertTrue(DefaultMarketplaceRepository.compareSemVer("1.0.0", "1.0.1") < 0)
        assertTrue(DefaultMarketplaceRepository.compareSemVer("0.9.0", "1.0.0") < 0)
    }

    @Test
    fun testPluginManifestDeserializerWithObjectAuthor() {
        val jsonWithObjectAuthor = """
        {
          "name": "complex-plugin",
          "displayName": "Complex Plugin",
          "version": "1.5.0",
          "description": "Testing complex author object",
          "author": {
            "name": "Google LLC",
            "url": "https://google.com"
          },
          "skills": ["skill1", "skill2"],
          "rules": ["rule1.md"],
          "mcpServers": ["serverA"],
          "keywords": ["tag1", "tag2"]
        }
        """.trimIndent()

        val gson = DefaultMarketplaceRepository.createMarketplaceGson()
        val manifest = gson.fromJson(jsonWithObjectAuthor, PluginManifest::class.java)

        assertEquals("complex-plugin", manifest.name)
        assertEquals("Complex Plugin", manifest.effectiveDisplayName)
        assertEquals("1.5.0", manifest.version)
        assertEquals("Google LLC", manifest.author)
        assertEquals(listOf("skill1", "skill2"), manifest.skills)
        assertEquals(listOf("rule1.md"), manifest.rules)
        assertEquals(listOf("serverA"), manifest.mcpServers)
        assertEquals(listOf("tag1", "tag2"), manifest.keywords)
    }

    @Test
    fun testPluginManifestDeserializerWithStringAuthor() {
        val jsonWithStringAuthor = """
        {
          "name": "simple-plugin",
          "version": "1.0.0",
          "author": "Andrej Karpathy"
        }
        """.trimIndent()

        val gson = DefaultMarketplaceRepository.createMarketplaceGson()
        val manifest = gson.fromJson(jsonWithStringAuthor, PluginManifest::class.java)

        assertEquals("simple-plugin", manifest.name)
        assertEquals("Andrej Karpathy", manifest.author)
        assertEquals("1.0.0", manifest.version)
    }

    @Test
    fun testLoadCatalogEnrichmentAndInitialStatus() = runBlocking {
        val items = repository.loadCatalog()
        assertEquals(2, items.size)

        val skillItem = items.find { it.id == "test-skill" }
        assertNotNull(skillItem)
        assertEquals(InstalledStatus.NOT_INSTALLED, skillItem!!.installedStatus)
        assertFalse(skillItem.isInstalled)

        val pluginItem = items.find { it.id == "test-plugin" }
        assertNotNull(pluginItem)
        assertEquals(InstalledStatus.NOT_INSTALLED, pluginItem!!.installedStatus)
    }

    @Test
    fun testInstallAndUninstallSkill() = runBlocking {
        val catalog = repository.loadCatalog()
        val skillItem = catalog.first { it.kind == MarketplaceItemKind.SKILL }

        // 1. Установка
        val installResult = repository.installSkill(skillItem)
        assertTrue(installResult.isSuccess)

        val skillDir = File(repository.skillsDir, "test-skill")
        assertTrue(skillDir.exists())
        assertTrue(File(skillDir, "SKILL.md").exists())
        assertTrue(File(skillDir, "scripts/helper.sh").exists())
        assertEquals("#!/bin/bash\necho ok\n", File(skillDir, "scripts/helper.sh").readText())

        // 2. Проверка статуса
        val installedStatus = repository.checkInstalledStatus(skillItem)
        assertEquals(InstalledStatus.INSTALLED, installedStatus)
        assertEquals("1.2.0", repository.getInstalledVersion(skillItem))
        assertTrue(repository.isItemEnabled(skillItem))

        // 3. Выключение скилла
        val toggleOff = repository.toggleSkill("test-skill", enabled = false)
        assertTrue(toggleOff.isSuccess)
        assertFalse(repository.isItemEnabled(skillItem))

        // 4. Включение скилла
        val toggleOn = repository.toggleSkill("test-skill", enabled = true)
        assertTrue(toggleOn.isSuccess)
        assertTrue(repository.isItemEnabled(skillItem))

        // 5. Удаление скилла
        val deleteResult = repository.deleteSkill("test-skill")
        assertTrue(deleteResult.isSuccess)
        assertFalse(skillDir.exists())
        assertEquals(InstalledStatus.NOT_INSTALLED, repository.checkInstalledStatus(skillItem))
    }

    @Test
    fun testInstallAndUninstallPlugin() = runBlocking {
        // Создаем фиктивный config.json для проверки синхронизации
        val configFile = repository.configJsonFile
        configFile.writeText("{\"plugins\":{}}")

        val manifest = PluginManifest(
            name = "my-test-plugin",
            displayName = "My Test Plugin",
            version = "1.0.0",
            description = "Plugin description",
            author = "Developer",
            keywords = listOf("dev", "tool")
        )

        // 1. Установка плагина с файлами и mcpConfig
        val files = mapOf("README.md" to "# My Plugin\n")
        val mcpConfig = "{\"mcpServers\":{\"srv\":{\"command\":\"srv-bin\"}}}"
        val installRes = repository.installPlugin(
            name = "my-test-plugin",
            manifest = manifest,
            files = files,
            mcpConfigContent = mcpConfig
        )
        assertTrue(installRes.isSuccess)

        val pluginDir = File(repository.pluginsDir, "my-test-plugin")
        assertTrue(pluginDir.exists())
        assertTrue(File(pluginDir, "plugin.json").exists())
        assertTrue(File(pluginDir, "mcp_config.json").exists())
        assertTrue(File(pluginDir, "README.md").exists())

        // Проверяем запись в plugins.json
        val pluginsJsonFile = repository.pluginsJsonFile
        assertTrue(pluginsJsonFile.exists())
        val pluginsJsonText = pluginsJsonFile.readText()
        assertTrue(pluginsJsonText.contains("my-test-plugin"))

        // Проверяем синхронизацию с config.json
        val configJsonText = configFile.readText()
        assertTrue(configJsonText.contains("my-test-plugin"))

        val item = MarketplaceItem(
            id = "my-test-plugin",
            name = "my-test-plugin",
            kind = MarketplaceItemKind.PLUGIN,
            description = "Plugin description",
            version = "1.0.0",
            author = "Developer"
        )

        // 2. Статус установки
        assertEquals(InstalledStatus.INSTALLED, repository.checkInstalledStatus(item))
        assertEquals("1.0.0", repository.getInstalledVersion(item))
        assertTrue(repository.isItemEnabled(item))

        // 3. Выключение плагина
        val toggleOff = repository.togglePlugin("my-test-plugin", enabled = false)
        assertTrue(toggleOff.isSuccess)
        assertFalse(repository.isItemEnabled(item))
        assertTrue(configFile.readText().contains("\"enabled\": false"))

        // 4. Включение плагина
        val toggleOn = repository.togglePlugin("my-test-plugin", enabled = true)
        assertTrue(toggleOn.isSuccess)
        assertTrue(repository.isItemEnabled(item))
        assertTrue(configFile.readText().contains("\"enabled\": true"))

        // 5. Удаление плагина
        val deleteRes = repository.deletePlugin("my-test-plugin")
        assertTrue(deleteRes.isSuccess)
        assertFalse(pluginDir.exists())
        assertFalse(pluginsJsonFile.readText().contains("my-test-plugin"))
        assertFalse(configFile.readText().contains("my-test-plugin"))
    }

    @Test
    fun testUpdateAvailableDetection() = runBlocking {
        // Устанавливаем более старую версию (1.0.0)
        val manifest = PluginManifest(
            name = "test-plugin",
            version = "1.0.0",
            description = "Old version"
        )
        repository.installPlugin("test-plugin", manifest)

        // В каталоге версия 2.0.0
        val catalogItem = repository.getItem("test-plugin")
        assertNotNull(catalogItem)
        assertEquals("2.0.0", catalogItem!!.version)
        assertEquals("1.0.0", catalogItem.installedVersion)
        assertEquals(InstalledStatus.UPDATE_AVAILABLE, catalogItem.installedStatus)
    }

    @Test
    fun testInstallPluginFromZip() = runBlocking {
        // Создаем ZIP архив в памяти
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val manifestEntry = ZipEntry("plugin.json")
            zos.putNextEntry(manifestEntry)
            zos.write("{\"name\":\"zip-plugin\",\"version\":\"3.1.0\",\"description\":\"From zip\"}".toByteArray())
            zos.closeEntry()

            val extraEntry = ZipEntry("assets/logo.txt")
            zos.putNextEntry(extraEntry)
            zos.write("LOGO DATA".toByteArray())
            zos.closeEntry()
        }

        val zipBytes = baos.toByteArray()
        val res = repository.installPluginFromZip("zip-plugin", zipBytes)
        assertTrue(res.isSuccess)

        val targetDir = File(repository.pluginsDir, "zip-plugin")
        assertTrue(targetDir.exists())
        assertTrue(File(targetDir, "plugin.json").exists())
        assertTrue(File(targetDir, "assets/logo.txt").exists())
        assertEquals("LOGO DATA", File(targetDir, "assets/logo.txt").readText())

        val item = repository.getItem("zip-plugin")
        assertNotNull(item)
        assertEquals("3.1.0", item!!.installedVersion)
        assertEquals(InstalledStatus.INSTALLED, item.installedStatus)
    }

    @Test
    fun testZipSlipSecurityPrevention() = runBlocking {
        // Создаем вредоносный ZIP с попыткой выхода наверх через ../
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val evilEntry = ZipEntry("../../evil.txt")
            zos.putNextEntry(evilEntry)
            zos.write("EVIL".toByteArray())
            zos.closeEntry()
        }

        val zipBytes = baos.toByteArray()
        val res = repository.installPluginFromZip("evil-plugin", zipBytes)
        assertTrue("ZipSlip should result in failure", res.isFailure)
        assertTrue(res.exceptionOrNull() is SecurityException)
    }

    @Test
    fun testDiscoversPreinstalledCustomizationsNotInCatalog() = runBlocking {
        // Создаем скилл вручную прямо на диске
        val manualSkillDir = File(repository.skillsDir, "unlisted-skill")
        manualSkillDir.mkdirs()
        File(manualSkillDir, "SKILL.md").writeText(
            "---\nname: unlisted-skill\ndescription: Unlisted custom skill\n---\n# Unlisted\n"
        )

        val items = repository.loadCatalog()
        val found = items.find { it.name == "unlisted-skill" }
        assertNotNull(found)
        assertEquals(MarketplaceItemKind.SKILL, found!!.kind)
        assertEquals(InstalledStatus.INSTALLED, found.installedStatus)
        assertEquals("Unlisted custom skill", found.description)
    }

    @Test
    fun testConvenienceMethodsWithId() = runBlocking {
        // 1. installItem по ID
        val installRes = repository.installItem("test-skill")
        assertTrue(installRes.isSuccess)
        assertTrue(repository.getItem("test-skill")!!.isInstalled)

        // 2. toggleItemEnabled по ID
        val toggleRes = repository.toggleItemEnabled("test-skill", false)
        assertTrue(toggleRes.isSuccess)
        assertFalse(repository.getItem("test-skill")!!.isEnabled)

        // 3. uninstallItem по ID
        val uninstallRes = repository.uninstallItem("test-skill")
        assertTrue(uninstallRes.isSuccess)
        assertFalse(repository.getItem("test-skill")!!.isInstalled)
    }

    @Test
    fun testPathTraversalPreventionInNames() = runBlocking {
        // 1. installSkill с .. в имени
        val resSkill = repository.installSkill("../escape-skill", "content")
        assertTrue("Path traversal in skill name must fail", resSkill.isFailure)
        assertTrue(resSkill.exceptionOrNull() is SecurityException)

        // 2. installPlugin с .. в имени
        val resPlugin = repository.installPlugin("../escape-plugin", PluginManifest(name = "../escape-plugin"))
        assertTrue("Path traversal in plugin name must fail", resPlugin.isFailure)
        assertTrue(resPlugin.exceptionOrNull() is SecurityException)

        // 3. deleteSkill с .. в имени
        val resDelSkill = repository.deleteSkill("../escape-skill")
        assertTrue("Path traversal in deleteSkill must fail", resDelSkill.isFailure)
        assertTrue(resDelSkill.exceptionOrNull() is SecurityException)

        // 4. deletePlugin с .. в имени
        val resDelPlugin = repository.deletePlugin("../escape-plugin")
        assertTrue("Path traversal in deletePlugin must fail", resDelPlugin.isFailure)
        assertTrue(resDelPlugin.exceptionOrNull() is SecurityException)
    }

    @Test
    fun testPathTraversalPreventionInExtraFiles() = runBlocking {
        val evilFiles = mapOf("../../evil.sh" to "echo hacked")

        // 1. installSkill с traversal в extraFiles
        val resSkill = repository.installSkill("safe-skill", "content", extraFiles = evilFiles)
        assertTrue("Extra file traversal must fail", resSkill.isFailure)
        assertTrue(resSkill.exceptionOrNull() is SecurityException)

        // 2. installPlugin с traversal в files
        val resPlugin = repository.installPlugin(
            "safe-plugin",
            PluginManifest(name = "safe-plugin"),
            files = evilFiles
        )
        assertTrue("Plugin file traversal must fail", resPlugin.isFailure)
        assertTrue(resPlugin.exceptionOrNull() is SecurityException)
    }

    @Test
    fun testFrontmatterDescriptionExtractionWithQuotesAndColons() = runBlocking {
        val skillMdWithQuotes = """
        ---
        name: quote-skill
        description: "Don't truncate this: apostrophes and colons must be preserved."
        version: 2.1.0
        ---
        # Quote Skill Header
        """.trimIndent()

        val res = repository.installSkill("quote-skill", skillMdWithQuotes)
        assertTrue(res.isSuccess)

        val item = repository.getItem("quote-skill")
        assertNotNull(item)
        assertEquals(
            "Don't truncate this: apostrophes and colons must be preserved.",
            item!!.description
        )
        assertEquals("2.1.0", item.installedVersion)
    }

    @Test
    fun testPolymorphicSkillsJsonAndSkillsStateManagerCompatibility() = runBlocking {
        // Создаем skills.json с булевыми значениями и списками disabled/enabled
        val json = """
        {
          "skills": {
            "skill-disabled": false,
            "skill-enabled": true
          },
          "disabled": ["skill-disabled"],
          "enabled": ["skill-enabled"]
        }
        """.trimIndent()

        repository.skillsJsonFile.writeText(json)

        // Создаем папки скиллов
        val dir1 = File(repository.skillsDir, "skill-disabled").apply { mkdirs() }
        File(dir1, "SKILL.md").writeText("---\nname: skill-disabled\n---\n")

        val dir2 = File(repository.skillsDir, "skill-enabled").apply { mkdirs() }
        File(dir2, "SKILL.md").writeText("---\nname: skill-enabled\n---\n")

        val items = repository.loadCatalog()
        val disabledItem = items.find { it.name == "skill-disabled" }
        val enabledItem = items.find { it.name == "skill-enabled" }

        assertNotNull(disabledItem)
        assertNotNull(enabledItem)
        assertFalse(disabledItem!!.isEnabled)
        assertTrue(enabledItem!!.isEnabled)

        // Проверяем, что SkillsStateManager agydroid также корректно читает skills.json
        val stateManager = dev.borich.agydroid.daemon.customizations.skills.SkillsStateManager(repository.skillsJsonFile)
        assertFalse(stateManager.isSkillEnabled("skill-disabled"))
        assertTrue(stateManager.isSkillEnabled("skill-enabled"))
    }

    @Test
    fun testConfigJsonVersionUpdatedOnPluginUpdate() = runBlocking {
        // 1. Первая установка плагина версии 1.0.0
        val manifestV1 = PluginManifest(name = "updater-plugin", version = "1.0.0")
        val res1 = repository.installPlugin("updater-plugin", manifestV1)
        assertTrue(res1.isSuccess)

        val configText1 = repository.configJsonFile.readText()
        assertTrue(configText1.contains("\"version\": \"1.0.0\""))

        // 2. Обновление плагина до версии 2.0.0
        val manifestV2 = PluginManifest(name = "updater-plugin", version = "2.0.0")
        val res2 = repository.installPlugin("updater-plugin", manifestV2)
        assertTrue(res2.isSuccess)

        val configText2 = repository.configJsonFile.readText()
        assertTrue("config.json must be updated to version 2.0.0", configText2.contains("\"version\": \"2.0.0\""))
        assertFalse("config.json should no longer have version 1.0.0", configText2.contains("\"version\": \"1.0.0\""))
    }

    @Test
    fun testInstallSkillFromZip() = runBlocking {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val mdEntry = ZipEntry("SKILL.md")
            zos.putNextEntry(mdEntry)
            zos.write("---\nname: zip-skill\ndescription: Skill from zip archive\nversion: 1.5.0\n---\n# Zip Skill\n".toByteArray())
            zos.closeEntry()

            val scriptEntry = ZipEntry("scripts/run.sh")
            zos.putNextEntry(scriptEntry)
            zos.write("echo zip".toByteArray())
            zos.closeEntry()
        }

        val zipBytes = baos.toByteArray()
        val res = repository.installSkillFromZip("zip-skill", zipBytes, "1.5.0")
        assertTrue(res.isSuccess)

        val targetDir = File(repository.skillsDir, "zip-skill")
        assertTrue(targetDir.exists())
        assertTrue(File(targetDir, "SKILL.md").exists())
        assertTrue(File(targetDir, "scripts/run.sh").exists())

        val item = repository.getItem("zip-skill")
        assertNotNull(item)
        assertEquals("Skill from zip archive", item!!.description)
        assertEquals("1.5.0", item.installedVersion)
    }
}
