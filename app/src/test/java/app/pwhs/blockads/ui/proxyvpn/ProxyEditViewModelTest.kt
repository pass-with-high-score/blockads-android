package app.pwhs.blockads.ui.proxyvpn

import android.app.Application
import app.cash.turbine.test
import app.pwhs.blockads.R
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.ProxyProtocol
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.proxyvpn.edit.ProxyEditEffect
import app.pwhs.blockads.ui.proxyvpn.edit.ProxyEditIntent
import app.pwhs.blockads.ui.proxyvpn.edit.ProxyEditViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ProxyEditViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var app: Application
    private lateinit var appPrefs: AppPreferences
    private lateinit var vm: ProxyEditViewModel

    @Before
    fun setUp() {
        app = mockk(relaxed = true)
        every { app.getString(R.string.proxy_link_filled) } returns "Filled"
        every { app.getString(R.string.proxy_link_paste_invalid) } returns "Invalid"
        every { app.getString(R.string.proxy_err_username_required) } returns "Username required"
        appPrefs = mockk(relaxed = true)
        vm = ProxyEditViewModel(app, appPrefs)
    }

    @Test
    fun `ImportFromLink with valid VLESS URI fills fields and emits filled message`() = runTest {
        vm.onIntent(ProxyEditIntent.Load(null))
        val uri = "vless://11111111-2222-3333-4444-555555555555@vpn.example.com:443" +
            "?type=tcp&security=reality&pbk=abc123&sid=01ab&sni=example.com&fp=chrome#MyNode"

        vm.effects.test {
            vm.onIntent(ProxyEditIntent.ImportFromLink(uri))
            assertEquals(ProxyEditEffect.ShowMessage("Filled"), awaitItem())
        }

        val state = vm.uiState.value
        assertTrue(state.isNew)
        assertEquals("MyNode", state.name)
        assertEquals(ProxyProtocol.VLESS, state.protocol)
        assertEquals("vpn.example.com", state.server)
        assertEquals("443", state.port)
        assertEquals("11111111-2222-3333-4444-555555555555", state.uuid)
        assertEquals("reality", state.security)
        assertEquals("abc123", state.publicKey)
        assertEquals("01ab", state.shortId)
        assertEquals("example.com", state.sni)
        assertTrue(state.errors.isEmpty())
    }

    @Test
    fun `ImportFromLink with invalid text preserves state and emits invalid message`() = runTest {
        vm.onIntent(ProxyEditIntent.Load(null))
        vm.onIntent(ProxyEditIntent.SetServer("keep.example.com"))

        vm.effects.test {
            vm.onIntent(ProxyEditIntent.ImportFromLink("not-a-proxy-link"))
            assertEquals(ProxyEditEffect.ShowMessage("Invalid"), awaitItem())
        }

        assertEquals("keep.example.com", vm.uiState.value.server)
    }

    @Test
    fun `currentShareLink reflects updated fields without resetting state`() = runTest {
        vm.onIntent(ProxyEditIntent.Load(null))
        vm.onIntent(ProxyEditIntent.SetProtocol(ProxyProtocol.TROJAN))
        vm.onIntent(ProxyEditIntent.SetServer("trojan.example.com"))
        vm.onIntent(ProxyEditIntent.SetPort("8443"))
        vm.onIntent(ProxyEditIntent.SetPassword("secret123"))
        vm.onIntent(ProxyEditIntent.SetName("Edited"))

        val link = vm.currentShareLink()
        assertTrue(link.startsWith("trojan://secret123@trojan.example.com:8443"))
        assertEquals("Edited", vm.uiState.value.name)
        assertEquals("trojan.example.com", vm.uiState.value.server)
    }
}
