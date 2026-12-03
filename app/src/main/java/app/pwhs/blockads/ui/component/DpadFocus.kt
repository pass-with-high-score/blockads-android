package app.pwhs.blockads.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Draws a focus ring only for non-touch focus (D-pad or hardware keyboard) so tapping a
 * card on a phone never leaves a persistent outline behind.
 */
@Composable
fun Modifier.dpadFocusRing(
    shape: Shape,
    color: Color = MaterialTheme.colorScheme.primary,
    width: Dp = 2.dp,
): Modifier {
    val view = LocalView.current
    var keyFocus by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { state -> keyFocus = state.isFocused && !view.isInTouchMode }
        .then(
            if (keyFocus) {
                Modifier
                    .background(color.copy(alpha = 0.12f), shape)
                    .border(width = width, color = color, shape = shape)
            } else {
                Modifier
            }
        )
}

/**
 * True for the remote's select key and its keyboard equivalents.
 */
fun KeyEvent.isDpadActivation(): Boolean = type == KeyEventType.KeyUp && when (key) {
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> true
    else -> false
}

/**
 * Gives a screen a live focus target as soon as it is laid out. On touch devices this does
 * nothing, so automatic soft-keyboard focus in text fields is left untouched.
 */
@Composable
fun rememberInitialFocusRequester(active: Boolean = true): FocusRequester {
    val requester = remember { FocusRequester() }
    val view = LocalView.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(requester, active) {
        if (!active || view.isInTouchMode) return@LaunchedEffect
        withFrameNanos { }
        val requested = runCatching { requester.requestFocus() }.isSuccess
        if (!requested) {
            runCatching { focusManager.moveFocus(FocusDirection.Down) }
        }
    }

    return requester
}

/**
 * Brings focused content into view on D-pad navigation. Lazy lists do this themselves,
 * but plain `verticalScroll` containers leave the focused item off-screen.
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
