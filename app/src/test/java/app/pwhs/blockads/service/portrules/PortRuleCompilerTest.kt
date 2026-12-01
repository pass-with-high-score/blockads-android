package app.pwhs.blockads.service.portrules

import app.pwhs.blockads.data.entities.PortAction
import app.pwhs.blockads.data.entities.PortDirection
import app.pwhs.blockads.data.entities.PortProtocol
import app.pwhs.blockads.data.entities.PortRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortRuleCompilerTest {

    private val uids = mapOf("com.example.app" to 10123)

    @Test
    fun `app scoped block emits uid, port and network matches`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(
                    packageName = "com.example.app",
                    direction = PortDirection.OUTBOUND,
                    protocol = PortProtocol.ANY,
                    portStart = 22,
                    portEnd = 22,
                    action = PortAction.BLOCK
                )
            ),
            uids,
            strict = false
        )

        assertEquals(
            listOf(
                "AND,((UID,10123),(DST-PORT,22),(NETWORK,TCP)),REJECT-DROP",
                "AND,((UID,10123),(DST-PORT,22),(NETWORK,UDP)),REJECT-DROP"
            ),
            lines
        )
    }

    @Test
    fun `protocol and range are honoured`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(
                    packageName = "",
                    direction = PortDirection.OUTBOUND,
                    protocol = PortProtocol.TCP,
                    portStart = 137,
                    portEnd = 139,
                    action = PortAction.BLOCK
                )
            ),
            uids,
            strict = false
        )

        assertEquals(listOf("AND,((DST-PORT,137-139),(NETWORK,TCP)),REJECT-DROP"), lines)
    }

    @Test
    fun `inbound rules match the local source port`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(
                    packageName = "",
                    direction = PortDirection.INBOUND,
                    protocol = PortProtocol.TCP,
                    portStart = 445,
                    action = PortAction.BLOCK
                )
            ),
            uids,
            strict = false
        )

        assertEquals(listOf("AND,((SRC-PORT,445),(NETWORK,TCP)),REJECT-DROP"), lines)
    }

    @Test
    fun `strict mode closes every other port for apps with allow rules`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(
                    packageName = "com.example.app",
                    direction = PortDirection.OUTBOUND,
                    protocol = PortProtocol.TCP,
                    portStart = 443,
                    action = PortAction.ALLOW
                )
            ),
            uids,
            strict = true
        )

        assertEquals(3, lines.size)
        assertEquals("AND,((UID,10123),(DST-PORT,443),(NETWORK,TCP)),PASS", lines[0])
        assertTrue(lines.contains("AND,((UID,10123),(NETWORK,TCP)),REJECT-DROP"))
        assertTrue(lines.contains("AND,((UID,10123),(NETWORK,UDP)),REJECT-DROP"))
    }

    @Test
    fun `rules for apps without a resolved uid are dropped`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(
                    packageName = "com.example.missing",
                    portStart = 25,
                    action = PortAction.BLOCK
                )
            ),
            uids,
            strict = false
        )

        assertTrue(lines.isEmpty())
    }

    @Test
    fun `disabled rules are ignored`() {
        val lines = PortRuleCompiler.compile(
            listOf(
                PortRule(portStart = 25, action = PortAction.BLOCK, isEnabled = false)
            ),
            uids,
            strict = false
        )

        assertTrue(lines.isEmpty())
    }
}
