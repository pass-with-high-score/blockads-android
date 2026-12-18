package app.pwhs.blockads.ui.filter

import app.pwhs.blockads.data.repository.FilterCatalogEntry
import app.pwhs.blockads.data.repository.FilterCatalogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FilterCatalogDelegate(
    private val repository: FilterCatalogRepository?,
    private val scope: CoroutineScope,
    private val onAddFilter: suspend (name: String, urls: List<String>, category: String) -> Unit
) {
    private val _sourceUrl = MutableStateFlow(FilterCatalogRepository.DEFAULT_SOURCE_URL)
    val sourceUrl: StateFlow<String> = _sourceUrl.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _allEntries = MutableStateFlow<List<FilterCatalogEntry>>(emptyList())
    private val _entries = MutableStateFlow<List<FilterCatalogEntry>>(emptyList())
    val entries: StateFlow<List<FilterCatalogEntry>> = _entries.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _addingId = MutableStateFlow<String?>(null)
    val addingId: StateFlow<String?> = _addingId.asStateFlow()

    fun setSourceUrl(url: String) {
        _sourceUrl.value = url
    }

    fun setQuery(query: String) {
        _query.value = query
        applyFilter()
    }

    fun clearError() {
        _error.value = null
    }

    fun fetch() {
        val repo = repository
        if (repo == null) {
            _error.value = "Filter catalog is not available"
            return
        }
        if (_isLoading.value) return
        scope.launch {
            _isLoading.value = true
            _error.value = null
            repo.fetchCatalog(_sourceUrl.value).fold(
                onSuccess = {
                    _allEntries.value = it
                    applyFilter()
                },
                onFailure = {
                    _allEntries.value = emptyList()
                    _entries.value = emptyList()
                    _error.value = it.message ?: "Failed to load filter catalog"
                }
            )
            _isLoading.value = false
        }
    }

    fun addEntry(entry: FilterCatalogEntry) {
        val repo = repository ?: return
        if (_addingId.value != null) return
        scope.launch {
            _addingId.value = entry.id
            _error.value = null
            repo.resolveUrls(entry, _sourceUrl.value).fold(
                onSuccess = { urls -> onAddFilter(entry.name, urls, entry.category) },
                onFailure = { _error.value = it.message ?: "Could not get filter URLs" }
            )
            _addingId.value = null
        }
    }

    private fun applyFilter() {
        val q = _query.value.trim()
        _entries.value = if (q.isEmpty()) {
            _allEntries.value
        } else {
            _allEntries.value.filter { entry ->
                entry.name.contains(q, ignoreCase = true) ||
                    entry.description.contains(q, ignoreCase = true)
            }
        }
    }
}
