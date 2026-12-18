package app.pwhs.blockads.ui.filter.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.component.LocalFloatingBottomBarPadding
import app.pwhs.blockads.ui.component.rememberIsExpandedLayout
import app.pwhs.blockads.ui.filter.data.FilterCategoryTab
import app.pwhs.blockads.ui.filter.data.matchesCategory
import app.pwhs.blockads.ui.filter.detail.FilterDetailScreen
import app.pwhs.shared.data.entities.FilterList as FilterListEntity

@Composable
fun FilterCategoryPager(
    pagerState: PagerState,
    categories: List<FilterCategoryTab>,
    filterLists: List<FilterListEntity>,
    starredUrls: Set<String>,
    isStore: Boolean,
    selectedTag: String?,
    isSearching: Boolean,
    searchQuery: String,
    customFilterTags: Set<String>,
    tagActiveCounts: Map<String, Int>,
    externalFilterId: Long?,
    onExternalFilterIdConsumed: () -> Unit,
    onNavigateToFilterDetail: (Long) -> Unit,
    onToggleFilter: (FilterListEntity) -> Unit,
    onRequestDeleteFilter: (FilterListEntity) -> Unit,
    onEditFilter: (FilterListEntity) -> Unit,
    onToggleStar: (FilterListEntity) -> Unit,
    onShowAddDialog: () -> Unit,
    onBrowseCatalog: () -> Unit,
    onSelectTag: (String?) -> Unit,
    onCreateTagClick: () -> Unit,
    onDeleteTag: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize()
    ) { page ->
        val currentTab = categories[page]
        val displayFilters = remember(filterLists, currentTab, starredUrls, isStore, selectedTag) {
            if (isStore) {
                val storeFilters = when (selectedTag) {
                    null -> filterLists
                    TAG_STARRED -> filterLists.filter { starredUrls.contains(it.url) }
                    else -> filterLists.filter { it.category.equals(selectedTag, ignoreCase = true) }
                }
                storeFilters.sortedWith(compareByDescending<FilterListEntity> { it.isEnabled }.thenBy { it.name })
            } else {
                val tabFilters = filterLists.filter { it.matchesCategory(currentTab, starredUrls) }
                if (currentTab == FilterCategoryTab.ALL) {
                    tabFilters.sortedWith(compareByDescending<FilterListEntity> { it.isEnabled }.thenBy { it.name })
                } else {
                    tabFilters
                }
            }
        }

        if (currentTab == FilterCategoryTab.CUSTOM) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isExpanded = rememberIsExpandedLayout(maxWidth)
                if (isExpanded) {
                    var selectedFilterId by rememberSaveable { mutableStateOf<Long?>(null) }
                    LaunchedEffect(externalFilterId) {
                        if (externalFilterId != null) {
                            selectedFilterId = externalFilterId
                            onExternalFilterIdConsumed()
                        }
                    }
                    val activeFilterId = selectedFilterId
                        ?.takeIf { id -> displayFilters.any { it.id == id } }
                        ?: displayFilters.firstOrNull()?.id

                    Row(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .weight(0.46f)
                                .fillMaxHeight()
                        ) {
                            if (isStore) {
                                FilterTagChipRow(
                                    tags = customFilterTags,
                                    selectedTag = selectedTag,
                                    onSelectTag = onSelectTag,
                                    onCreateTagClick = onCreateTagClick,
                                    activeCounts = tagActiveCounts,
                                    onDeleteTag = onDeleteTag
                                )
                            }
                            if (isSearching && displayFilters.isEmpty()) {
                                EmptyCategorySearch(searchQuery)
                            } else if (isStore && selectedTag == TAG_STARRED && displayFilters.isEmpty()) {
                                EmptyStarredFilter()
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 12.dp,
                                        top = 12.dp,
                                        bottom = 24.dp + LocalFloatingBottomBarPadding.current
                                    )
                                ) {
                                    item {
                                        CustomTabContent(
                                            customFilters = displayFilters,
                                            onToggle = onToggleFilter,
                                            onDelete = onRequestDeleteFilter,
                                            onEdit = onEditFilter,
                                            onFilterClick = { id -> selectedFilterId = id },
                                            onShowAddDialog = onShowAddDialog,
                                            starredUrls = starredUrls,
                                            onToggleStar = onToggleStar,
                                            emptyText = if (selectedTag != null) stringResource(R.string.filter_tag_empty) else null,
                                            onBrowseCatalog = onBrowseCatalog
                                        )
                                    }
                                }
                            }
                        }
                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                        Box(
                            modifier = Modifier
                                .weight(0.54f)
                                .fillMaxHeight()
                        ) {
                            if (activeFilterId != null) {
                                FilterDetailScreen(
                                    filterId = activeFilterId,
                                    showBackButton = false,
                                    onNavigateBack = { selectedFilterId = null }
                                )
                            }
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (isStore) {
                            FilterTagChipRow(
                                tags = customFilterTags,
                                selectedTag = selectedTag,
                                onSelectTag = onSelectTag,
                                onCreateTagClick = onCreateTagClick,
                                activeCounts = tagActiveCounts,
                                onDeleteTag = onDeleteTag
                            )
                        }
                        if (isSearching && displayFilters.isEmpty()) {
                            EmptyCategorySearch(searchQuery)
                        } else if (isStore && selectedTag == TAG_STARRED && displayFilters.isEmpty()) {
                            EmptyStarredFilter()
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 12.dp,
                                    bottom = 24.dp + LocalFloatingBottomBarPadding.current
                                )
                            ) {
                                item {
                                    CustomTabContent(
                                        customFilters = displayFilters,
                                        onToggle = onToggleFilter,
                                        onDelete = onRequestDeleteFilter,
                                        onEdit = onEditFilter,
                                        onFilterClick = onNavigateToFilterDetail,
                                        onShowAddDialog = onShowAddDialog,
                                        starredUrls = starredUrls,
                                        onToggleStar = onToggleStar,
                                        emptyText = if (selectedTag != null) stringResource(R.string.filter_tag_empty) else null,
                                        onBrowseCatalog = onBrowseCatalog
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (currentTab == FilterCategoryTab.STARRED && displayFilters.isEmpty() && !isSearching) {
            EmptyStarredFilter()
        } else {
            if (isSearching && displayFilters.isEmpty()) {
                EmptyCategorySearch(searchQuery)
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    if (rememberIsExpandedLayout(maxWidth)) {
                        var selectedFilterId by rememberSaveable { mutableStateOf<Long?>(null) }
                        LaunchedEffect(externalFilterId) {
                            if (externalFilterId != null) {
                                selectedFilterId = externalFilterId
                                onExternalFilterIdConsumed()
                            }
                        }
                        val activeFilterId = selectedFilterId
                            ?.takeIf { id -> displayFilters.any { it.id == id } }
                            ?: displayFilters.firstOrNull()?.id

                        Row(modifier = Modifier.fillMaxSize()) {
                            LazyColumn(
                                modifier = Modifier
                                    .weight(0.46f)
                                    .fillMaxHeight(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 12.dp,
                                    top = 16.dp,
                                    bottom = 24.dp + LocalFloatingBottomBarPadding.current
                                )
                            ) {
                                filterListItems(
                                    filters = displayFilters,
                                    onToggle = onToggleFilter,
                                    onFilterClick = { id -> selectedFilterId = id },
                                    starredUrls = starredUrls,
                                    onToggleStar = onToggleStar
                                )
                            }

                            VerticalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )

                            Box(
                                modifier = Modifier
                                    .weight(0.54f)
                                    .fillMaxHeight()
                            ) {
                                if (activeFilterId != null) {
                                    FilterDetailScreen(
                                        filterId = activeFilterId,
                                        showBackButton = false,
                                        onNavigateBack = { selectedFilterId = null }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 16.dp,
                                bottom = 24.dp + LocalFloatingBottomBarPadding.current
                            )
                        ) {
                            filterListItems(
                                filters = displayFilters,
                                onToggle = onToggleFilter,
                                onFilterClick = onNavigateToFilterDetail,
                                starredUrls = starredUrls,
                                onToggleStar = onToggleStar
                            )
                        }
                    }
                }
            }
        }
    }
}
