package app.pwhs.blockads.service

import android.content.Context
import app.pwhs.blockads.data.entities.FirewallRule
import timber.log.Timber

/**
 * Generates Go ruleset lines that block local-network (LAN / multicast / broadcast)
 * TCP and UDP traffic per app UID when [FirewallRule.blockLan] is enabled.
 */
object LanFirewallRuleBuilder {

    /**
     * Builds `[filter_local]` ruleset lines for every enabled [FirewallRule] with [FirewallRule.blockLan].
     */
    fun buildRulesetLines(
        context: Context,
        firewallEnabled: Boolean,
        rules: List<FirewallRule>
    ): List<String> = buildRulesetLines(
        firewallEnabled = firewallEnabled,
        rules = rules,
        uidResolver = { pkg ->
            try {
                context.packageManager.getApplicationInfo(pkg, 0).uid
            } catch (_: Exception) {
                null
            }
        },
        ownUid = context.applicationInfo.uid
    )

    internal fun buildRulesetLines(
        firewallEnabled: Boolean,
        rules: List<FirewallRule>,
        uidResolver: (String) -> Int?,
        ownUid: Int = -1
    ): List<String> {
        if (!firewallEnabled) return emptyList()
        val uids = rules
            .asSequence()
            .filter { it.isEnabled && it.blockLan }
            .mapNotNull { rule ->
                val uid = uidResolver(rule.packageName)
                if (uid == null) {
                    Timber.d("Skipping LAN firewall rule for uninstalled package: ${rule.packageName}")
                }
                uid
            }
            .filter { uid -> uid > 0 && uid != ownUid && uid != 1000 && uid != 1073 }
            .distinct()
            .sorted()
            .toList()

        return uids.map { uid ->
            "AND,((UID,$uid),(OR,((GEOIP,LAN),(IP-CIDR,224.0.0.0/4),(IP-CIDR,255.255.255.255/32)))),REJECT-DROP"
        }
    }
}
