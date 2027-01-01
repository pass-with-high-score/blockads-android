package app.pwhs.blockads.ui.dnsprovider.speed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class DnsSpeedViewModel(
    private val probe: suspend (DnsSpeedTarget) -> Long,
) : ViewModel() {
    private val _state = MutableStateFlow(DnsSpeedUiState())
    val state = _state.asStateFlow()
    private val slots = Semaphore(4)
    private var job: Job? = null
    private var preRunState = _state.value

    fun onIntent(intent: DnsSpeedIntent) {
        when (intent) {
            is DnsSpeedIntent.Start -> start(intent.targets)
            DnsSpeedIntent.Cancel -> if (state.value.running) {
                job?.cancel()
                _state.value = preRunState
            }
        }
    }

    private fun start(targets: List<DnsSpeedTarget>) {
        if (state.value.running || targets.isEmpty()) return
        val pending = targets.toSet()
        preRunState = state.value
        _state.update {
            val previous = if (pending.size == 1) it.results - pending else emptyMap()
            DnsSpeedUiState(pending, previous, pending.size)
        }
        job = viewModelScope.launch {
            val batch = coroutineContext
            pending.forEach { target ->
                launch {
                    slots.withPermit {
                        // A permit can be released while cancellation is still reaching the queued children.
                        batch.ensureActive()
                        val result = measure(target)
                        batch.ensureActive()
                        _state.update {
                            it.copy(pending = it.pending - target, results = it.results + (target to result))
                        }
                    }
                }
            }
        }
    }

    private suspend fun measure(target: DnsSpeedTarget): DnsSpeedResult = try {
        when (val ms = probe(target)) {
            -2L -> DnsSpeedResult.Timeout
            -3L -> DnsSpeedResult.Refused
            in 1L..Long.MAX_VALUE -> DnsSpeedResult.Success(ms)
            else -> DnsSpeedResult.Failed
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        DnsSpeedResult.Failed
    }
}
