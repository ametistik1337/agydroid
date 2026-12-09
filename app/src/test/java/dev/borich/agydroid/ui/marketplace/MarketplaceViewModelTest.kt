package dev.borich.agydroid.ui.marketplace

import android.app.Application
import dev.borich.agydroid.daemon.customizations.marketplace.CustomizationType
import dev.borich.agydroid.daemon.customizations.marketplace.InstalledStatus
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceItem
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceItemKind
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceRepository
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceTab
import dev.borich.agydroid.daemon.customizations.marketplace.PluginManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Фейковый репозиторий для детерминированного тестирования MarketplaceViewModel.
 */
class FakeMarketplaceRepository(
    initialItems: List<MarketplaceItem> = emptyList()
) : MarketplaceRepository {

    override val baseConfigDir: File = File("/tmp/test-config")
    override val skillsDir: File = File(baseConfigDir, "skills")
    override val pluginsDir: File = File(baseConfigDir, "plugins")
    override val skillsJsonFile: File = File(baseConfigDir, "skills.json")
    override val pluginsJsonFile: File = File(baseConfigDir, "plugins.json")
    override val configJsonFile: File = File(baseConfigDir, "config.json")

    private val _itemsFlow = kotlinx.coroutines.flow.MutableStateFlow(initialItems)
    override val items: kotlinx.coroutines.flow.StateFlow<List<MarketplaceItem>> = _itemsFlow

    private val _isRefreshingFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val isRefreshing: kotlinx.coroutines.flow.StateFlow<Boolean> = _isRefreshingFlow

    private val itemsMap = initialItems.associateBy { it.id }.toMutableMap()

    override suspend fun loadCatalog(remoteUrl: String?, forceRefresh: Boolean): List<MarketplaceItem> {
        return itemsMap.values.toList()
    }

    override suspend fun getInstalledItems(): List<MarketplaceItem> {
        return itemsMap.values.filter { it.isInstalled }
    }

    override suspend fun getItem(id: String): MarketplaceItem? {
        return itemsMap[id]
    }

    override fun checkInstalledStatus(item: MarketplaceItem): InstalledStatus {
        return itemsMap[item.id]?.installedStatus ?: InstalledStatus.NOT_INSTALLED
    }

    override fun getInstalledVersion(item: MarketplaceItem): String? {
        return itemsMap[item.id]?.installedVersion
    }

    override fun isItemEnabled(item: MarketplaceItem): Boolean {
        return itemsMap[item.id]?.isEnabled ?: false
    }

    var failNextOperation: Boolean = false

    fun pushExternalItems(newItems: List<MarketplaceItem>) {
        itemsMap.clear()
        newItems.forEach { itemsMap[it.id] = it }
        _itemsFlow.value = newItems
    }

    private fun updateMap(key: String, item: MarketplaceItem) {
        itemsMap[key] = item
        _itemsFlow.value = itemsMap.values.toList()
    }

    override suspend fun installSkill(
        name: String,
        skillMdContent: String,
        extraFiles: Map<String, String>,
        version: String
    ): Result<MarketplaceItem> {
        if (failNextOperation) {
            failNextOperation = false
            return Result.failure(IllegalStateException("Simulated install failure"))
        }
        val item = itemsMap[name]?.copy(
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true,
            installedVersion = version
        ) ?: MarketplaceItem(
            id = name,
            name = name,
            kind = MarketplaceItemKind.SKILL,
            description = "Skill $name",
            version = version,
            author = "Test",
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true,
            installedVersion = version
        )
        updateMap(name, item)
        return Result.success(item)
    }

    override suspend fun installSkill(item: MarketplaceItem): Result<MarketplaceItem> {
        return installSkill(item.id, "", emptyMap(), item.version)
    }

    override suspend fun installPlugin(
        name: String,
        manifest: PluginManifest,
        files: Map<String, String>,
        mcpConfigContent: String?
    ): Result<MarketplaceItem> {
        if (failNextOperation) {
            failNextOperation = false
            return Result.failure(IllegalStateException("Simulated install failure"))
        }
        val item = itemsMap[name]?.copy(
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true,
            installedVersion = manifest.version
        ) ?: MarketplaceItem(
            id = name,
            name = name,
            kind = MarketplaceItemKind.PLUGIN,
            description = manifest.description,
            version = manifest.version,
            author = manifest.author ?: "Test",
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true,
            installedVersion = manifest.version
        )
        updateMap(name, item)
        return Result.success(item)
    }

    override suspend fun installPluginFromZip(name: String, zipBytes: ByteArray): Result<MarketplaceItem> {
        return installPlugin(name, PluginManifest(name = name), emptyMap(), null)
    }

    override suspend fun installPlugin(item: MarketplaceItem): Result<MarketplaceItem> {
        return installPlugin(item.id, PluginManifest(name = item.name, version = item.version, author = item.author, description = item.description))
    }

    override suspend fun deleteSkill(name: String): Result<Boolean> {
        val current = itemsMap[name] ?: return Result.failure(IllegalArgumentException("Not found"))
        val updated = current.copy(
            installedStatus = InstalledStatus.NOT_INSTALLED,
            isEnabled = false,
            installedVersion = null
        )
        updateMap(name, updated)
        return Result.success(true)
    }

    override suspend fun deletePlugin(name: String): Result<Boolean> {
        val current = itemsMap[name] ?: return Result.failure(IllegalArgumentException("Not found"))
        val updated = current.copy(
            installedStatus = InstalledStatus.NOT_INSTALLED,
            isEnabled = false,
            installedVersion = null
        )
        updateMap(name, updated)
        return Result.success(true)
    }

    override suspend fun deleteItem(item: MarketplaceItem): Result<Boolean> {
        return if (item.kind == MarketplaceItemKind.SKILL) deleteSkill(item.id) else deletePlugin(item.id)
    }

    override suspend fun toggleSkill(name: String, enabled: Boolean): Result<Boolean> {
        val current = itemsMap[name] ?: return Result.failure(IllegalArgumentException("Not found"))
        val updated = current.copy(isEnabled = enabled)
        updateMap(name, updated)
        return Result.success(true)
    }

    override suspend fun togglePlugin(name: String, enabled: Boolean): Result<Boolean> {
        val current = itemsMap[name] ?: return Result.failure(IllegalArgumentException("Not found"))
        val updated = current.copy(isEnabled = enabled)
        updateMap(name, updated)
        return Result.success(true)
    }

    override suspend fun toggleItem(item: MarketplaceItem, enabled: Boolean): Result<Boolean> {
        return if (item.kind == MarketplaceItemKind.SKILL) toggleSkill(item.id, enabled) else togglePlugin(item.id, enabled)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MarketplaceViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private val sampleItems = listOf(
        MarketplaceItem(
            id = "skill-kinetix-ui",
            name = "Kinetix UI",
            kind = MarketplaceItemKind.SKILL,
            version = "1.0.4",
            description = "Terminal minimalism design system with ODE spring physics.",
            author = "ametist1337",
            tags = listOf("ui", "motion", "springs", "compose"),
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true
        ),
        MarketplaceItem(
            id = "skill-karpathy-guidelines",
            name = "Karpathy Guidelines",
            kind = MarketplaceItemKind.SKILL,
            version = "1.2.0",
            description = "Surgical code edits and simplicity first.",
            author = "karpathy",
            tags = listOf("engineering", "guidelines", "minimalism"),
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = false
        ),
        MarketplaceItem(
            id = "plugin-chrome-devtools",
            name = "Chrome DevTools MCP",
            kind = MarketplaceItemKind.PLUGIN,
            version = "1.1.2",
            description = "Chrome browser inspection and automation via MCP.",
            author = "google",
            tags = listOf("mcp", "devtools", "chrome", "web"),
            installedStatus = InstalledStatus.NOT_INSTALLED,
            isEnabled = false
        ),
        MarketplaceItem(
            id = "plugin-gemini-api",
            name = "Gemini API Suite",
            kind = MarketplaceItemKind.PLUGIN,
            version = "2.4.0",
            description = "Official Gemini API integration and Live streaming.",
            author = "google",
            tags = listOf("gemini", "ai", "streaming", "multimodal"),
            installedStatus = InstalledStatus.NOT_INSTALLED,
            isEnabled = false
        )
    )

    private lateinit var fakeRepo: FakeMarketplaceRepository
    private lateinit var viewModel: MarketplaceViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeMarketplaceRepository(sampleItems)
        viewModel = MarketplaceViewModel(
            application = Application(),
            repository = fakeRepo
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialCatalogLoadingAndCounts() = runTest(testDispatcher) {
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(4, state.allItems.size)
        assertEquals(4, state.exploreCount)
        assertEquals(2, state.installedCount)
        assertEquals(MarketplaceTab.EXPLORE, state.currentTab)
        assertEquals(4, state.displayedItems.size)
    }

    @Test
    fun testTabSwitchingToInstalled() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setTab(MarketplaceTab.INSTALLED)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(MarketplaceTab.INSTALLED, state.currentTab)
        assertEquals(2, state.displayedItems.size)
        assertTrue(state.displayedItems.all { it.isInstalled })
        assertTrue(state.displayedItems.any { it.id == "skill-kinetix-ui" })
        assertTrue(state.displayedItems.any { it.id == "skill-karpathy-guidelines" })
    }

    @Test
    fun testSearchQueryFiltering() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setSearchQuery("chrome")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.displayedItems.size)
        assertEquals("plugin-chrome-devtools", state.displayedItems.first().id)
    }

    @Test
    fun testSearchQueryByTag() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setSearchQuery("mcp")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.displayedItems.size)
        assertEquals("plugin-chrome-devtools", state.displayedItems.first().id)
    }

    @Test
    fun testTypeFilteringSkillsOnly() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setTypeFilter(CustomizationType.SKILL)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.displayedItems.size)
        assertTrue(state.displayedItems.all { it.kind == MarketplaceItemKind.SKILL })
    }

    @Test
    fun testTypeFilteringPluginsOnly() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setTypeFilter(CustomizationType.PLUGIN)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.displayedItems.size)
        assertTrue(state.displayedItems.all { it.kind == MarketplaceItemKind.PLUGIN })
    }

    @Test
    fun testTagFiltering() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setTagFilter("ai")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.displayedItems.size)
        assertEquals("plugin-gemini-api", state.displayedItems.first().id)
    }

    @Test
    fun testInstallItemFlow() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.allItems.first { it.id == "plugin-chrome-devtools" }.isInstalled)

        viewModel.install("plugin-chrome-devtools")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val installedItem = state.allItems.first { it.id == "plugin-chrome-devtools" }
        assertTrue(installedItem.isInstalled)
        assertTrue(installedItem.isEnabled)
        assertEquals(3, state.installedCount)
    }

    @Test
    fun testUninstallItemFlow() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.allItems.first { it.id == "skill-kinetix-ui" }.isInstalled)

        viewModel.uninstall("skill-kinetix-ui")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val uninstalledItem = state.allItems.first { it.id == "skill-kinetix-ui" }
        assertFalse(uninstalledItem.isInstalled)
        assertFalse(uninstalledItem.isEnabled)
        assertEquals(1, state.installedCount)
    }

    @Test
    fun testToggleEnabledFlow() = runTest(testDispatcher) {
        advanceUntilIdle()

        val item = viewModel.uiState.value.allItems.first { it.id == "skill-karpathy-guidelines" }
        assertFalse(item.isEnabled)

        viewModel.toggleEnabled("skill-karpathy-guidelines", true)
        advanceUntilIdle()

        val updated = viewModel.uiState.value.allItems.first { it.id == "skill-karpathy-guidelines" }
        assertTrue(updated.isEnabled)
    }

    @Test
    fun testClearFilters() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.setSearchQuery("non-existent-query-12345")
        viewModel.setTypeFilter(CustomizationType.SKILL)
        viewModel.setTagFilter("unknown")
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.displayedItems.size)

        viewModel.clearFilters()
        advanceUntilIdle()

        assertEquals(4, viewModel.uiState.value.displayedItems.size)
        assertEquals("", viewModel.uiState.value.searchQuery)
        assertNull(viewModel.uiState.value.typeFilter)
        assertNull(viewModel.uiState.value.selectedTag)
    }

    @Test
    fun testTagSearchWithHashPrefix() = runTest(testDispatcher) {
        advanceUntilIdle()

        // User queries with hashtag, e.g. "#motion"
        viewModel.setSearchQuery("#motion")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.displayedItems.size)
        assertEquals("skill-kinetix-ui", state.displayedItems.first().id)
    }

    @Test
    fun testErrorStateAndRetryFlow() = runTest(testDispatcher) {
        advanceUntilIdle()

        fakeRepo.failNextOperation = true
        val itemId = "plugin-chrome-devtools"
        viewModel.install(itemId)
        advanceUntilIdle()

        val errorState = viewModel.uiState.value
        assertNotNull(errorState.errorMessage)
        assertEquals(dev.borich.agydroid.daemon.customizations.marketplace.ItemOperationState.ERROR, errorState.operations[itemId])

        // Retry operation
        viewModel.retry(itemId)
        advanceUntilIdle()

        val resolvedState = viewModel.uiState.value
        assertNull(resolvedState.operations[itemId])
        assertTrue(resolvedState.allItems.first { it.id == itemId }.isInstalled)

        // Clear error
        viewModel.clearError()
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun testReactiveRepositoryItemsUpdate() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertEquals(4, viewModel.uiState.value.allItems.size)

        // Repository updates items externally (e.g. from background daemon or CLI sync)
        val newItem = MarketplaceItem(
            id = "skill-new-feature",
            name = "New Feature",
            kind = MarketplaceItemKind.SKILL,
            version = "3.0.0",
            description = "Dynamically discovered skill",
            author = "deepmind",
            installedStatus = InstalledStatus.INSTALLED,
            isEnabled = true
        )
        fakeRepo.pushExternalItems(sampleItems + newItem)
        advanceUntilIdle()

        val updatedState = viewModel.uiState.value
        assertEquals(5, updatedState.allItems.size)
        assertEquals(3, updatedState.installedCount)
        assertTrue(updatedState.allItems.any { it.id == "skill-new-feature" })
    }

    @Test
    fun testUpdateAvailableItemFlow() = runTest(testDispatcher) {
        advanceUntilIdle()

        val itemWithUpdate = MarketplaceItem(
            id = "plugin-update-test",
            name = "Update Test Plugin",
            kind = MarketplaceItemKind.PLUGIN,
            version = "2.0.0",
            description = "Plugin with pending update",
            author = "google",
            installedStatus = InstalledStatus.UPDATE_AVAILABLE,
            installedVersion = "1.0.0",
            isEnabled = true
        )
        fakeRepo.pushExternalItems(sampleItems + itemWithUpdate)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val found = state.allItems.first { it.id == "plugin-update-test" }
        assertEquals(InstalledStatus.UPDATE_AVAILABLE, found.installedStatus)
        assertEquals("1.0.0", found.installedVersion)
        assertEquals("2.0.0", found.version)
        assertTrue(found.isInstalled)
    }
}
