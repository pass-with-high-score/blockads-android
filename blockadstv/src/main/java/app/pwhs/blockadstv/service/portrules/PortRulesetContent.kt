package app.pwhs.blockadstv.service.portrules

/**
 * Builds the single ruleset document handed to the engine. Port rules live in
 * their own `[filter_local]` block placed before the profile config, so every
 * apply replaces them wholesale: a removed rule cannot survive in the matcher.
 */
internal object PortRulesetContent {

    fun compose(base: String, portRules: List<String>): String {
        if (portRules.isEmpty()) return base
        return buildString {
            appendLine("[filter_local]")
            portRules.forEach { appendLine(it) }
            if (base.isNotBlank()) {
                appendLine()
                appendLine(base.trimEnd())
            }
        }
    }
}
