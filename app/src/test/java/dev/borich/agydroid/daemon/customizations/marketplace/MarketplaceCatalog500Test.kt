package dev.borich.agydroid.daemon.customizations.marketplace

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.system.measureTimeMillis

class MarketplaceCatalog500Test {

    private lateinit var tempDir: File
    private lateinit var repository: DefaultMarketplaceRepository

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("agydroid_catalog_500_test").toFile()
        repository = DefaultMarketplaceRepository(
            baseConfigDir = tempDir,
            bundledCatalogProvider = null, // uses real assets/filesystem catalog
            defaultRemoteUrl = null // tests offline by default
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testCatalogHasExactly500QualityItems() = runBlocking {
        val items = repository.loadCatalog()
        assertEquals("Catalog must contain exactly 500 items", 500, items.size)

        val uniqueIds = items.map { it.id }.toSet()
        assertEquals("All 500 item IDs must be strictly unique", 500, uniqueIds.size)

        var skillCount = 0
        var pluginCount = 0

        for (item in items) {
            assertEquals("Item id and name must match", item.id, item.name)
            assertTrue("Display name must not be blank for ${item.id}", !item.displayName.isNullOrBlank())
            assertTrue("Description must be detailed (>= 15 chars) for ${item.id}", item.description.length >= 15)
            assertTrue("Version must not be blank for ${item.id}", item.version.isNotBlank())
            assertTrue("Author must not be blank for ${item.id}", item.author.isNotBlank())
            assertTrue("Tags must not be empty for ${item.id}", item.tags.isNotEmpty())
            assertTrue("Homepage must start with http for ${item.id}", item.homepage?.startsWith("http") == true)
            assertTrue("License must not be blank for ${item.id}", !item.license.isNullOrBlank())

            assertNotNull("Files map must not be null for ${item.id}", item.files)
            assertTrue("Files map must not be empty for ${item.id}", item.files!!.isNotEmpty())

            when (item.kind) {
                MarketplaceItemKind.SKILL -> {
                    skillCount++
                    val skillMd = item.files?.get("SKILL.md")
                    assertNotNull("Skill ${item.id} must contain SKILL.md", skillMd)
                    assertTrue("SKILL.md must start with YAML frontmatter marker for ${item.id}", skillMd!!.startsWith("---"))
                    assertTrue("SKILL.md must define name for ${item.id}", skillMd.contains("name: ${item.name}"))
                    assertTrue("SKILL.md must define description for ${item.id}", skillMd.contains("description:"))
                }
                MarketplaceItemKind.PLUGIN -> {
                    pluginCount++
                    val pluginJson = item.files?.get("plugin.json")
                    assertNotNull("Plugin ${item.id} must contain plugin.json", pluginJson)
                    assertTrue("plugin.json must contain plugin name for ${item.id}", pluginJson!!.contains("\"${item.name}\""))
                }
            }
        }

        assertTrue("Must contain skills", skillCount >= 450)
        assertTrue("Must contain plugins", pluginCount >= 10)
    }

    @Test
    fun testLoadingAndEnrichmentPerformanceUnder500Items() = runBlocking {
        // First load parses JSON from file
        val firstLoadTime = measureTimeMillis {
            val items = repository.loadCatalog()
            assertEquals(500, items.size)
        }
        println("First catalog load time (parsing + enrich 500 items): ${firstLoadTime}ms")
        assertTrue("Initial catalog load of 500 items should take < 500ms, took ${firstLoadTime}ms", firstLoadTime < 500)

        // Second load from memory cache
        val cachedLoadTime = measureTimeMillis {
            val items = repository.loadCatalog(forceRefresh = false)
            assertEquals(500, items.size)
        }
        println("Cached catalog load time: ${cachedLoadTime}ms")
        assertTrue("Cached catalog load should be instantaneous (< 30ms), took ${cachedLoadTime}ms", cachedLoadTime < 30)
    }

    @Test
    fun testLocalCacheLoadingTakesPrecedenceOverBundled() = runBlocking {
        // Write custom cached catalog to localCatalogCacheFile
        val customCachedJson = """
        {
          "version": "1.0.0",
          "items": [
            {
              "id": "cached-skill-custom",
              "name": "cached-skill-custom",
              "displayName": "Cached Custom Skill",
              "kind": "SKILL",
              "description": "Специальный навык загруженный из кэша",
              "version": "3.0.0",
              "author": "CacheTester",
              "tags": ["cache", "custom"],
              "homepage": "https://github.com/custom/cached",
              "license": "MIT",
              "files": {
                "SKILL.md": "---\nname: cached-skill-custom\ndescription: Кэшированный скилл\nversion: 3.0.0\n---\n# Cached\n"
              }
            }
          ]
        }
        """.trimIndent()

        repository.localCatalogCacheFile.parentFile?.mkdirs()
        repository.localCatalogCacheFile.writeText(customCachedJson)

        val items = repository.loadCatalog(forceRefresh = true)
        assertEquals(1, items.size)
        assertEquals("cached-skill-custom", items[0].id)
        assertEquals("Cached Custom Skill", items[0].effectiveDisplayName)
    }

    @Test
    fun testInstallAndCheckInstalledStatusOn500ItemsCatalog() = runBlocking {
        val items = repository.loadCatalog()
        assertEquals(500, items.size)

        val rustSkill = items.find { it.id == "rust-patterns" }
        assertNotNull("rust-patterns skill must be present in 500 items", rustSkill)
        assertEquals(InstalledStatus.NOT_INSTALLED, rustSkill!!.installedStatus)

        // Install rust-patterns
        val installRes = repository.installSkill(rustSkill)
        assertTrue(installRes.isSuccess)

        // Re-check status
        val updatedItems = repository.loadCatalog()
        val installedRust = updatedItems.find { it.id == "rust-patterns" }
        assertNotNull(installedRust)
        assertEquals(InstalledStatus.INSTALLED, installedRust!!.installedStatus)
        assertTrue(installedRust.isInstalled)

        // Verify remaining items are still NOT_INSTALLED
        val otherSkill = updatedItems.find { it.id == "bigquery-optimization" }
        assertNotNull(otherSkill)
        assertEquals(InstalledStatus.NOT_INSTALLED, otherSkill!!.installedStatus)
    }

    @Test
    fun testAllItemsHaveAuthenticGitHubHomepages() = runBlocking {
        val items = repository.loadCatalog()
        assertEquals(500, items.size)

        for (item in items) {
            assertTrue("Item ${item.id} homepage must start with https://github.com/", item.homepage?.startsWith("https://github.com/") == true)
            assertTrue("Item ${item.id} must not have placeholder community repo", item.homepage?.startsWith("https://github.com/community/") == false)
            assertTrue("Item ${item.id} must not have 404 everything-claude-code/ecc repo", item.homepage?.contains("everything-claude-code/ecc") == false)
        }
    }

    @Test
    fun testCorruptedLocalCacheFallsBackToBundledCatalog() = runBlocking {
        // Write invalid/corrupt JSON to cache
        repository.localCatalogCacheFile.parentFile?.mkdirs()
        repository.localCatalogCacheFile.writeText("{ this is corrupted json }}}")

        val items = repository.loadCatalog(forceRefresh = true)
        // Must recover and load the 500 items from bundled assets
        assertEquals("Corrupted cache must fall back to 500 bundled items", 500, items.size)
    }

    @Test
    fun testFastToggleDoesNotThrashDiskCache() = runBlocking {
        repository.loadCatalog()
        val rustSkill = repository.getItem("rust-patterns")!!
        repository.installSkill(rustSkill)

        // Multiple consecutive toggles should be instantaneous in-memory without JSON re-parsing
        val toggleTime = measureTimeMillis {
            repeat(10) { i ->
                val res = repository.toggleSkill("rust-patterns", i % 2 == 0)
                assertTrue(res.isSuccess)
            }
        }
        println("10 consecutive toggle operations total time: ${toggleTime}ms")
        assertTrue("10 in-memory toggles should complete under 200ms, took ${toggleTime}ms", toggleTime < 200)
    }
}
