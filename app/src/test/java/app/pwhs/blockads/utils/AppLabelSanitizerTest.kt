package app.pwhs.blockads.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLabelSanitizerTest {

    @Test
    fun sanitizeAppLabel_stripsLeadingUnicodeSpacesAndFormatChars() {
        val dirty = "\u200E\u00A0\u3000\u2003\uFEFF  Android Developer Verifier \u200B"
        assertEquals("Android Developer Verifier", sanitizeAppLabel(dirty, "com.google.android.verifier"))
    }

    @Test
    fun sanitizeAppLabel_collapsesInternalWhitespaceAndNewlines() {
        assertEquals("My Cool App", sanitizeAppLabel("My\t\n  Cool\u00A0App", "com.example"))
    }

    @Test
    fun sanitizeAppLabel_usesFallbackWhenBlankOrOnlyInvisibleChars() {
        assertEquals("com.example", sanitizeAppLabel("\u00A0\u200B\uFEFF  ", "com.example"))
        assertEquals("com.example", sanitizeAppLabel(null, "com.example"))
    }
}
