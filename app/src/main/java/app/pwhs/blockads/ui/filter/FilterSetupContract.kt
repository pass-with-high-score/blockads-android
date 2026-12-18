package app.pwhs.blockads.ui.filter

import app.pwhs.blockads.data.repository.FilterCatalogEntry
import app.pwhs.blockads.data.repository.FilterCatalogRepository
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.shared.data.entities.FilterList

data class FilterSetupUiState(
    val filterLists: List<FilterList> = emptyList(),
    val filteredFilterLists: List<FilterList> = emptyList(),
    val searchQuery: String = "",
    val selectedTag: String? = null,
    val starredFilterUrls: Set<String> = emptySet(),
    val isUpdatingFilter: Boolean = false,
    val updateProgress: Int? = null,
    val isAddingCustomFilter: Boolean = false,
    val addFilterProgress: Int? = null,
    val addFilterProgressDetail: String? = null,
    val catalogSourceUrl: String = FilterCatalogRepository.DEFAULT_SOURCE_URL,
    val catalogQuery: String = "",
    val catalogEntries: List<FilterCatalogEntry> = emptyList(),
    val isCatalogLoading: Boolean = false,
    val catalogError: String? = null,
    val addingCatalogEntryId: String? = null,
)

sealed interface FilterSetupUiIntent {
    data class SelectTag(val tag: String?) : FilterSetupUiIntent
    data class CreateTag(val tag: String) : FilterSetupUiIntent
    data class DeleteTag(val tag: String) : FilterSetupUiIntent
    data class SetStoreUseDefaultFilters(val enabled: Boolean) : FilterSetupUiIntent
    data class SetSearchQuery(val query: String) : FilterSetupUiIntent
    data class ToggleFilterList(val filter: FilterList) : FilterSetupUiIntent
    data class ToggleStarredFilter(val filter: FilterList) : FilterSetupUiIntent
    data class AddFilterList(val name: String, val url: String, val category: String) : FilterSetupUiIntent
    data class EditFilterList(val filter: FilterList, val name: String, val url: String, val category: String, val buildLocally: Boolean = false) : FilterSetupUiIntent
    data class RequestDeleteFilterList(val filter: FilterList) : FilterSetupUiIntent
    data class CancelDeleteFilterList(val filter: FilterList) : FilterSetupUiIntent
    data class CommitDeleteFilterList(val filter: FilterList) : FilterSetupUiIntent
    data class DeleteFilterList(val filter: FilterList) : FilterSetupUiIntent
    data object UpdateAllFilters : FilterSetupUiIntent
    data object DismissSupportError : FilterSetupUiIntent
    data class SetCatalogSourceUrl(val url: String) : FilterSetupUiIntent
    data class SetCatalogQuery(val query: String) : FilterSetupUiIntent
    data object FetchFilterCatalog : FilterSetupUiIntent
    data class AddCatalogEntry(val entry: FilterCatalogEntry) : FilterSetupUiIntent
    data object ClearCatalogError : FilterSetupUiIntent
}

typealias FilterSetupUiEffect = UiEvent
