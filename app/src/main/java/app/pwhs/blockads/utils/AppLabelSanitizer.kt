package app.pwhs.blockads.utils

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * Strips invisible format/control characters (BOM, ZWSP, bidi markers) and
 * leading/trailing Unicode spaces (NBSP, ideographic/em spaces), collapsing
 * internal whitespace runs into a single ASCII space so labels align and sort cleanly.
 */
fun sanitizeAppLabel(raw: CharSequence?, fallback: String = ""): String {
    if (raw.isNullOrEmpty()) return fallback
    val sb = StringBuilder(raw.length)
    var pendingSpace = false
    for (ch in raw) {
        val isBlankChar = ch.isWhitespace() || Character.isSpaceChar(ch)
        val isInvisible = ch.category == CharCategory.FORMAT || ch.category == CharCategory.CONTROL
        when {
            isInvisible -> Unit
            isBlankChar -> if (sb.isNotEmpty()) pendingSpace = true
            else -> {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.append(ch)
            }
        }
    }
    return sb.toString().ifEmpty { fallback }
}

fun ApplicationInfo.safeLabel(pm: PackageManager): String =
    sanitizeAppLabel(loadLabel(pm), fallback = packageName)
