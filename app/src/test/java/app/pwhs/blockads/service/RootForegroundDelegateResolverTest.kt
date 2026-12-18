package app.pwhs.blockads.service

import android.content.Context
import android.content.pm.PackageManager
import app.pwhs.blockads.testutil.FakeRootShell
import app.pwhs.blockads.testutil.FakeRootShell.FakeResult
import app.pwhs.blockads.utils.LibsuRootShell
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RootForegroundDelegateResolverTest {

    @After
    fun tearDown() {
        IptablesManager.shell = LibsuRootShell
    }

    @Test
    fun `parseFocusedPackage prefers mFocusedApp even when notification shade has mCurrentFocus`() {
        val lines = listOf(
            "  mCurrentFocus=Window{8cb7328 u0 NotificationShade}",
            "  mFocusedApp=ActivityRecord{115564987 u0 gs.rrh.ac/com.google.firebase.MessagingUnityPlayerActivity t454}",
        )
        assertEquals("gs.rrh.ac", RootForegroundDelegateResolver.parseFocusedPackage(lines))
    }

    @Test
    fun `parseFocusedPackage falls back to mCurrentFocus when mFocusedApp is absent`() {
        val lines = listOf(
            "  mCurrentFocus=Window{1234abcd u0 com.letyshops/com.letyshops.MainActivity}",
        )
        assertEquals("com.letyshops", RootForegroundDelegateResolver.parseFocusedPackage(lines))
    }

    @Test
    fun `parseFocusedPackage returns null on empty or unrecognized output`() {
        assertNull(RootForegroundDelegateResolver.parseFocusedPackage(emptyList()))
        assertNull(RootForegroundDelegateResolver.parseFocusedPackage(listOf("  mCurrentFocus=null", "  mFocusedApp=null")))
    }

    @Test
    fun `ad delegate packages include Play Services, Play Store, WebView, AdServices, and system`() {
        assertTrue("com.google.android.gms" in RootForegroundDelegateResolver.AD_DELEGATE_PACKAGES)
        assertTrue("com.android.vending" in RootForegroundDelegateResolver.AD_DELEGATE_PACKAGES)
        assertTrue("com.google.android.webview" in RootForegroundDelegateResolver.AD_DELEGATE_PACKAGES)
        assertTrue("com.google.android.adservices.api" in RootForegroundDelegateResolver.AD_DELEGATE_PACKAGES)
        assertTrue("android" in RootForegroundDelegateResolver.AD_DELEGATE_PACKAGES)
    }

    @Test
    fun `checkDelegateBypass allows GMS and netd uid 0 only while whitelisted app is focused and caches dumpsys`() {
        val pm = mockk<PackageManager>()
        every { pm.getPackagesForUid(10150) } returns arrayOf("com.google.android.gsf", "com.google.android.gms")
        every { pm.getPackagesForUid(10300) } returns arrayOf("com.other.app")
        val ctx = mockk<Context>()
        every { ctx.packageManager } returns pm

        var now = 10_000L
        var focusedPkg = "com.whitelisted.game"
        val shell = FakeRootShell(respond = {
            FakeResult(out = listOf("  mFocusedApp=ActivityRecord{1 u0 $focusedPkg/.MainActivity t1}"))
        })
        IptablesManager.shell = shell

        val resolver = RootForegroundDelegateResolver(ctx, clockMs = { now })
        resolver.updateWhitelistedPackages(setOf("com.whitelisted.game"))

        // Non-delegate app is never bypassed and does not invoke dumpsys.
        assertEquals("", resolver.checkDelegateBypass(10300L))
        assertEquals(0, shell.commands.size)

        // GMS shared UID (10150) and netd UID 0 are bypassed while whitelisted game is focused.
        assertEquals("com.whitelisted.game", resolver.checkDelegateBypass(10150L))
        assertEquals("com.whitelisted.game", resolver.checkDelegateBypass(0L))
        // Cached within FOREGROUND_CACHE_TTL_MS: dumpsys ran only once.
        assertEquals(1, shell.commands.size)

        // After TTL expires and user switches to a non-whitelisted app -> denied.
        now += RootForegroundDelegateResolver.FOREGROUND_CACHE_TTL_MS + 100L
        focusedPkg = "com.chrome.browser"
        assertEquals("", resolver.checkDelegateBypass(10150L))
        assertEquals(2, shell.commands.size)
    }

    @Test
    fun `clearCache does not block on in-flight dumpsys and invalidates stale result`() {
        val pm = mockk<PackageManager>()
        val ctx = mockk<Context>()
        every { ctx.packageManager } returns pm

        val shellEntered = CountDownLatch(1)
        val allowShellReturn = CountDownLatch(1)
        val clearFinished = CountDownLatch(1)
        var calls = 0

        val shell = FakeRootShell(respond = {
            calls++
            if (calls == 1) {
                shellEntered.countDown()
                allowShellReturn.await(5, TimeUnit.SECONDS)
                FakeResult(out = listOf("  mFocusedApp=ActivityRecord{1 u0 com.whitelisted.game/.MainActivity t1}"))
            } else {
                FakeResult(out = listOf("  mFocusedApp=ActivityRecord{1 u0 com.other.app/.MainActivity t1}"))
            }
        })
        IptablesManager.shell = shell

        val now = 20_000L
        val resolver = RootForegroundDelegateResolver(ctx, clockMs = { now })
        resolver.updateWhitelistedPackages(setOf("com.whitelisted.game"))

        val worker = Thread {
            resolver.checkDelegateBypass(0L)
        }
        worker.start()
        assertTrue(shellEntered.await(5, TimeUnit.SECONDS))

        // clearCache() must return immediately even while dumpsys is blocked in shell.exec().
        val clearer = Thread {
            resolver.clearCache()
            clearFinished.countDown()
        }
        clearer.start()
        assertTrue("clearCache blocked on in-flight dumpsys", clearFinished.await(1, TimeUnit.SECONDS))

        allowShellReturn.countDown()
        worker.join(5_000)

        // Because clearCache() bumped cacheGeneration, the stale result was NOT cached;
        // the next call queries dumpsys fresh and sees com.other.app.
        assertEquals("", resolver.checkDelegateBypass(0L))
        assertEquals(2, calls)
    }
}
