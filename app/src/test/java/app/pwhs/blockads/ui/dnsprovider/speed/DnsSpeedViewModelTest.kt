package app.pwhs.blockads.ui.dnsprovider.speed

import app.pwhs.blockads.data.entities.DnsProviders
import app.pwhs.blockads.ui.MainDispatcherRule
import app.pwhs.blockads.ui.dnsprovider.DnsProviderUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DnsSpeedViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val targets = DnsProviderUiState().speedTargets().take(5)

    @Test
    fun `limits concurrent lookups and ranks valid results ahead of failures`() = runTest {
        var active = 0
        var peak = 0
        val vm = DnsSpeedViewModel { target ->
            active++
            peak = maxOf(peak, active)
            delay(50)
            active--
            when (target) {
                targets[0] -> -2L
                targets[1] -> error("native error")
                targets[2] -> 15L
                targets[3] -> -3L
                else -> 30L
            }
        }
        vm.onIntent(DnsSpeedIntent.Start(targets))
        assertTrue(vm.state.value.running)
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(4, peak)
        assertFalse(state.running)
        assertEquals(5, state.results.size)
        assertEquals(DnsSpeedResult.Timeout, state.results[targets[0]])
        assertEquals(DnsSpeedResult.Failed, state.results[targets[1]])
        assertEquals(DnsSpeedResult.Refused, state.results[targets[3]])
        assertEquals(setOf(targets[2]), state.fastest(targets))
    }

    @Test
    fun `system default is measured but cannot win even when quickest`() = runTest {
        val all = DnsProviderUiState().speedTargets()
        val system = all.single { it.id == DnsProviders.SYSTEM.id }
        val winner = all.single { it.id == DnsProviders.QUAD9.id }
        val vm = DnsSpeedViewModel { target ->
            when (target) {
                system -> 1L
                winner -> 12L
                else -> 30L
            }
        }
        vm.onIntent(DnsSpeedIntent.Start(all))
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(all.toSet(), state.results.keys)
        assertEquals(DnsSpeedResult.Success(1), state.results[system])
        assertEquals(setOf(winner), state.fastest(all))
    }

    @Test
    fun `fastest marks ties only after comparison and ignores removed targets`() {
        val targets = this.targets.filterNot { it.id == DnsProviders.SYSTEM.id }
        val state = DnsSpeedUiState(results = mapOf(
            targets[0] to DnsSpeedResult.Success(17),
            targets[1] to DnsSpeedResult.Success(17),
            targets[2] to DnsSpeedResult.Timeout,
            targets[3] to DnsSpeedResult.Success(8),
        ))
        assertEquals(targets.take(2).toSet(), state.fastest(targets.take(3)))
        assertTrue(state.copy(pending = setOf(targets.last())).fastest(targets).isEmpty())
        assertEquals(setOf(targets.first()), state.fastest(targets.take(1)))
        assertTrue(state.fastest(listOf(targets[2])).isEmpty())
    }

    @Test
    fun `completed test marks the only eligible success even when system default is faster`() = runTest {
        val winner = DnsProviders.QUAD9.asTarget()
        val all = DnsProviderUiState().speedTargets()
        val vm = DnsSpeedViewModel { target ->
            when (target.id) {
                DnsProviders.SYSTEM.id -> 1L
                winner.id -> 20L
                else -> -2L
            }
        }
        vm.onIntent(DnsSpeedIntent.Start(all))
        advanceUntilIdle()
        assertEquals(setOf(winner), vm.state.value.fastest(all))
        assertTrue(vm.state.value.fastest(all - winner).isEmpty())
    }

    @Test
    fun `faster custom and filtered out servers do not hide the visible winner`() {
        val all = DnsProviderUiState(isCustomDns = true).speedTargets()
        val visible = listOf(DnsProviders.CLOUDFLARE_FAMILY, DnsProviders.OPENDNS_FAMILY)
        val winner = DnsProviders.OPENDNS_FAMILY.asTarget()
        val state = DnsSpeedUiState(results = all.associateWith {
            DnsSpeedResult.Success(when (it) {
                all.first() -> 1L
                DnsProviders.GOOGLE.asTarget() -> 5L
                winner -> 12L
                else -> 30L
            })
        })
        assertEquals(setOf(all.first()), state.fastest(all))
        assertEquals(setOf(DnsProviders.GOOGLE.asTarget()), state.fastestBuiltIn(DnsProviders.ALL_PROVIDERS))
        assertEquals(setOf(winner), state.fastestBuiltIn(visible))
    }

    @Test
    fun `cancel after two successes does not rank a partial batch`() = runTest {
        val batch = targets.filterNot { it.id == DnsProviders.SYSTEM.id }.take(3)
        val vm = DnsSpeedViewModel { target ->
            if (target == batch.last()) delay(100)
            20L
        }
        vm.onIntent(DnsSpeedIntent.Start(batch))
        runCurrent()
        assertEquals(2, vm.state.value.results.size)
        assertTrue(vm.state.value.running)
        vm.onIntent(DnsSpeedIntent.Cancel)
        advanceUntilIdle()
        assertTrue(vm.state.value.fastest(batch).isEmpty())
        assertEquals(DnsSpeedUiState(), vm.state.value)
    }

    @Test
    fun `cancel preserves completed results and restores them after a single retry`() = runTest {
        val vm = DnsSpeedViewModel {
            delay(100)
            20L
        }
        vm.onIntent(DnsSpeedIntent.Start(targets))
        advanceUntilIdle()
        val completed = vm.state.value
        vm.onIntent(DnsSpeedIntent.Cancel)
        assertEquals(completed, vm.state.value)

        vm.onIntent(DnsSpeedIntent.Start(targets.takeLast(1)))
        assertTrue(vm.state.value.running)
        vm.onIntent(DnsSpeedIntent.Cancel)
        advanceUntilIdle()
        assertEquals(completed, vm.state.value)
    }

    @Test
    fun `cancel stops queued work and rerun keeps only new results`() = runTest {
        val calls = mutableListOf<DnsSpeedTarget>()
        val vm = DnsSpeedViewModel { target ->
            calls.add(target)
            delay(100)
            22L
        }
        vm.onIntent(DnsSpeedIntent.Start(targets))
        vm.onIntent(DnsSpeedIntent.Start(targets))
        vm.onIntent(DnsSpeedIntent.Cancel)
        assertFalse(vm.state.value.running)
        assertEquals(4, calls.size)
        vm.onIntent(DnsSpeedIntent.Start(targets.takeLast(1)))
        advanceUntilIdle()
        assertEquals(mapOf(targets.last() to DnsSpeedResult.Success(22L)), vm.state.value.results)
        assertEquals(targets, calls)
    }
}
