package dev.borich.agydroid.ui.marketplace

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.borich.agydroid.daemon.customizations.marketplace.CustomizationType
import dev.borich.agydroid.daemon.customizations.marketplace.DefaultMarketplaceRepository
import dev.borich.agydroid.daemon.customizations.marketplace.InstalledStatus
import dev.borich.agydroid.daemon.customizations.marketplace.ItemOperationState
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceItem
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceItemKind
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceRepository
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceTab
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Состояние фильтрации каталога.
 */
data class MarketplaceFilterCriteria(
    val tab: MarketplaceTab = MarketplaceTab.EXPLORE,
    val query: String = "",
    val typeFilter: CustomizationType? = null,
    val selectedTag: String? = null
)

/**
 * Состояние пользовательского интерфейса экрана магазина.
 */
data class MarketplaceUiState(
    val currentTab: MarketplaceTab = MarketplaceTab.EXPLORE,
    val searchQuery: String = "",
    val typeFilter: CustomizationType? = null,
    val selectedTag: String? = null,
    val availableTags: List<String> = emptyList(),
    val allItems: List<MarketplaceItem> = emptyList(),
    val displayedItems: List<MarketplaceItem> = emptyList(),
    val installedCount: Int = 0,
    val exploreCount: Int = 0,
    val isRefreshing: Boolean = false,
    val operations: Map<String, ItemOperationState> = emptyMap(),
    val errorMessage: String? = null
)

/**
 * ViewModel для экрана магазина скиллов и плагинов Antigravity.
 */
class MarketplaceViewModel(
    application: Application,
    private val repository: MarketplaceRepository = DefaultMarketplaceRepository.getInstance()
) : AndroidViewModel(application) {

    private val _items = MutableStateFlow<List<MarketplaceItem>>(emptyList())
    private val _isRefreshing = MutableStateFlow(false)
    private val _currentTab = MutableStateFlow(MarketplaceTab.EXPLORE)
    private val _searchQuery = MutableStateFlow("")
    private val _typeFilter = MutableStateFlow<CustomizationType?>(null)
    private val _selectedTag = MutableStateFlow<String?>(null)
    private val _operations = MutableStateFlow<Map<String, ItemOperationState>>(emptyMap())
    private val _errorMessage = MutableStateFlow<String?>(null)

    private val _filterCriteria = combine(
        _currentTab,
        _searchQuery,
        _typeFilter,
        _selectedTag
    ) { tab, query, typeFilter, selectedTag ->
        MarketplaceFilterCriteria(
            tab = tab,
            query = query,
            typeFilter = typeFilter,
            selectedTag = selectedTag
        )
    }

    val uiState: StateFlow<MarketplaceUiState> = combine(
        _items,
        _isRefreshing,
        _filterCriteria,
        _operations,
        _errorMessage
    ) { items, isRefreshing, criteria, operations, errorMsg ->
        val installedCount = items.count { it.isInstalled }
        val exploreCount = items.size

        // Сбор всех уникальных тегов
        val allTags = items.flatMap { it.tags }.distinct().sorted()

        // Базовая фильтрация по вкладке
        val tabFiltered = when (criteria.tab) {
            MarketplaceTab.EXPLORE -> items
            MarketplaceTab.INSTALLED -> items.filter { it.isInstalled }
        }

        // Фильтрация по поисковому запросу, типу и тегу
        val cleanQuery = criteria.query.trim().lowercase()
        val tagQuery = cleanQuery.removePrefix("#")
        val resultList = tabFiltered.filter { item ->
            val matchesType = criteria.typeFilter == null || item.kind == criteria.typeFilter
            val matchesTag = criteria.selectedTag == null || item.tags.any { it.equals(criteria.selectedTag, ignoreCase = true) }
            val matchesQuery = cleanQuery.isEmpty() ||
                    item.name.lowercase().contains(cleanQuery) ||
                    (item.displayName?.lowercase()?.contains(cleanQuery) == true) ||
                    item.description.lowercase().contains(cleanQuery) ||
                    item.author.lowercase().contains(cleanQuery) ||
                    item.tags.any {
                        it.lowercase().contains(cleanQuery) ||
                        (cleanQuery.startsWith("#") && it.lowercase().contains(tagQuery))
                    }

            matchesType && matchesTag && matchesQuery
        }

        MarketplaceUiState(
            currentTab = criteria.tab,
            searchQuery = criteria.query,
            typeFilter = criteria.typeFilter,
            selectedTag = criteria.selectedTag,
            availableTags = allTags,
            allItems = items,
            displayedItems = resultList,
            installedCount = installedCount,
            exploreCount = exploreCount,
            isRefreshing = isRefreshing,
            operations = operations,
            errorMessage = errorMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = MarketplaceUiState()
    )

    init {
        viewModelScope.launch {
            repository.items.collect { repoItems ->
                if (repoItems.isNotEmpty()) {
                    _items.value = repoItems
                }
            }
        }
        loadCatalog(forceRefresh = false)
    }

    fun loadCatalog(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                val loaded = repository.loadCatalog(forceRefresh = forceRefresh)
                _items.value = loaded
            } catch (e: Exception) {
                _errorMessage.value = "Ошибка загрузки каталога: ${e.message}"
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun setTab(tab: MarketplaceTab) {
        _currentTab.value = tab
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setTypeFilter(type: CustomizationType?) {
        _typeFilter.value = if (_typeFilter.value == type) null else type
    }

    fun setTagFilter(tag: String?) {
        _selectedTag.value = if (_selectedTag.value == tag) null else tag
    }

    fun clearFilters() {
        _searchQuery.value = ""
        _typeFilter.value = null
        _selectedTag.value = null
    }

    fun clearError() {
        _errorMessage.value = null
        _operations.update { ops ->
            ops.filterValues { it != ItemOperationState.ERROR }
        }
    }

    fun retry(id: String) {
        val item = _items.value.find { it.id == id || it.name == id } ?: return
        _operations.update { it - id }
        if (item.isInstalled) {
            uninstall(item)
        } else {
            install(item)
        }
    }

    fun refresh() {
        loadCatalog(forceRefresh = true)
    }

    fun install(id: String) {
        val item = _items.value.find { it.id == id || it.name == id } ?: return
        install(item)
    }

    fun install(item: MarketplaceItem) {
        val id = item.id
        if (_operations.value[id] == ItemOperationState.INSTALLING) return

        viewModelScope.launch {
            _operations.update { it + (id to ItemOperationState.INSTALLING) }
            val result = if (item.kind == MarketplaceItemKind.SKILL) {
                repository.installSkill(item)
            } else {
                repository.installPlugin(item)
            }

            if (result.isSuccess) {
                _operations.update { it - id }
                // Обновляем статус элемента локально и перезагружаем состояние
                val updatedItem = result.getOrNull() ?: item.copy(
                    installedStatus = InstalledStatus.INSTALLED,
                    isEnabled = true
                )
                _items.update { list ->
                    list.map { if (it.id == id) updatedItem else it }
                }
                loadCatalog(forceRefresh = false)
            } else {
                _operations.update { it + (id to ItemOperationState.ERROR) }
                _errorMessage.value = "Не удалось установить ${item.name}: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    fun uninstall(id: String) {
        val item = _items.value.find { it.id == id || it.name == id } ?: return
        uninstall(item)
    }

    fun uninstall(item: MarketplaceItem) {
        val id = item.id
        if (_operations.value[id] == ItemOperationState.UNINSTALLING) return

        viewModelScope.launch {
            _operations.update { it + (id to ItemOperationState.UNINSTALLING) }
            val result = repository.deleteItem(item)
            if (result.isSuccess && result.getOrDefault(false)) {
                _operations.update { it - id }
                val uninstalledItem = item.copy(
                    installedStatus = InstalledStatus.NOT_INSTALLED,
                    isEnabled = false,
                    installedVersion = null
                )
                _items.update { list ->
                    list.map { if (it.id == id) uninstalledItem else it }
                }
                loadCatalog(forceRefresh = false)
            } else {
                _operations.update { it + (id to ItemOperationState.ERROR) }
                _errorMessage.value = "Не удалось удалить ${item.name}: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    fun toggleEnabled(id: String, enabled: Boolean) {
        val item = _items.value.find { it.id == id || it.name == id } ?: return
        toggleEnabled(item, enabled)
    }

    fun toggleEnabled(item: MarketplaceItem, enabled: Boolean) {
        val id = item.id
        viewModelScope.launch {
            val result = repository.toggleItem(item, enabled)
            if (result.isSuccess && result.getOrDefault(false)) {
                _items.update { list ->
                    list.map { if (it.id == id) it.copy(isEnabled = enabled) else it }
                }
            } else {
                _errorMessage.value = "Не удалось переключить активность ${item.name}: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    /**
     * Фабрика для создания MarketplaceViewModel.
     */
    class Factory(
        private val application: Application,
        private val repository: MarketplaceRepository? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MarketplaceViewModel::class.java)) {
                return if (repository != null) {
                    MarketplaceViewModel(application, repository) as T
                } else {
                    MarketplaceViewModel(application) as T
                }
            }
            throw IllegalArgumentException("Unknown ViewModel class $modelClass")
        }
    }
}
