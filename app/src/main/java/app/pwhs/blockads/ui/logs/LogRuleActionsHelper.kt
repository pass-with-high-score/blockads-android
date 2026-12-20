package app.pwhs.blockads.ui.logs

import android.content.Context
import androidx.core.content.FileProvider.getUriForFile
import app.pwhs.blockads.R
import app.pwhs.blockads.data.dao.CustomDnsRuleDao
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.dao.WhitelistDomainDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.CustomDnsRule
import app.pwhs.blockads.data.entities.DnsLogEntry
import app.pwhs.blockads.data.entities.FirewallRule
import app.pwhs.blockads.data.entities.RuleType
import app.pwhs.blockads.data.entities.WhitelistDomain
import app.pwhs.blockads.data.repository.FilterListRepository
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.ui.event.UiEvent
import app.pwhs.blockads.ui.event.toast
import app.pwhs.blockads.utils.CustomRuleParser
import app.pwhs.blockads.utils.isDomainTarget
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class LogRuleActionsHelper(
    private val context: Context,
    private val whitelistDomainDao: WhitelistDomainDao,
    private val customDnsRuleDao: CustomDnsRuleDao,
    private val filterListRepository: FilterListRepository,
    private val appPrefs: AppPreferences,
    private val firewallRuleDao: FirewallRuleDao?,
    private val events: MutableSharedFlow<UiEvent>,
    private val undoEvents: MutableSharedFlow<LogUndoEvent>,
    private val clock: () -> Long,
) {

    suspend fun toggleWhitelistApp(packageName: String) {
        if (packageName.isBlank()) return
        appPrefs.toggleWhitelistedApp(packageName)
        if (!app.pwhs.blockads.service.RootProxyService.canHotReloadWhitelistFor(packageName)) {
            ServiceController.requestRestart(context)
        }
    }

    suspend fun toggleAppFirewall(packageName: String) {
        if (packageName.isBlank() || firewallRuleDao == null) return
        val existing = firewallRuleDao.getByPackageName(packageName)
        when {
            existing == null -> firewallRuleDao.insert(FirewallRule(packageName = packageName))
            !existing.isEnabled -> firewallRuleDao.insert(existing.copy(isEnabled = true))
            else -> firewallRuleDao.deleteByPackageName(packageName)
        }
        ServiceController.requestRestart(context)
    }

    suspend fun bulkBlock(entries: List<DnsLogEntry>) {
        val domains = entries.asSequence()
            .filter { it.isDomainTarget() }
            .map { it.domain.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (domains.isEmpty()) return
        var added = 0
        for (domain in domains) {
            val ruleText = CustomRuleParser.formatBlockRule(domain)
            val rule = CustomRuleParser.parseRule(ruleText) ?: continue
            if (customDnsRuleDao.exists(rule.rule) == 0) {
                customDnsRuleDao.insert(rule)
                added++
            }
        }
        if (added > 0) {
            filterListRepository.loadCustomRules()
            events.toast(R.string.log_bulk_blocked, listOf(added))
        } else {
            events.toast(R.string.rule_added)
        }
    }

    suspend fun bulkWhitelist(entries: List<DnsLogEntry>) {
        val domains = entries.asSequence()
            .filter { it.isDomainTarget() }
            .map { it.domain.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (domains.isEmpty()) return
        var added = 0
        for (domain in domains) {
            if (whitelistDomainDao.exists(domain) == 0) {
                whitelistDomainDao.insert(WhitelistDomain(domain = domain))
                added++
            }
        }
        if (added > 0) {
            filterListRepository.loadWhitelist()
            events.toast(R.string.log_bulk_whitelisted, listOf(added))
        } else {
            events.toast(R.string.log_already_whitelisted)
        }
    }

    suspend fun addToWhitelist(domain: String) {
        val cleanDomain = domain.trim().lowercase()
        if (cleanDomain.isEmpty()) return
        if (whitelistDomainDao.exists(cleanDomain) == 0) {
            whitelistDomainDao.insert(WhitelistDomain(domain = cleanDomain))
            undoEvents.tryEmit(LogUndoEvent.Whitelisted(cleanDomain))
            filterListRepository.loadWhitelist()
        } else {
            events.toast(R.string.log_already_whitelisted)
        }
    }

    suspend fun undoWhitelist(domain: String) {
        whitelistDomainDao.deleteByDomain(domain)
        filterListRepository.loadWhitelist()
    }

    suspend fun addToCustomBlockRules(domain: String) {
        val cleanDomain = domain.trim().lowercase()
        if (cleanDomain.isEmpty()) return
        val ruleText = CustomRuleParser.formatBlockRule(cleanDomain)
        val rule = CustomRuleParser.parseRule(ruleText) ?: return
        if (customDnsRuleDao.exists(rule.rule) == 0) {
            customDnsRuleDao.insert(rule)
            undoEvents.tryEmit(LogUndoEvent.Blocked(cleanDomain))
            filterListRepository.loadCustomRules()
        } else {
            events.toast(R.string.rule_added)
        }
    }

    suspend fun undoBlock(domain: String) {
        customDnsRuleDao.deleteBlockRuleByDomain(domain)
        filterListRepository.loadCustomRules()
    }

    suspend fun toggleDomainRuleForApp(domain: String, packageName: String, isBlock: Boolean) {
        val cleanDomain = domain.trim().lowercase()
        val cleanPackage = packageName.trim()
        if (cleanDomain.isBlank() || cleanPackage.isBlank()) return
        val ruleType = if (isBlock) RuleType.BLOCK else RuleType.ALLOW
        if (customDnsRuleDao.existsForApp(cleanDomain, ruleType.name, cleanPackage) > 0) {
            customDnsRuleDao.deleteForApp(cleanDomain, ruleType.name, cleanPackage)
            filterListRepository.loadCustomRules()
            events.toast(R.string.log_action_undone)
        } else {
            val policy = if (isBlock) "reject" else "direct"
            val ruleText = "host-suffix, $cleanDomain, $policy"
            customDnsRuleDao.insert(
                CustomDnsRule(
                    rule = ruleText,
                    ruleType = ruleType,
                    domain = cleanDomain,
                    packageName = cleanPackage
                )
            )
            filterListRepository.loadCustomRules()
            val toastRes = if (isBlock) R.string.blocklist_domain_added else R.string.whitelist_domain_added
            events.toast(toastRes, listOf(cleanDomain))
        }
    }

    suspend fun addWildcardWhitelist(domain: String) {
        val cleanDomain = domain.trim().lowercase()
        if (cleanDomain.isEmpty()) return
        val domainRuleText = "@@||$cleanDomain^"
        val wildcardRuleText = "@@||*.$cleanDomain^"
        var addedAny = false

        if (customDnsRuleDao.exists(domainRuleText) == 0) {
            CustomRuleParser.parseRule(domainRuleText)?.let {
                customDnsRuleDao.insert(it)
                addedAny = true
            }
        }
        if (customDnsRuleDao.exists(wildcardRuleText) == 0) {
            CustomRuleParser.parseRule(wildcardRuleText)?.let {
                customDnsRuleDao.insert(it)
                addedAny = true
            }
        }
        if (addedAny) {
            filterListRepository.loadCustomRules()
        }
        events.toast(R.string.log_wildcard_whitelisted, listOf(cleanDomain))
    }

    fun exportCsv(currentLogs: List<DnsLogEntry>, filterNames: Map<String, String>) {
        try {
            if (currentLogs.isEmpty()) {
                events.tryEmit(UiEvent.ToastRes(R.string.logs_empty))
                return
            }
            val logsDir = File(context.cacheDir, "logs")
            if (!logsDir.exists()) logsDir.mkdirs()

            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date(clock()))
            val file = File(logsDir, "blockads_dns_logs_$timeStamp.csv")
            file.bufferedWriter().use { writer ->
                DnsLogExporter.writeCsv(
                    writer = writer,
                    logs = currentLogs,
                    filterNames = filterNames
                )
            }
            val uri = getUriForFile(context, "${context.packageName}.fileprovider", file)
            events.tryEmit(UiEvent.ShareFile(uri, "text/csv"))
        } catch (e: Exception) {
            events.tryEmit(UiEvent.ToastText("Failed to export logs: ${e.message}"))
        }
    }
}
