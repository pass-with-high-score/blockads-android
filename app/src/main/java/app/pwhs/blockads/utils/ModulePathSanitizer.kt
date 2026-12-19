package app.pwhs.blockads.utils

object ModulePathSanitizer {

    private val GENERIC_GLOBAL_PATHS: Set<String> = setOf(
        "/api",
        "/api/v1",
        "/api/v2",
        "/api/v3",
        "/api/v4",
        "/graphql",
        "/main.js",
        "/app.js",
        "/index.js",
        "/bundle.js",
        "/vendor.js",
        "/common.js",
        "/runtime.js",
        "/polyfills.js",
        "/chunk.js",
        "/script.js",
        "/scripts.js",
        "/main.css",
        "/app.css",
        "/style.css",
        "/styles.css",
        "/index.css",
    )

    fun isSafeGlobalBlockPath(raw: String): Boolean {
        val p = raw.trim()
        if (p.isEmpty() || !p.startsWith("/") || p.endsWith("/")) return false
        if (p.trim('/', '?').length < 6) return false
        if (p.none { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return false
        return p.lowercase() !in GENERIC_GLOBAL_PATHS
    }
}
