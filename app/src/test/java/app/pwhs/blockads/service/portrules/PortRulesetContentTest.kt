package app.pwhs.blockads.service.portrules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortRulesetContentTest {

    private val profile = "[filter_local]\nDOMAIN-SUFFIX,example.com,DIRECT\nFINAL,DIRECT"

    @Test
    fun `port rules are emitted as their own filter_local block`() {
        val doc = PortRulesetContent.compose(profile, listOf("AND,((UID,10500),(NETWORK,TCP)),REJECT-DROP"))

        assertTrue(doc.startsWith("[filter_local]\nAND,((UID,10500),(NETWORK,TCP)),REJECT-DROP"))
        assertTrue(doc.contains("DOMAIN-SUFFIX,example.com,DIRECT"))
    }

    @Test
    fun `recomposing with fewer rules keeps no stale rule`() {
        val first = PortRulesetContent.compose(
            profile,
            listOf(
                "AND,((UID,10500),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP",
                "AND,((UID,10500),(DST-PORT,443),(NETWORK,TCP)),PASS"
            )
        )
        val second = PortRulesetContent.compose(
            profile,
            listOf("AND,((UID,10500),(DST-PORT,443),(NETWORK,TCP)),PASS")
        )

        assertTrue(first.contains("DST-PORT,22"))
        assertFalse(second.contains("DST-PORT,22"))
        assertTrue(second.contains("DST-PORT,443"))
        assertEquals(1, second.lines().count { it.startsWith("AND,") })
    }

    @Test
    fun `no port rules leaves the base document untouched`() {
        assertEquals(profile, PortRulesetContent.compose(profile, emptyList()))
        assertEquals("", PortRulesetContent.compose("", emptyList()))
    }
}
