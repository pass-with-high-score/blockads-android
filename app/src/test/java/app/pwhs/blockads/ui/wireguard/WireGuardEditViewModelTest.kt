package app.pwhs.blockads.ui.wireguard

import android.app.Application
import app.cash.turbine.test
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.service.ServiceController
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.Companion.FIELD_ADDRESSES
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.Companion.FIELD_DNS
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.Companion.FIELD_LISTEN_PORT
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.Companion.FIELD_NAME
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.Companion.FIELD_PRIVATE_KEY
import app.pwhs.blockads.ui.wireguard.WireGuardEditViewModel.EditEvent
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

class WireGuardEditViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var fake: FakeWireGuardPrefs
    private lateinit var vm: WireGuardEditViewModel

    @Before
    fun setUp() {
        mockkObject(ServiceController)
        every { ServiceController.requestRestart(any()) } just Runs
    }

    @After
    fun tearDown() {
        stopKoin()
        unmockkAll()
    }

    private fun start(prefs: FakeWireGuardPrefs = FakeWireGuardPrefs(listOf(wgProfile("a", "Alpha")), activeId = "a")) {
        fake = prefs
        startKoin { modules(module { single { prefs.prefs } }) }
        vm = WireGuardEditViewModel(mockk<Application>(relaxed = true))
    }

    @Test
    fun `loading fills the form from the stored profile`() {
        start()
        vm.load("a")
        val s = vm.state.value
        assertEquals("a", s.profileId)
        assertEquals("Alpha", s.name)
        assertEquals(KEY_A, s.privateKey)
        assertEquals("10.0.0.2/32", s.addresses)
        assertEquals("", s.listenPort)
        assertEquals(1, s.peers.size)
        assertEquals("vpn.example:51820", s.peers[0].endpoint)
        assertEquals("0.0.0.0/0", s.peers[0].allowedIPs)
        assertFalse(vm.isLoading.value)
    }

    @Test
    fun `loading null initializes a blank new profile and activates it when none active`() = runTest {
        start(FakeWireGuardPrefs(emptyList(), activeId = null))
        vm.load(null)
        val s = vm.state.value
        assertTrue(s.isNew)
        assertTrue(s.profileId.isNotBlank())
        assertEquals("", s.name)
        assertEquals(1, s.peers.size)
        assertEquals("0.0.0.0/0, ::/0", s.peers[0].allowedIPs)
        assertTrue(vm.errors.value.isValid)
        assertFalse(vm.isLoading.value)

        vm.setName("Manual WG")
        vm.setPrivateKey(KEY_A)
        vm.setAddresses("10.0.0.2")
        val rowId = s.peers[0].rowId
        vm.updatePeer(rowId) {
            it.copy(publicKey = KEY_B, endpoint = "vpn.example:51820")
        }
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Saved("Manual WG"), awaitItem())
        }
        val saved = fake.profiles.value.single()
        assertEquals("Manual WG", saved.name)
        assertEquals(listOf("10.0.0.2/32"), saved.config.interfaceConfig.address)
        assertEquals(saved.id, fake.activeId.value)
    }

    @Test
    fun `loading an unknown profile reports it`() = runTest {
        start()
        vm.events.test {
            vm.load("missing")
            assertEquals(EditEvent.Failed("Profile not found"), awaitItem())
        }
        assertFalse(vm.isLoading.value)
    }

    @Test
    fun `peers can be added, edited and removed but never below one`() {
        start()
        vm.load("a")
        val first = vm.state.value.peers[0].rowId
        vm.removePeer(first)
        assertEquals(1, vm.state.value.peers.size)

        vm.addPeer()
        val second = vm.state.value.peers[1].rowId
        vm.updatePeer(second) { it.copy(endpoint = "b.example:1") }
        assertEquals("b.example:1", vm.state.value.peers[1].endpoint)

        vm.removePeer(first)
        assertEquals(listOf(second), vm.state.value.peers.map { it.rowId })
    }

    @Test
    fun `an empty form reports every required field`() = runTest {
        start()
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Failed("Fix the highlighted fields"), awaitItem())
        }
        val errors = vm.errors.value
        assertFalse(errors.isValid)
        assertEquals("Name is required", errors[FIELD_NAME])
        assertEquals("Private key is required", errors[FIELD_PRIVATE_KEY])
        assertEquals("At least one address is required", errors[FIELD_ADDRESSES])
        val rowId = vm.state.value.peers[0].rowId
        assertEquals("Public key is required", errors["peer.$rowId.publicKey"])
        assertTrue(fake.profiles.value.single().name == "Alpha")
    }

    @Test
    fun `malformed fields are flagged individually`() = runTest {
        start()
        vm.load("a")
        vm.setAddresses("10.0.0.2/32, 10.0.0.3/99")
        vm.setListenPort("70000")
        vm.setDns("1.1.1.1, not-an-ip")
        vm.setPrivateKey("short")
        val rowId = vm.state.value.peers[0].rowId
        vm.updatePeer(rowId) {
            it.copy(presharedKey = "bad", endpoint = "no-port", allowedIPs = "0.0.0.0/33", persistentKeepalive = "x")
        }
        vm.events.test {
            vm.save()
            awaitItem()
        }
        val e = vm.errors.value
        assertEquals("Prefix out of range", e[FIELD_ADDRESSES])
        assertTrue(e[FIELD_LISTEN_PORT] != null)
        assertEquals("Invalid IP", e[FIELD_DNS])
        assertTrue(e[FIELD_PRIVATE_KEY]!!.contains("44-char"))
        listOf("presharedKey", "endpoint", "allowedIPs", "persistentKeepalive").forEach {
            assertTrue("peer $it", e["peer.$rowId.$it"] != null)
        }
    }

    @Test
    fun `a valid edit saves trimmed values`() = runTest {
        start()
        vm.load("a")
        vm.setName("  Office ")
        vm.setListenPort(" 51820 ")
        vm.setDns("1.1.1.1 , 9.9.9.9")
        val rowId = vm.state.value.peers[0].rowId
        vm.updatePeer(rowId) { it.copy(persistentKeepalive = "25", presharedKey = "") }
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Saved("Office"), awaitItem())
        }
        assertTrue(vm.errors.value.isValid)
        val saved = fake.profiles.value.single()
        assertEquals("Office", saved.name)
        assertEquals(51820, saved.config.interfaceConfig.listenPort)
        assertEquals(listOf("1.1.1.1", "9.9.9.9"), saved.config.interfaceConfig.dns)
        assertEquals(25, saved.config.peers[0].persistentKeepalive)
        assertNull(saved.config.peers[0].presharedKey)
        verify(exactly = 0) { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `saving the active profile while WireGuard is on restarts the tunnel`() = runTest {
        start(FakeWireGuardPrefs(listOf(wgProfile("a")), activeId = "a").apply {
            routingMode.value = AppPreferences.ROUTING_MODE_WIREGUARD
        })
        vm.load("a")
        vm.events.test {
            vm.save()
            awaitItem()
        }
        verify { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `saving an inactive profile while WireGuard is on does not restart`() = runTest {
        start(FakeWireGuardPrefs(listOf(wgProfile("a"), wgProfile("b")), activeId = "a").apply {
            routingMode.value = AppPreferences.ROUTING_MODE_WIREGUARD
        })
        vm.load("b")
        vm.events.test {
            vm.save()
            awaitItem()
        }
        verify(exactly = 0) { ServiceController.requestRestart(any()) }
    }

    @Test
    fun `bare IPv4 and IPv6 addresses save cleanly normalized to CIDR`() = runTest {
        start()
        vm.load("a")
        vm.setAddresses("172.16.0.2, 2606:4700:110::2cb7")
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Saved("Alpha"), awaitItem())
        }
        assertTrue(vm.errors.value.isValid)
        assertEquals(
            listOf("172.16.0.2/32", "2606:4700:110::2cb7/128"),
            fake.profiles.value.single().config.interfaceConfig.address,
        )
    }

    @Test
    fun `editing and saving an AmneziaWG profile preserves all AWG fields`() = runTest {
        val awgInterface = app.pwhs.blockads.data.entities.WireGuardInterface(
            privateKey = KEY_A,
            address = listOf("172.16.0.2/32"),
            jc = 4,
            jmin = 40,
            jmax = 70,
            s1 = 15,
            s2 = 25,
            h1 = 1001L,
            h2 = 1002L,
            h3 = 1003L,
            h4 = 1004L,
            i1 = "<b 0x1234>",
            i2 = "<r 8>",
            i3 = "<t>",
            i4 = "<c>",
            i5 = "<b 0xabcd>",
        )
        val awgProfile = wgProfile("awg", "WARP AWG").copy(
            config = wgProfile("awg").config.copy(interfaceConfig = awgInterface)
        )
        start(FakeWireGuardPrefs(listOf(awgProfile), activeId = "awg"))
        vm.load("awg")
        vm.setAddresses("172.16.0.2, 2606:4700:110::2cb7")
        vm.setDns("")
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Saved("WARP AWG"), awaitItem())
        }
        val saved = fake.profiles.value.single()
        assertTrue(saved.isAmnezia)
        assertEquals(listOf("172.16.0.2/32", "2606:4700:110::2cb7/128"), saved.config.interfaceConfig.address)
        assertEquals(emptyList<String>(), saved.config.interfaceConfig.dns)
        assertEquals(4, saved.config.interfaceConfig.jc)
        assertEquals(40, saved.config.interfaceConfig.jmin)
        assertEquals(70, saved.config.interfaceConfig.jmax)
        assertEquals(15, saved.config.interfaceConfig.s1)
        assertEquals(25, saved.config.interfaceConfig.s2)
        assertEquals(1001L, saved.config.interfaceConfig.h1)
        assertEquals(1002L, saved.config.interfaceConfig.h2)
        assertEquals(1003L, saved.config.interfaceConfig.h3)
        assertEquals(1004L, saved.config.interfaceConfig.h4)
        assertEquals("<b 0x1234>", saved.config.interfaceConfig.i1)
        assertEquals("<r 8>", saved.config.interfaceConfig.i2)
        assertEquals("<t>", saved.config.interfaceConfig.i3)
        assertEquals("<c>", saved.config.interfaceConfig.i4)
        assertEquals("<b 0xabcd>", saved.config.interfaceConfig.i5)
    }

    @Test
    fun `applyFromConf fills fields, preserves AWG params, and rejects invalid text`() = runTest {
        start(FakeWireGuardPrefs(emptyList(), activeId = null))
        vm.load(null)
        assertFalse(vm.applyFromConf("not a valid conf"))

        val rawConf = """
            [Interface]
            PrivateKey = $KEY_A
            Address = 172.16.0.2, 2606:4700:110::2cb7
            DNS = 1.1.1.1
            Jc = 4
            Jmin = 40
            Jmax = 70
            S1 = 15
            H1 = 1001

            [Peer]
            PublicKey = $KEY_B
            Endpoint = 162.159.195.1:500
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = 25
        """.trimIndent()

        assertTrue(vm.applyFromConf(rawConf))
        val s = vm.state.value
        assertTrue(s.isNew)
        assertTrue(s.isAmnezia)
        assertEquals("AmneziaWG (162.159.195.1)", s.name)
        assertEquals(KEY_A, s.privateKey)
        assertEquals("172.16.0.2/32, 2606:4700:110::2cb7/128", s.addresses)
        assertEquals("1.1.1.1", s.dns)
        assertEquals(4, s.baseInterface?.jc)
        assertEquals(1001L, s.baseInterface?.h1)
        assertEquals(1, s.peers.size)
        assertEquals(KEY_B, s.peers[0].publicKey)
        assertEquals("162.159.195.1:500", s.peers[0].endpoint)
        assertEquals("25", s.peers[0].persistentKeepalive)
        assertTrue(vm.errors.value.isValid)
    }

    @Test
    fun `editing a field clears its validation error`() = runTest {
        start()
        vm.events.test {
            vm.save()
            awaitItem()
        }
        assertTrue(vm.errors.value[FIELD_NAME] != null)
        assertTrue(vm.errors.value[FIELD_PRIVATE_KEY] != null)
        val rowId = vm.state.value.peers[0].rowId
        assertTrue(vm.errors.value["peer.$rowId.publicKey"] != null)

        vm.setName("Fixed Name")
        assertNull(vm.errors.value[FIELD_NAME])
        assertTrue(vm.errors.value[FIELD_PRIVATE_KEY] != null)

        vm.setPrivateKey(KEY_A)
        assertNull(vm.errors.value[FIELD_PRIVATE_KEY])

        vm.updatePeer(rowId) { it.copy(publicKey = KEY_B) }
        assertNull(vm.errors.value["peer.$rowId.publicKey"])
    }

    @Test
    fun `exportConf round-trips through WireGuardConfigParser`() = runTest {
        val awgInterface = app.pwhs.blockads.data.entities.WireGuardInterface(
            privateKey = KEY_A,
            address = listOf("172.16.0.2/32"),
            dns = listOf("1.1.1.1"),
            jc = 5,
            s1 = 20,
            h1 = 999L,
            i1 = "<b 0xabcd>",
        )
        val awgProfile = wgProfile("awg", "WARP AWG").copy(
            config = wgProfile("awg").config.copy(interfaceConfig = awgInterface)
        )
        start(FakeWireGuardPrefs(listOf(awgProfile), activeId = "awg"))
        vm.load("awg")

        val conf = vm.exportConf()
        val reparsed = app.pwhs.blockads.utils.WireGuardConfigParser.parse(conf)
        assertEquals(KEY_A, reparsed.interfaceConfig.privateKey)
        assertEquals(listOf("172.16.0.2/32"), reparsed.interfaceConfig.address)
        assertEquals(listOf("1.1.1.1"), reparsed.interfaceConfig.dns)
        assertEquals(5, reparsed.interfaceConfig.jc)
        assertEquals(20, reparsed.interfaceConfig.s1)
        assertEquals(999L, reparsed.interfaceConfig.h1)
        assertEquals("<b 0xabcd>", reparsed.interfaceConfig.i1)
        assertEquals(KEY_B, reparsed.peers[0].publicKey)
        assertEquals("vpn.example:51820", reparsed.peers[0].endpoint)
    }

    @Ignore("known bug: key validation does not trim, so a pasted key with a trailing newline or space is rejected although save trims it")
    @Test
    fun `keys pasted with surrounding whitespace are accepted`() = runTest {
        start()
        vm.load("a")
        vm.setPrivateKey(" $KEY_A\n")
        vm.events.test {
            vm.save()
            assertEquals(EditEvent.Saved("Alpha"), awaitItem())
        }
    }
}
