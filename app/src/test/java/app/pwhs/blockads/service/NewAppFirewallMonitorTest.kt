package app.pwhs.blockads.service

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.pwhs.blockads.data.dao.FirewallRuleDao
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.data.entities.FirewallRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NewAppFirewallMonitorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val firewallEnabled = MutableStateFlow(true)
    private val blockNewApps = MutableStateFlow(true)
    private val appPrefs: AppPreferences = mockk(relaxed = true) {
        every { firewallEnabled } returns this@NewAppFirewallMonitorTest.firewallEnabled
        every { firewallBlockNewApps } returns this@NewAppFirewallMonitorTest.blockNewApps
    }
    private val dao: FirewallRuleDao = mockk(relaxed = true)
    private var restartCount = 0

    @Before
    fun setUp() {
        restartCount = 0
        coEvery { dao.getByPackageName(any()) } returns null
    }

    private fun installPackage(packageName: String, hasInternet: Boolean) {
        val pkgInfo = PackageInfo().apply {
            this.packageName = packageName
            requestedPermissions = if (hasInternet) arrayOf(Manifest.permission.INTERNET) else emptyArray()
        }
        shadowOf(app.packageManager).installPackage(pkgInfo)
    }

    private fun createMonitor(scope: TestScope): NewAppFirewallMonitor =
        NewAppFirewallMonitor(
            context = app,
            appPrefs = appPrefs,
            firewallRuleDao = dao,
            scope = scope,
            onRuleApplied = { restartCount++ }
        )

    @Test
    fun `blocks newly installed app with internet permission when enabled`() = runTest {
        installPackage("com.new.app", hasInternet = true)
        val monitor = createMonitor(this)

        assertTrue(monitor.handleNewPackage("com.new.app"))
        coVerify {
            dao.insert(
                FirewallRule(
                    packageName = "com.new.app",
                    blockWifi = true,
                    blockMobileData = true,
                    isEnabled = true
                )
            )
        }
        assertEquals(1, restartCount)
    }

    @Test
    fun `does not block when block new apps option is disabled`() = runTest {
        blockNewApps.value = false
        installPackage("com.new.app", hasInternet = true)
        val monitor = createMonitor(this)

        assertFalse(monitor.handleNewPackage("com.new.app"))
        coVerify(exactly = 0) { dao.insert(any()) }
        assertEquals(0, restartCount)
    }

    @Test
    fun `does not block when firewall master switch is disabled`() = runTest {
        firewallEnabled.value = false
        installPackage("com.new.app", hasInternet = true)
        val monitor = createMonitor(this)

        assertFalse(monitor.handleNewPackage("com.new.app"))
        coVerify(exactly = 0) { dao.insert(any()) }
        assertEquals(0, restartCount)
    }

    @Test
    fun `skips apps without internet permission`() = runTest {
        installPackage("com.offline.theme", hasInternet = false)
        val monitor = createMonitor(this)

        assertFalse(monitor.handleNewPackage("com.offline.theme"))
        coVerify(exactly = 0) { dao.insert(any()) }
        assertEquals(0, restartCount)
    }

    @Test
    fun `does not overwrite existing rule`() = runTest {
        installPackage("com.existing.app", hasInternet = true)
        coEvery { dao.getByPackageName("com.existing.app") } returns FirewallRule(
            packageName = "com.existing.app",
            isEnabled = false
        )
        val monitor = createMonitor(this)

        assertFalse(monitor.handleNewPackage("com.existing.app"))
        coVerify(exactly = 0) { dao.insert(any()) }
        assertEquals(0, restartCount)
    }

    @Test
    fun `never blocks self`() = runTest {
        installPackage(app.packageName, hasInternet = true)
        val monitor = createMonitor(this)

        assertFalse(monitor.handleNewPackage(app.packageName))
        coVerify(exactly = 0) { dao.insert(any()) }
    }

    @Test
    fun `broadcast ignores app updates with EXTRA_REPLACING`() = runTest(StandardTestDispatcher()) {
        installPackage("com.updated.app", hasInternet = true)
        val monitor = createMonitor(this)
        monitor.start()
        try {
            val updateIntent = Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:com.updated.app")).apply {
                putExtra(Intent.EXTRA_REPLACING, true)
            }
            app.sendBroadcast(updateIntent)
            shadowOf(app.mainLooper).idle()
            advanceUntilIdle()

            coVerify(exactly = 0) { dao.insert(any()) }
            assertEquals(0, restartCount)
        } finally {
            monitor.stop()
        }
    }

    @Test
    fun `broadcast blocks fresh install`() = runTest(StandardTestDispatcher()) {
        installPackage("com.fresh.app", hasInternet = true)
        val monitor = createMonitor(this)
        monitor.start()
        try {
            val installIntent = Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:com.fresh.app"))
            app.sendBroadcast(installIntent)
            shadowOf(app.mainLooper).idle()
            advanceUntilIdle()

            coVerify(exactly = 1) {
                dao.insert(FirewallRule(packageName = "com.fresh.app", isEnabled = true))
            }
            assertEquals(1, restartCount)
        } finally {
            monitor.stop()
        }
    }
}
