package dev.borich.agydroid.ui.marketplace

import dev.borich.agydroid.daemon.customizations.marketplace.*
import dev.borich.agydroid.ui.components.tactileClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.borich.agydroid.daemon.customizations.marketplace.CustomizationType
import dev.borich.agydroid.daemon.customizations.marketplace.ItemOperationState
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceItem
import dev.borich.agydroid.daemon.customizations.marketplace.MarketplaceTab
import dev.borich.agydroid.daemon.customizations.marketplace.InstalledStatus

// Токены Kinetix UI / Material 3 Expressive (темная тема #121212 / #1E1F1C, акцентный amber #F59E0B)
private val KxBg = Color(0xFF121212)          // panel: темная тема #121212
private val KxCard = Color(0xFF1E1F1C)        // card: базовые плашки #1E1F1C
private val KxCardHi = Color(0xFF262823)      // card_hi: вложенные элементы
private val KxBorder = Color(0xFF33352E)      // line: субпиксельная граница 1 px
private val KxText = Color(0xFFE8EAF0)        // text: основной текст
private val KxMuted = Color(0xFF8C9099)       // muted: вторичные подписи
private val KxAccent = Color(0xFFF59E0B)      // accent: янтарный токен (Amber-500)
private val KxOnAccent = Color(0xFF121212)    // on_accent: темный текст на янтаре
private val KxDanger = Color(0xFFEF4444)      // danger: удаление, ошибки
private val KxSuccess = Color(0xFF10B981)     // success: статус "установлен"
private val KxPluginAccent = Color(0xFF818CF8)// subtle indigo для плагинов

/**
 * Главный экран магазина скиллов и плагинов (Skills & Plugins Marketplace).
 */
@Composable
fun MarketplaceScreen(
    viewModel: MarketplaceViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KxBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 1. Верхняя панель заголовка (Header)
        MarketplaceHeader(
            isRefreshing = uiState.isRefreshing,
            onRefresh = { viewModel.refresh() },
            onBack = onBack
        )

        // Сообщение об ошибке (если есть)
        AnimatedVisibility(
            visible = uiState.errorMessage != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            uiState.errorMessage?.let { error ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KxDanger.copy(alpha = 0.15f))
                        .border(1.dp, KxDanger.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Warning,
                        contentDescription = null,
                        tint = KxDanger,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = error,
                        color = KxText,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { viewModel.clearError() },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Закрыть",
                            tint = KxMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // 2. Селектор вкладок: «Каталог» и «Установленные» на ODE-пружине
        MarketplaceTabSelector(
            currentTab = uiState.currentTab,
            exploreCount = uiState.exploreCount,
            installedCount = uiState.installedCount,
            onSelectTab = { viewModel.setTab(it) }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 3. Поисковая строка и фильтры
        MarketplaceSearchBar(
            searchQuery = uiState.searchQuery,
            onQueryChange = { viewModel.setSearchQuery(it) }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Чипы фильтрации по типу и популярным тегам
        MarketplaceFilterChipsRow(
            selectedType = uiState.typeFilter,
            selectedTag = uiState.selectedTag,
            availableTags = uiState.availableTags,
            onSelectType = { viewModel.setTypeFilter(it) },
            onSelectTag = { viewModel.setTagFilter(it) }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 4. Список элементов
        if (uiState.displayedItems.isEmpty()) {
            MarketplaceEmptyState(
                currentTab = uiState.currentTab,
                hasFilter = uiState.searchQuery.isNotBlank() || uiState.typeFilter != null || uiState.selectedTag != null,
                onClearFilters = { viewModel.clearFilters() },
                onGoToExplore = { viewModel.setTab(MarketplaceTab.EXPLORE) }
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    items = uiState.displayedItems,
                    key = { it.id }
                ) { item ->
                    val operationState = uiState.operations[item.id] ?: ItemOperationState.IDLE

                    MarketplaceItemCard(
                        item = item,
                        currentTab = uiState.currentTab,
                        operationState = operationState,
                        onInstall = { viewModel.install(item.id) },
                        onUninstall = { viewModel.uninstall(item.id) },
                        onToggleEnabled = { viewModel.toggleEnabled(item.id, it) },
                        onTagClick = { viewModel.setTagFilter(it) }
                    )
                }
            }
        }
    }
}

/**
 * Заголовок экрана с кнопкой назад и кнопкой обновления.
 */
@Composable
private fun MarketplaceHeader(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (isRefreshing) 360f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "refreshRotation"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Назад",
                tint = KxText,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(KxAccent.copy(alpha = 0.15f))
                        .border(1.dp, KxAccent.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "[MARKETPLACE]",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = KxAccent
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "/boost /skills",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = KxMuted
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Скиллы и плагины",
                color = KxText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Обновить",
                tint = if (isRefreshing) KxAccent else KxMuted,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(rotation)
            )
        }
    }
}

/**
 * Переключатель табов: Каталог / Установленные со скользящей пружинной плашкой.
 */
@Composable
private fun MarketplaceTabSelector(
    currentTab: MarketplaceTab,
    exploreCount: Int,
    installedCount: Int,
    onSelectTab: (MarketplaceTab) -> Unit
) {
    val tabTargetIndex = when (currentTab) {
        MarketplaceTab.EXPLORE -> 0f
        MarketplaceTab.INSTALLED -> 1f
    }

    val animatedTabIndex by animateFloatAsState(
        targetValue = tabTargetIndex,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tabIndicatorOffset"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(KxCard)
            .border(1.dp, KxBorder, RoundedCornerShape(8.dp))
            .padding(3.dp)
    ) {
        val spacing = 4.dp
        val segmentCount = 2
        val segmentWidth = if (maxWidth > spacing * 2) {
            (maxWidth - spacing * 2) / segmentCount
        } else 0.dp
        val animatedOffset = (segmentWidth.value * animatedTabIndex).dp + (spacing.value * animatedTabIndex).dp

        // Скользящая плашка активного таба
        Box(
            modifier = Modifier
                .offset(x = animatedOffset)
                .width(segmentWidth)
                .height(36.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(KxAccent)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Таб 1: Каталог
            val isExplore = currentTab == MarketplaceTab.EXPLORE
            val exploreTextColor by animateColorAsState(
                targetValue = if (isExplore) KxOnAccent else KxText,
                label = "exploreTextColor"
            )
            val exploreBadgeBg = if (isExplore) KxOnAccent.copy(alpha = 0.15f) else KxCardHi
            val exploreBadgeText = if (isExplore) KxOnAccent else KxMuted

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .tactileClickable(pressedScale = 0.96f) {
                        onSelectTab(MarketplaceTab.EXPLORE)
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Каталог",
                        color = exploreTextColor,
                        fontSize = 13.sp,
                        fontWeight = if (isExplore) FontWeight.Bold else FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(exploreBadgeBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "$exploreCount",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = exploreBadgeText
                        )
                    }
                }
            }

            // Таб 2: Установленные
            val isInstalled = currentTab == MarketplaceTab.INSTALLED
            val installedTextColor by animateColorAsState(
                targetValue = if (isInstalled) KxOnAccent else KxText,
                label = "installedTextColor"
            )
            val installedBadgeBg = if (isInstalled) KxOnAccent.copy(alpha = 0.15f) else KxCardHi
            val installedBadgeText = if (isInstalled) KxOnAccent else KxMuted

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .tactileClickable(pressedScale = 0.96f) {
                        onSelectTab(MarketplaceTab.INSTALLED)
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Установленные",
                        color = installedTextColor,
                        fontSize = 13.sp,
                        fontWeight = if (isInstalled) FontWeight.Bold else FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(installedBadgeBg)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "$installedCount",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = installedBadgeText
                        )
                    }
                }
            }
        }
    }
}

/**
 * Строка поиска с субпиксельной обводкой и кнопкой очистки.
 */
@Composable
private fun MarketplaceSearchBar(
    searchQuery: String,
    onQueryChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(KxCard)
            .border(1.dp, KxBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = KxMuted,
            modifier = Modifier.size(18.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Box(modifier = Modifier.weight(1f)) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = "Поиск скиллов, плагинов, тегов...",
                    color = KxMuted,
                    fontSize = 13.sp
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = onQueryChange,
                textStyle = TextStyle(
                    color = KxText,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(KxAccent),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (searchQuery.isNotEmpty()) {
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.size(20.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Clear,
                    contentDescription = "Очистить",
                    tint = KxMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Горизонтальная прокрутка чипов фильтрации: тип (Все, Скиллы, Плагины) + теги.
 */
@Composable
private fun MarketplaceFilterChipsRow(
    selectedType: CustomizationType?,
    selectedTag: String?,
    availableTags: List<String>,
    onSelectType: (CustomizationType?) -> Unit,
    onSelectTag: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Чип: Все типы
        FilterChip(
            label = "все",
            isSelected = selectedType == null && selectedTag == null,
            onClick = {
                onSelectType(null)
                onSelectTag(null)
            }
        )

        // Чип: Только скиллы
        FilterChip(
            label = "скиллы",
            isSelected = selectedType == CustomizationType.SKILL,
            onClick = { onSelectType(CustomizationType.SKILL) }
        )

        // Чип: Только плагины
        FilterChip(
            label = "плагины",
            isSelected = selectedType == CustomizationType.PLUGIN,
            onClick = { onSelectType(CustomizationType.PLUGIN) }
        )

        // Разделитель
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(18.dp)
                .background(KxBorder)
        )

        // Список популярных тегов
        availableTags.take(12).forEach { tag ->
            val isTagSelected = selectedTag.equals(tag, ignoreCase = true)
            FilterChip(
                label = "#$tag",
                isSelected = isTagSelected,
                onClick = { onSelectTag(if (isTagSelected) null else tag) }
            )
        }
    }
}

@Composable
private fun FilterChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val bg = if (isSelected) KxAccent.copy(alpha = 0.18f) else KxCard
    val border = if (isSelected) KxAccent else KxBorder
    val textColor = if (isSelected) KxAccent else KxMuted

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(5.dp))
            .tactileClickable(pressedScale = 0.95f) { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = textColor
        )
    }
}

/**
 * Карточка скилла или плагина.
 */
@Composable
private fun MarketplaceItemCard(
    item: MarketplaceItem,
    currentTab: MarketplaceTab,
    operationState: ItemOperationState,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTagClick: (String) -> Unit
) {
    var isDescriptionExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(KxCard)
            .border(1.dp, KxBorder, RoundedCornerShape(8.dp))
            .padding(14.dp)
    ) {
        // 1. Верхняя строка: тип, имя, версия
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isSkill = item.type == CustomizationType.SKILL
            val typeBadgeColor = if (isSkill) KxAccent else KxPluginAccent
            val typeText = if (isSkill) "[СКИЛЛ]" else "[ПЛАГИН]"

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(typeBadgeColor.copy(alpha = 0.12f))
                    .border(1.dp, typeBadgeColor.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = typeText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = typeBadgeColor
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = item.name,
                color = KxText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = "v${item.version}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = KxMuted
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // 2. Строка автора
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "автор: ",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                color = KxMuted.copy(alpha = 0.7f)
            )
            Text(
                text = item.author,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = KxMuted
            )
            if (item.downloadsCount > 0) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "скачиваний: ${item.downloadsCount}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = KxMuted.copy(alpha = 0.7f)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 3. Описание
        Text(
            text = item.description,
            color = KxText.copy(alpha = 0.88f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = if (isDescriptionExpanded) 12 else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isDescriptionExpanded = !isDescriptionExpanded }
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 4. Бейджи тегов
        if (item.tags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item.tags.forEach { tag ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(KxCardHi)
                            .border(0.5.dp, KxBorder, RoundedCornerShape(3.dp))
                            .tactileClickable(pressedScale = 0.94f) { onTagClick(tag) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "#$tag",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                            color = KxMuted
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Разделительная линия
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(KxBorder)
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 5. Строка действий
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            when {
                // Операция завершилась с ошибкой
                operationState == ItemOperationState.ERROR -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = KxDanger,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "сбой операции",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = KxDanger
                            )
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(KxCardHi)
                                .border(1.dp, KxBorder, RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) {
                                    if (item.isInstalled) onUninstall() else onInstall()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Повторить",
                                color = KxAccent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                // Операция в процессе: установка
                operationState == ItemOperationState.INSTALLING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = KxAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "установка...",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = KxAccent
                        )
                    }
                }
                // Операция в процессе: удаление
                operationState == ItemOperationState.UNINSTALLING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = KxDanger,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "удаление...",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = KxDanger
                        )
                    }
                }
                // Режим отображения в вкладке «Установленные» или установленного элемента
                currentTab == MarketplaceTab.INSTALLED || item.isInstalled -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        // Тактильный Kinetix-свитч активности
                        KinetixTactileSwitch(
                            checked = item.isEnabled,
                            onCheckedChange = { onToggleEnabled(it) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (item.isEnabled) "активен" else "выключен",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = if (item.isEnabled) KxSuccess else KxMuted
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Кнопка обновления при наличии новой версии в каталоге
                        if (item.installedStatus == InstalledStatus.UPDATE_AVAILABLE) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(KxAccent)
                                    .tactileClickable(pressedScale = 0.95f) { onInstall() }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Обновить",
                                        tint = KxOnAccent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Обновить",
                                        color = KxOnAccent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // Кнопка удаления
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(KxDanger.copy(alpha = 0.12f))
                                .border(1.dp, KxDanger.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                                .tactileClickable(pressedScale = 0.95f) { onUninstall() }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Удалить",
                                    tint = KxDanger,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Удалить",
                                    color = KxDanger,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
                // Режим отображения в каталоге (не установлен)
                else -> {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(KxCardHi)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "доступен к загрузке",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = KxMuted
                        )
                    }

                    // Тактильная янтарная кнопка «Установить»
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(KxAccent)
                            .tactileClickable(pressedScale = 0.95f) { onInstall() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Установить",
                                tint = KxOnAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Установить",
                                color = KxOnAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Тактильный переключатель Kinetix UI (44x24 dp) с аналитической ODE-пружиной бегунка.
 */
@Composable
private fun KinetixTactileSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val trackWidth = 44.dp
    val trackHeight = 24.dp
    val thumbSize = 16.dp
    val thumbPadding = 4.dp

    val maxOffset = trackWidth - thumbSize - thumbPadding * 2

    // Анимация смещения бегунка на bouncy-пружине Kinetix
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) maxOffset else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "switchThumbOffset"
    )

    val trackColor by animateColorAsState(
        targetValue = if (checked) KxAccent else KxCardHi,
        label = "switchTrackColor"
    )

    val thumbColor by animateColorAsState(
        targetValue = if (checked) KxOnAccent else KxMuted,
        label = "switchThumbColor"
    )

    Box(
        modifier = modifier
            .padding(vertical = 4.dp)
            .size(width = trackWidth, height = trackHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(trackColor)
            .border(1.dp, KxBorder, RoundedCornerShape(12.dp))
            .tactileClickable(pressedScale = 0.93f) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(horizontal = thumbPadding),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

/**
 * Состояние отсутствия элементов (Empty State).
 */
@Composable
private fun MarketplaceEmptyState(
    currentTab: MarketplaceTab,
    hasFilter: Boolean,
    onClearFilters: () -> Unit,
    onGoToExplore: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(KxCardHi)
                    .border(1.dp, KxBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "[EMPTY_STATE]",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = KxMuted
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = if (hasFilter) {
                    "Ничего не найдено по заданным фильтрам"
                } else if (currentTab == MarketplaceTab.INSTALLED) {
                    "Нет установленных скиллов и плагинов"
                } else {
                    "Каталог пуст"
                },
                color = KxText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (hasFilter) {
                    "Попробуйте изменить поисковый запрос или сбросить фильтры тегов"
                } else if (currentTab == MarketplaceTab.INSTALLED) {
                    "Перейдите во вкладку «Каталог», чтобы выбрать и установить расширения"
                } else {
                    "Проверьте соединение или обновите каталог"
                },
                color = KxMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (hasFilter) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(KxCardHi)
                        .border(1.dp, KxBorder, RoundedCornerShape(5.dp))
                        .tactileClickable(pressedScale = 0.95f) { onClearFilters() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Сбросить фильтры",
                        color = KxAccent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (currentTab == MarketplaceTab.INSTALLED) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(KxAccent)
                        .tactileClickable(pressedScale = 0.95f) { onGoToExplore() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Перейти в каталог",
                        color = KxOnAccent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
