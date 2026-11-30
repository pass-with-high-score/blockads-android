package app.pwhs.blockadstv.ui.components

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch

/**
 * Creates a [FocusRequester] that focuses its target once the composition is laid out.
 *
 * On Android TV a freshly opened dialog window has no focused item, so the D-pad appears
 * dead until the user guesses a direction. Attaching the returned requester to the first
 * actionable item makes the remote work immediately. When the target cannot take focus
 * (for example because it is not focusable), focus moves to the first focusable item
 * downwards instead.
 */
@Composable
fun rememberInitialFocusRequester(): FocusRequester {
    val requester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(requester) {
        withFrameNanos { }
        val requested = runCatching { requester.requestFocus() }.isSuccess
        if (!requested) {
            runCatching { focusManager.moveFocus(FocusDirection.Down) }
        }
    }

    return requester
}

/**
 * Scrolls a focusable item into view when it receives focus.
 *
 * Lazy lists already do this, but plain `verticalScroll` containers (dialogs, the home
 * screen) do not, which left off-screen items focused and invisible on a TV.
 */
@Composable
fun Modifier.bringIntoViewOnFocus(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()

    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                scope.launch { runCatching { requester.bringIntoView() } }
            }
        }
}
