package app.pwhs.blockads.ui.browser

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.ElementRuleDao
import app.pwhs.blockads.data.entities.ElementRule
import app.pwhs.blockads.ui.browser.data.SearchEngine
import app.pwhs.blockads.ui.browser.data.SearchSuggestionRepository
import app.pwhs.blockads.ui.browser.interceptor.BrowserAdBlocker
import app.pwhs.blockads.ui.browser.rules.BrowserRuleRepository
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

@OptIn(FlowPreview::class)
class BrowserViewModel(
    application: Application,
    private val ruleRepository: BrowserRuleRepository,
    private val suggestionRepository: SearchSuggestionRepository,
    private val elementRuleDao: ElementRuleDao,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(
        BrowserUiState(
            ruleVersion = ruleRepository.currentRules.value.version,
            ruleDomainsCount = ruleRepository.currentRules.value.adDomains.ifEmpty {
                listOf(BrowserAdBlocker.domainsCount.toString())
            }.size
        )
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<BrowserUiEffect>(Channel.BUFFERED)
    val uiEffect = _uiEffect.receiveAsFlow()

    init {
        viewModelScope.launch {
            ruleRepository.currentRules.collect { pkg ->
                _uiState.update {
                    it.copy(
                        ruleVersion = pkg.version,
                        ruleDomainsCount = if (pkg.adDomains.isNotEmpty()) pkg.adDomains.size else BrowserAdBlocker.domainsCount
                    )
                }
            }
        }

        // Live search autocomplete debounced at 250ms
        viewModelScope.launch {
            _uiState
                .map { it.searchQuery }
                .distinctUntilChanged()
                .debounce(250)
                .collect { query ->
                    if (query.length >= 2) {
                        val suggestions = suggestionRepository.getSuggestions(query)
                        _uiState.update { it.copy(suggestions = suggestions) }
                    } else {
                        _uiState.update { it.copy(suggestions = emptyList()) }
                    }
                }
        }
    }

    fun processIntent(intent: BrowserUiIntent) {
        when (intent) {
            is BrowserUiIntent.LoadUrl -> {
                val targetUrl = resolveUrl(intent.url, _uiState.value.selectedSearchEngine)
                _uiState.update {
                    it.copy(
                        currentUrl = targetUrl,
                        displayUrl = targetUrl,
                        showShortcuts = false,
                        isSearchSheetVisible = false
                    )
                }
                viewModelScope.launch {
                    _uiEffect.send(BrowserUiEffect.NavigateUrl(targetUrl))
                }
            }
            is BrowserUiIntent.Reload -> {
                _uiState.update { it.copy(currentUrl = it.displayUrl) }
            }
            is BrowserUiIntent.GoBack -> {
                // Navigation handled by WebView directly
            }
            is BrowserUiIntent.GoForward -> {
                // Navigation handled by WebView directly
            }
            is BrowserUiIntent.ToggleDesktopMode -> {
                _uiState.update { it.copy(isDesktopMode = !it.isDesktopMode) }
            }
            is BrowserUiIntent.ToggleAdBlock -> {
                _uiState.update { it.copy(adBlockEnabled = !it.adBlockEnabled) }
            }
            is BrowserUiIntent.TogglePopupBlock -> {
                _uiState.update { it.copy(popupBlockEnabled = !it.popupBlockEnabled) }
            }
            is BrowserUiIntent.ToggleShortcuts -> {
                _uiState.update { it.copy(showShortcuts = !it.showShortcuts) }
            }
            is BrowserUiIntent.ClearData -> {
                clearBrowsingData()
            }
            is BrowserUiIntent.UpdateProgress -> {
                _uiState.update {
                    it.copy(
                        progress = intent.progress,
                        isLoading = intent.progress in 1..99
                    )
                }
            }
            is BrowserUiIntent.PageStarted -> {
                _uiState.update {
                    it.copy(
                        displayUrl = intent.url,
                        isLoading = true
                    )
                }
            }
            is BrowserUiIntent.PageFinished -> {
                _uiState.update {
                    it.copy(
                        displayUrl = intent.url,
                        pageTitle = intent.title.ifEmpty { intent.url },
                        isLoading = false
                    )
                }
                viewModelScope.launch {
                    val domain = runCatching { Uri.parse(intent.url).host?.removePrefix("www.") }.getOrNull()
                    if (!domain.isNullOrBlank()) {
                        val selectors = elementRuleDao.getSelectorsForDomain(domain)
                        if (selectors.isNotEmpty()) {
                            _uiEffect.send(BrowserUiEffect.InjectUserElementRules(selectors))
                        }
                    }
                }
            }
            is BrowserUiIntent.AdBlocked -> {
                _uiState.update { it.copy(blockedCount = it.blockedCount + 1) }
            }
            is BrowserUiIntent.CheckRuleUpdates -> {
                checkForRuleUpdates()
            }
            is BrowserUiIntent.UpdateSearchQuery -> {
                _uiState.update { it.copy(searchQuery = intent.query) }
            }
            is BrowserUiIntent.SelectSearchEngine -> {
                _uiState.update { it.copy(selectedSearchEngine = intent.engine) }
            }
            is BrowserUiIntent.ToggleSearchSheet -> {
                _uiState.update {
                    it.copy(
                        isSearchSheetVisible = intent.visible,
                        searchQuery = if (intent.visible) it.displayUrl else "",
                        suggestions = emptyList()
                    )
                }
            }
            is BrowserUiIntent.SubmitSearch -> {
                val targetUrl = resolveUrl(intent.query, _uiState.value.selectedSearchEngine)
                _uiState.update {
                    it.copy(
                        currentUrl = targetUrl,
                        displayUrl = targetUrl,
                        isSearchSheetVisible = false,
                        showShortcuts = false
                    )
                }
                viewModelScope.launch {
                    _uiEffect.send(BrowserUiEffect.NavigateUrl(targetUrl))
                }
            }
            is BrowserUiIntent.ToggleBentoMenu -> {
                _uiState.update { it.copy(isBentoMenuVisible = intent.visible) }
            }
            is BrowserUiIntent.ToggleDebugLogger -> {
                _uiState.update { it.copy(isDebugLoggerVisible = intent.visible) }
            }
            is BrowserUiIntent.UpdateBottomBarVisibility -> {
                _uiState.update { it.copy(isBottomBarVisible = intent.visible) }
            }
            is BrowserUiIntent.ActivateElementPicker -> {
                _uiState.update {
                    it.copy(
                        isElementPickerActive = true,
                        isBentoMenuVisible = false
                    )
                }
            }
            is BrowserUiIntent.DeactivateElementPicker -> {
                _uiState.update { it.copy(isElementPickerActive = false) }
            }
            is BrowserUiIntent.ElementRulePicked -> {
                if (!_uiState.value.isElementPickerActive) {
                    Timber.w("Ignored unrequested ElementRulePicked callback")
                    return
                }
                val cleanDomain = intent.domain.trim().lowercase().removePrefix("www.")
                val activeUrl = _uiState.value.displayUrl.ifBlank { _uiState.value.currentUrl }
                val activeHost = android.net.Uri.parse(activeUrl).host
                    ?.lowercase()?.removePrefix("www.")
                val cleanSelector = intent.cssSelector.trim()
                if (cleanDomain.isBlank() ||
                    (activeHost != null && cleanDomain != activeHost) ||
                    cleanSelector.isBlank() ||
                    cleanSelector.length > 512 ||
                    cleanSelector.contains("</style", ignoreCase = true)
                ) {
                    Timber.w("Rejected invalid ElementRulePicked payload for domain=%s", cleanDomain)
                    return
                }
                viewModelScope.launch {
                    elementRuleDao.insert(
                        ElementRule(
                            domain = cleanDomain,
                            cssSelector = cleanSelector
                        )
                    )
                    _uiState.update { it.copy(isElementPickerActive = false) }
                    val selectors = elementRuleDao.getSelectorsForDomain(cleanDomain)
                    _uiEffect.send(BrowserUiEffect.InjectUserElementRules(selectors))
                    val app = getApplication<Application>()
                    _uiEffect.send(BrowserUiEffect.ShowToast(app.getString(R.string.browser_element_blocked_on, cleanDomain)))
                }
            }
            is BrowserUiIntent.NavigateToElementRules -> {
                viewModelScope.launch {
                    _uiState.update { it.copy(isBentoMenuVisible = false) }
                    _uiEffect.send(BrowserUiEffect.NavigateToElementRules)
                }
            }
        }
    }

    private fun resolveUrl(input: String, engine: SearchEngine): String {
        val trimmed = input.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> engine.buildSearchUrl(trimmed)
        }
    }

    private fun checkForRuleUpdates() {
        if (_uiState.value.isCheckingRuleUpdates) return

        _uiState.update { it.copy(isCheckingRuleUpdates = true) }
        viewModelScope.launch {
            val result = ruleRepository.checkAndUpdate()
            ruleRepository.checkAndUpdateModules()
            _uiState.update { it.copy(isCheckingRuleUpdates = false) }

            result.fold(
                onSuccess = { updated ->
                    val app = getApplication<Application>()
                    val message = if (updated) {
                        app.getString(
                            R.string.browser_rules_updated_format,
                            _uiState.value.ruleVersion,
                            _uiState.value.ruleDomainsCount
                        )
                    } else {
                        app.getString(
                            R.string.browser_rules_already_latest,
                            _uiState.value.ruleVersion
                        )
                    }
                    _uiEffect.send(BrowserUiEffect.ShowToast(message))
                },
                onFailure = { error ->
                    val app = getApplication<Application>()
                    val errDetail = error.localizedMessage ?: app.getString(R.string.browser_rules_update_error_network)
                    _uiEffect.send(
                        BrowserUiEffect.ShowToast(app.getString(R.string.browser_rules_update_error, errDetail))
                    )
                }
            )
        }
    }

    private fun clearBrowsingData() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            val app = getApplication<Application>()
            viewModelScope.launch {
                _uiEffect.send(BrowserUiEffect.ShowToast(app.getString(R.string.browser_data_cleared)))
            }
        } catch (e: Exception) {
            val app = getApplication<Application>()
            viewModelScope.launch {
                _uiEffect.send(BrowserUiEffect.ShowToast(app.getString(R.string.browser_data_clear_error, e.message.orEmpty())))
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Auto-clean incognito cookies on session end
        if (_uiState.value.isIncognito) {
            CookieManager.getInstance().removeAllCookies(null)
        }
    }
}
