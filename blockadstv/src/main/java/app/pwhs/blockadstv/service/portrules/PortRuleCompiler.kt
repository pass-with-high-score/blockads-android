package app.pwhs.blockadstv.service.portrules

import app.pwhs.blockadstv.data.entities.PortAction
import app.pwhs.blockadstv.data.entities.PortDirection
import app.pwhs.blockadstv.data.entities.PortProtocol
import app.pwhs.blockadstv.data.entities.PortRule

/**
 * Compiles port rules into engine ruleset lines. Blocks are emitted before
 * allows. In strict mode every app in [governedApps] also gets a catch-all deny,
 * so an app with no rules at all is still closed; an app whose allow rule spans
 * the whole range (a trusted app) is exempt.
 */
internal object PortRuleCompiler {

    private const val POLICY_BLOCK = "REJECT-DROP"
    private const val POLICY_ALLOW = "PASS"

    fun compile(
        rules: List<PortRule>,
        uids: Map<String, Int>,
        strict: Boolean,
        governedApps: Map<String, Int> = emptyMap(),
    ): List<String> {
        val active = rules.filter { it.isEnabled && it.portStart in 0..65535 }
        // A global PASS would reopen the port for every app, defeating default-deny.
        val allows = active.filter {
            it.action == PortAction.ALLOW && (!strict || it.packageName.isNotEmpty())
        }
        val trusted = allows
            .filter { it.packageName.isNotEmpty() && it.portStart <= 1 && it.portEnd >= 65535 }
            .map { it.packageName }
            .toSet()
        val deniedUids = if (strict) governedApps.filterKeys { it !in trusted }.values.distinct() else emptyList()

        return buildList {
            active.filter { it.action == PortAction.BLOCK }.forEach { addAll(lines(it, POLICY_BLOCK, uids)) }
            allows.forEach { addAll(lines(it, POLICY_ALLOW, uids)) }
            deniedUids.forEach { uid ->
                add("AND,((UID,$uid),(NETWORK,TCP)),$POLICY_BLOCK")
                add("AND,((UID,$uid),(NETWORK,UDP)),$POLICY_BLOCK")
            }
        }.distinct()
    }

    private fun lines(rule: PortRule, policy: String, uids: Map<String, Int>): List<String> {
        val uid = if (rule.packageName.isEmpty()) null else uids[rule.packageName] ?: return emptyList()
        val selector = if (rule.direction == PortDirection.INBOUND) "SRC-PORT" else "DST-PORT"
        val port = "$selector,${rule.portRange}"
        val uidMatch = uid?.let { "UID,$it" }
        return when (rule.protocol) {
            PortProtocol.ANY -> listOf(
                logicLine(listOfNotNull(uidMatch, port, "NETWORK,TCP"), policy),
                logicLine(listOfNotNull(uidMatch, port, "NETWORK,UDP"), policy)
            )

            PortProtocol.TCP -> listOf(logicLine(listOfNotNull(uidMatch, port, "NETWORK,TCP"), policy))
            PortProtocol.UDP -> listOf(logicLine(listOfNotNull(uidMatch, port, "NETWORK,UDP"), policy))
        }
    }

    private fun logicLine(matches: List<String>, policy: String): String =
        if (matches.size == 1) {
            "${matches.first()},$policy"
        } else {
            "AND,((${matches.joinToString("),(")})),$policy"
        }
}
