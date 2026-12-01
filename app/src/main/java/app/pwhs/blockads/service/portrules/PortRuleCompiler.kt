package app.pwhs.blockads.service.portrules

import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule

/**
 * Turns port rules into engine ruleset lines. Blocks are emitted before
 * allows, and in strict mode every app with an explicit allow list also gets a
 * catch-all deny so unlisted ports stay closed.
 */
internal object PortRuleCompiler {

    private const val POLICY_BLOCK = "REJECT-DROP"
    private const val POLICY_ALLOW = "PASS"

    fun compile(
        rules: List<PortRule>,
        uids: Map<String, Int>,
        strict: Boolean,
    ): List<String> {
        if (rules.isEmpty()) return emptyList()

        val active = rules.filter { it.isEnabled && it.portStart in 0..65535 }
        val blocks = active.filter { it.action == PortAction.BLOCK }
        val allows = active.filter { it.action == PortAction.ALLOW }

        val lines = LinkedHashSet<String>()
        blocks.forEach { rule -> ruleLines(rule, POLICY_BLOCK, uids)?.let(lines::addAll) }
        allows.forEach { rule -> ruleLines(rule, POLICY_ALLOW, uids)?.let(lines::addAll) }

        if (strict) {
            val strictPackages = allows.map { it.packageName }.filter { it.isNotEmpty() }.distinct()
            for (packageName in strictPackages) {
                val uid = uids[packageName] ?: continue
                lines += "AND,((UID,$uid),(NETWORK,TCP)),$POLICY_BLOCK"
                lines += "AND,((UID,$uid),(NETWORK,UDP)),$POLICY_BLOCK"
            }
        }
        return lines.toList()
    }

    private fun ruleLines(rule: PortRule, policy: String, uids: Map<String, Int>): List<String>? {
        val uid = if (rule.packageName.isEmpty()) null else uids[rule.packageName] ?: return null
        val portSelector = if (rule.direction == PortDirection.INBOUND) "SRC-PORT" else "DST-PORT"
        val portMatches = listOf("$portSelector,${rule.portRange}")
        val uidMatches = uid?.let { listOf("UID,$it") } ?: emptyList()

        return when (rule.protocol) {
            PortProtocol.ANY -> listOf(
                logicLine(uidMatches + portMatches + "NETWORK,TCP", policy),
                logicLine(uidMatches + portMatches + "NETWORK,UDP", policy)
            )

            PortProtocol.TCP -> listOf(logicLine(uidMatches + portMatches + "NETWORK,TCP", policy))
            PortProtocol.UDP -> listOf(logicLine(uidMatches + portMatches + "NETWORK,UDP", policy))
        }
    }

    private fun logicLine(matches: List<String>, policy: String): String =
        if (matches.size == 1) {
            "${matches.first()},$policy"
        } else {
            "AND,((${matches.joinToString("),(")})),$policy"
        }
}
