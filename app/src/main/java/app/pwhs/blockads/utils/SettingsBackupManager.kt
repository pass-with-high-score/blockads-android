package app.pwhs.blockads.utils

import android.content.Context
import android.net.Uri
import app.pwhs.blockads.data.dao.ConfigDao
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.ElementRuleDao
import app.pwhs.blockads.data.dao.FilterListDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.BackupCategory
import app.pwhs.blockads.data.entities.ConfigProfile
import app.pwhs.blockads.data.entities.ConfigProfileBackup
import app.pwhs.blockads.data.entities.CustomDnsRule
import app.pwhs.blockads.data.entities.FilterList
import app.pwhs.blockads.data.entities.FilterListBackup
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.data.entities.FirewallRuleBackup
import app.pwhs.blockads.data.entities.RuleType
import app.pwhs.blockads.data.entities.SettingsBackup
import app.pwhs.blockads.data.entities.WhitelistDomain
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.worker.DailySummaryScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

data class BackupInspectionResult(
    val uri: Uri,
    val version: Int,
    val availableCategories: Set<BackupCategory>
)

class SettingsBackupManager(
    private val context: Context,
    private val appPrefs: AppPreferences,
    private val filterListDao: FilterListDao,
    private val whitelistDomainDao: WhitelistDomainDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val firewallRuleDao: FirewallRuleDao,
    private val configDao: ConfigDao,
    private val filterRepo: FilterListRepository,
    private val elementRuleDao: ElementRuleDao? = null,
) {

    private val jsonPretty = Json {
        prettyPrint = true
        encodeDefaults = false
    }
    private val jsonLenient = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun exportBackup(
        uri: Uri,
        categories: Set<BackupCategory> = BackupCategory.entries.toSet()
    ) = withContext(Dispatchers.IO) {
        val selected = categories.ifEmpty { BackupCategory.entries.toSet() }
        val configProfiles = if (BackupCategory.RULES_AND_FILTERS in selected) {
            val currentDnsId = appPrefs.dnsProviderId.first()
            val currentUpstream = appPrefs.upstreamDns.first()
            val currentFallback = appPrefs.fallbackDns.first()
            val customRules = customDnsRuleDao.getAll()
            val whitelistDomains = whitelistDomainDao.getAll().first()
            val filterLists = filterListDao.getEnabled()
            val whitelistedApps = appPrefs.getWhitelistedAppsSnapshot()
            val firewallRules = firewallRuleDao.getEnabledRules()
            val autoReconnect = appPrefs.autoReconnect.first()
            val safeSearch = appPrefs.safeSearchEnabled.first()
            val youtubeRestricted = appPrefs.youtubeRestrictedMode.first()
            val firewallEnabled = appPrefs.firewallEnabled.first()
            val dailySummary = appPrefs.dailySummaryEnabled.first()
            val milestoneNotifs = appPrefs.milestoneNotificationsEnabled.first()
            val themeMode = appPrefs.themeMode.first()
            val appLanguage = appPrefs.appLanguage.first()

            val fullActiveContent = ProfileUnifiedConfigHelper.generateFullProfile(
                selectedDnsProviderId = currentDnsId,
                customDnsIps = listOf(currentUpstream, currentFallback),
                customRules = customRules,
                whitelistDomains = whitelistDomains,
                enabledFilterLists = filterLists,
                whitelistedApps = whitelistedApps,
                firewallRules = firewallRules,
                autoReconnect = autoReconnect,
                safeSearchEnabled = safeSearch,
                youtubeRestrictedMode = youtubeRestricted,
                firewallEnabled = firewallEnabled,
                dailySummaryEnabled = dailySummary,
                milestoneNotificationsEnabled = milestoneNotifs,
                themeMode = themeMode,
                appLanguage = appLanguage
            )

            val existingProfiles = configDao.getAll()
            if (existingProfiles.isEmpty()) {
                listOf(
                    ConfigProfileBackup(
                        name = ConfigProfile.DEFAULT_NAME,
                        content = fullActiveContent,
                        isActive = true,
                        isBuiltIn = true
                    )
                )
            } else {
                val active = configDao.getActive() ?: existingProfiles.first()
                existingProfiles.map { c ->
                    ConfigProfileBackup(
                        name = c.name,
                        content = if (c.id == active.id) fullActiveContent else c.content,
                        remoteUrl = c.remoteUrl,
                        autoUpdate = c.autoUpdate,
                        isActive = c.isActive,
                        isBuiltIn = c.isBuiltIn,
                        icon = c.icon
                    )
                }
            }
        } else {
            emptyList()
        }

        val fullConfig = SettingsBackupFullConfigHelper.captureFullConfig(
            appPrefs = appPrefs,
            filterListDao = filterListDao,
            firewallRuleDao = firewallRuleDao,
            elementRuleDao = elementRuleDao,
            categories = selected
        )

        val backup = SettingsBackup(
            version = 3,
            configProfiles = configProfiles,
            includedCategories = selected.map { it.name },
            fullConfig = fullConfig
        )

        ExportHelper.openOutputStream(context, uri)?.use { out ->
            out.write(jsonPretty.encodeToString(SettingsBackup.serializer(), backup).toByteArray())
        } ?: throw IllegalStateException("Cannot open output stream for URI: $uri")
    }

    suspend fun inspectBackup(uri: Uri): BackupInspectionResult = withContext(Dispatchers.IO) {
        val rawJson = readUriText(uri)
        val backup = decodeBackupJson(rawJson)
        val available = if (backup.includedCategories.isNotEmpty()) {
            backup.includedCategories.mapNotNull { name ->
                runCatching { BackupCategory.valueOf(name) }.getOrNull()
            }.toSet()
        } else if (backup.fullConfig != null) {
            BackupCategory.entries.toSet()
        } else {
            setOf(
                BackupCategory.RULES_AND_FILTERS,
                BackupCategory.DNS,
                BackupCategory.FIREWALL,
                BackupCategory.APPEARANCE_AND_APP
            )
        }
        BackupInspectionResult(
            uri = uri,
            version = backup.version,
            availableCategories = available.ifEmpty { BackupCategory.entries.toSet() }
        )
    }

    suspend fun importBackup(
        uri: Uri,
        categories: Set<BackupCategory> = BackupCategory.entries.toSet()
    ) = withContext(Dispatchers.IO) {
        val selected = categories.ifEmpty { BackupCategory.entries.toSet() }
        val rawJson = readUriText(uri)
        val backup = decodeBackupJson(rawJson)

        // 1. Config profiles — restore profiles and apply active profile's .conf when rules/filters are selected
        if (backup.configProfiles.isNotEmpty() && BackupCategory.RULES_AND_FILTERS in selected) {
            val existingProfiles = configDao.getAll()
            var activeProfileIdToSet: Long? = null
            var activeProfileContent: String? = null

            for (p in backup.configProfiles) {
                val cleanedContent = ConfigRuleHelper.stripUnsupportedSections(p.content)
                val existing = existingProfiles.firstOrNull { it.name.equals(p.name, ignoreCase = true) }
                if (existing != null) {
                    configDao.update(
                        existing.copy(
                            content = cleanedContent,
                            remoteUrl = p.remoteUrl,
                            autoUpdate = p.autoUpdate,
                            icon = p.icon ?: existing.icon
                        )
                    )
                    if (p.isActive) {
                        activeProfileIdToSet = existing.id
                        activeProfileContent = cleanedContent
                    }
                } else {
                    val newId = configDao.insert(
                        ConfigProfile(
                            name = p.name,
                            content = cleanedContent,
                            remoteUrl = p.remoteUrl,
                            autoUpdate = p.autoUpdate,
                            isActive = p.isActive,
                            isBuiltIn = p.isBuiltIn,
                            icon = p.icon
                        )
                    )
                    if (p.isActive) {
                        activeProfileIdToSet = newId
                        activeProfileContent = cleanedContent
                    }
                }
            }

            if (activeProfileIdToSet != null) {
                configDao.setActive(activeProfileIdToSet)
            } else {
                val firstProfile = configDao.getAll().firstOrNull()
                if (firstProfile != null) {
                    configDao.setActive(firstProfile.id)
                    activeProfileContent = firstProfile.content
                }
            }

            if (activeProfileContent != null) {
                ProfileUnifiedConfigHelper.applyProfileToSystem(
                    content = activeProfileContent,
                    appPrefs = appPrefs,
                    whitelistDomainDao = whitelistDomainDao,
                    customDnsRuleDao = customDnsRuleDao,
                    filterListDao = filterListDao,
                    firewallRuleDao = firewallRuleDao,
                    context = context
                )
            }
        }

        // 2. Restore full v3 app configuration for selected categories
        backup.fullConfig?.let { fullConfig ->
            SettingsBackupFullConfigHelper.restoreFullConfig(
                config = fullConfig,
                context = context,
                appPrefs = appPrefs,
                filterListDao = filterListDao,
                firewallRuleDao = firewallRuleDao,
                elementRuleDao = elementRuleDao,
                categories = selected
            )
        }

        // 3. Backward-compatible fallback for legacy v1 backups
        if (backup.version == 1 || (backup.configProfiles.isEmpty() && backup.fullConfig == null)) {
            restoreLegacySettings(backup)
            if (backup.configProfiles.isEmpty()) {
                val active = configDao.getActive() ?: configDao.getAll().firstOrNull()
                if (active != null) {
                    val migratedContent = ProfileUnifiedConfigHelper.generateFullProfile(
                        selectedDnsProviderId = appPrefs.dnsProviderId.first(),
                        customDnsIps = listOf(backup.upstreamDns, backup.fallbackDns),
                        customRules = customDnsRuleDao.getAll(),
                        whitelistDomains = whitelistDomainDao.getAll().first(),
                        enabledFilterLists = filterListDao.getEnabled(),
                        whitelistedApps = appPrefs.getWhitelistedAppsSnapshot(),
                        firewallRules = firewallRuleDao.getEnabledRules()
                    )
                    configDao.update(active.copy(content = migratedContent))
                }
            }
        }

        // 3. Reload repository in-memory caches
        filterRepo.loadWhitelist()
        filterRepo.loadCustomRules()
    }

    private fun readUriText(uri: Uri): String {
        return if (uri.scheme == "file") {
            uri.path?.let { File(it).readText(Charsets.UTF_8) }
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            }
        } ?: throw IllegalStateException("Cannot read file from URI: $uri")
    }

    private suspend fun restoreLegacySettings(backup: SettingsBackup) {
        appPrefs.setUpstreamDns(backup.upstreamDns)
        appPrefs.setFallbackDns(backup.fallbackDns)
        appPrefs.setAutoReconnect(backup.autoReconnect)
        appPrefs.setThemeMode(backup.themeMode)
        appPrefs.setAppLanguage(backup.appLanguage)
        appPrefs.setSafeSearchEnabled(backup.safeSearchEnabled)
        appPrefs.setYoutubeRestrictedMode(backup.youtubeRestrictedMode)
        appPrefs.setDailySummaryEnabled(backup.dailySummaryEnabled)
        if (backup.dailySummaryEnabled) {
            DailySummaryScheduler.scheduleDailySummary(context)
        } else {
            DailySummaryScheduler.cancelDailySummary(context)
        }
        appPrefs.setMilestoneNotificationsEnabled(backup.milestoneNotificationsEnabled)
        appPrefs.setFirewallEnabled(backup.firewallEnabled)

        val existingFilters = filterListDao.getAllSync().toMutableList()
        backup.filterLists.forEach { f ->
            val existing = ProfileUnifiedConfigHelper.findMatchingFilter(existingFilters, f.url, f.name)
                ?: filterListDao.getByUrl(f.url)
                ?: filterListDao.getByOriginalUrl(f.url)
            if (existing != null) {
                if (existing.isEnabled != f.isEnabled) {
                    filterListDao.setEnabled(existing.id, f.isEnabled)
                }
            } else {
                val inserted = FilterList(name = f.name, url = f.url, isEnabled = f.isEnabled)
                val newId = filterListDao.insert(inserted)
                existingFilters.add(inserted.copy(id = newId))
            }
        }

        backup.whitelistDomains.forEach { domain ->
            val clean = domain.trim().lowercase()
            if (clean.isNotBlank() && whitelistDomainDao.exists(clean) == 0) {
                whitelistDomainDao.insert(WhitelistDomain(domain = clean))
            }
        }

        val existingRules = customDnsRuleDao.getAll().map { it.rule }.toSet()
        backup.blocklistDomains.forEach { domain ->
            val clean = domain.trim().lowercase()
            if (clean.isNotBlank()) {
                val ruleText = "||$clean^"
                if (ruleText !in existingRules && customDnsRuleDao.exists(ruleText) == 0) {
                    customDnsRuleDao.insert(
                        CustomDnsRule(
                            rule = ruleText,
                            ruleType = RuleType.BLOCK,
                            domain = clean,
                            isEnabled = true
                        )
                    )
                }
            }
        }

        val current = appPrefs.getWhitelistedAppsSnapshot()
        appPrefs.setWhitelistedApps(current + backup.whitelistedApps.toSet())

        val updatedRules = customDnsRuleDao.getAll().map { it.rule }.toSet()
        backup.customRules.forEach { ruleText ->
            val trimmed = ruleText.trim()
            if (trimmed.isNotBlank() && trimmed !in updatedRules) {
                val rule = CustomRuleParser.parseRule(trimmed)
                if (rule != null) {
                    customDnsRuleDao.insert(rule)
                }
            }
        }

        backup.firewallRules.forEach { r ->
            if (firewallRuleDao.getByPackageName(r.packageName) == null) {
                firewallRuleDao.insert(
                    FirewallRule(
                        packageName = r.packageName,
                        blockWifi = r.blockWifi,
                        blockMobileData = r.blockMobileData,
                        blockRoaming = r.blockRoaming,
                        blockLan = r.blockLan,
                        scheduleEnabled = r.scheduleEnabled,
                        scheduleStartHour = r.scheduleStartHour,
                        scheduleStartMinute = r.scheduleStartMinute,
                        scheduleEndHour = r.scheduleEndHour,
                        scheduleEndMinute = r.scheduleEndMinute,
                        scheduleDays = r.scheduleDays,
                        scheduleDayOverrides = r.scheduleDayOverrides,
                        isEnabled = r.isEnabled
                    )
                )
            }
        }
    }

    internal fun decodeBackupJson(rawJson: String): SettingsBackup {
        val normalized = rawJson.removePrefix("\uFEFF").trim()
        return try {
            jsonLenient.decodeFromString(SettingsBackup.serializer(), normalized)
        } catch (primaryError: SerializationException) {
            // Recover backups previously corrupted by non-truncated SAF overwrites (trailing bytes after root object).
            val recovered = extractFirstJsonObject(normalized)
                ?: throw primaryError
            if (recovered.length == normalized.length) throw primaryError
            Timber.w(
                primaryError,
                "Recovered backup JSON after stripping %d trailing chars",
                normalized.length - recovered.length
            )
            jsonLenient.decodeFromString(SettingsBackup.serializer(), recovered)
        }
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start == -1) return null

        var depth = 0
        var inString = false
        var escaped = false

        for (i in start until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }
}
