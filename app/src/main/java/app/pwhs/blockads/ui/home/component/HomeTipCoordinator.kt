package app.pwhs.blockads.ui.home.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.home.HomeViewModel

internal const val HOME_TIP_COOLDOWN_DAYS = 7L
internal const val HOME_TIP_COOLDOWN_MILLIS = HOME_TIP_COOLDOWN_DAYS * 24 * 60 * 60 * 1000L
internal const val HOME_TIP_MAX_LIFETIME_DAYS = 30L
internal const val HOME_TIP_MAX_LIFETIME_MILLIS = HOME_TIP_MAX_LIFETIME_DAYS * 24 * 60 * 60 * 1000L

/**
 * Enforces a global 7-day cooldown between any two Home tips and permanently hides
 * all Home tips 30 days after the user first encountered them.
 */
internal fun isHomeTipEligible(
    nowMs: Long,
    firstSeenAt: Long,
    lastDismissedAt: Long,
): Boolean {
    if (firstSeenAt > 0L && (nowMs - firstSeenAt) >= HOME_TIP_MAX_LIFETIME_MILLIS) {
        return false
    }
    if (lastDismissedAt > 0L && (nowMs - lastDismissedAt) < HOME_TIP_COOLDOWN_MILLIS) {
        return false
    }
    return true
}

@Composable
fun rememberHomeTipState(
    viewModel: HomeViewModel,
    routingMode: String,
    onNavigateToFeature: (HomeFeatureTipType) -> Unit
): HomeTipState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val stabilityDismissedAt by viewModel.stabilityTipDismissedAt.collectAsStateWithLifecycle()
    val dismissedFeatures by viewModel.dismissedFeatureTips.collectAsStateWithLifecycle()
    val firstSeenAt by viewModel.homeTipFirstSeenAt.collectAsStateWithLifecycle()
    val lastDismissedAt by viewModel.homeTipLastDismissedAt.collectAsStateWithLifecycle()
    val homeTipsEnabled by viewModel.homeTipsEnabled.collectAsStateWithLifecycle()

    var isBatteryIgnored by remember { mutableStateOf(checkBatteryIgnored(context)) }
    var isAlwaysOn by remember { mutableStateOf(checkAlwaysOnVpn(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val currentBattery = checkBatteryIgnored(context)
                val currentAlwaysOn = checkAlwaysOnVpn(context)
                isBatteryIgnored = currentBattery
                isAlwaysOn = currentAlwaysOn
                viewModel.updateStabilityTipHardwareState(currentBattery, currentAlwaysOn)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isRootMode = routingMode == AppPreferences.ROUTING_MODE_ROOT
    val bothStabilityCompleted = isBatteryIgnored && isAlwaysOn

    // Priority 1: Check if Stability Pair (Slide 1/2) should be shown
    val showStabilityPair = remember(isRootMode, bothStabilityCompleted, stabilityDismissedAt) {
        if (isRootMode || bothStabilityCompleted) {
            false
        } else if (stabilityDismissedAt <= 0L) {
            true
        } else {
            val elapsed = System.currentTimeMillis() - stabilityDismissedAt
            elapsed >= STABILITY_TIP_SNOOZE_MILLIS
        }
    }

    val hasInteractedThisSession by viewModel.hasInteractedWithTipThisSession.collectAsStateWithLifecycle()

    val effectiveFirstSeen = if (firstSeenAt > 0L) firstSeenAt else stabilityDismissedAt
    val effectiveLastDismissed = maxOf(lastDismissedAt, stabilityDismissedAt)
    val withinSchedule = remember(effectiveFirstSeen, effectiveLastDismissed) {
        isHomeTipEligible(
            nowMs = System.currentTimeMillis(),
            firstSeenAt = effectiveFirstSeen,
            lastDismissedAt = effectiveLastDismissed,
        )
    }

    if (!homeTipsEnabled || hasInteractedThisSession || isRootMode || !withinSchedule) {
        return HomeTipState.None
    }

    val nextFeature = remember(dismissedFeatures) {
        HomeFeatureTipType.PRIORITY_LIST.firstOrNull { type ->
            !dismissedFeatures.contains(type.id)
        }
    }

    val hasAnyTip = showStabilityPair || nextFeature != null
    LaunchedEffect(hasAnyTip, firstSeenAt) {
        if (hasAnyTip && firstSeenAt <= 0L) {
            viewModel.recordHomeTipFirstSeenIfUnset()
        }
    }

    if (showStabilityPair) {
        return remember(stabilityDismissedAt, isBatteryIgnored, isAlwaysOn) {
            HomeTipState.StabilityPair(
                onDismiss = {
                    viewModel.dismissStabilityTip(
                        batteryIgnored = checkBatteryIgnored(context),
                        alwaysOn = checkAlwaysOnVpn(context)
                    )
                }
            )
        }
    }

    if (nextFeature != null) {
        return remember(nextFeature) {
            HomeTipState.SingleFeature(
                type = nextFeature,
                onAction = {
                    viewModel.dismissFeatureTip(nextFeature.id)
                    onNavigateToFeature(nextFeature)
                },
                onDismiss = {
                    viewModel.dismissFeatureTip(nextFeature.id)
                }
            )
        }
    }

    return HomeTipState.None
}

@Composable
fun HomeActiveTipCard(
    tipState: HomeTipState,
    modifier: Modifier = Modifier
) {
    when (tipState) {
        is HomeTipState.StabilityPair -> HomeBackgroundVpnTipCard(
            onDismiss = tipState.onDismiss,
            modifier = modifier
        )
        is HomeTipState.SingleFeature -> HomeFeatureTipCard(
            type = tipState.type,
            onAction = tipState.onAction,
            onDismiss = tipState.onDismiss,
            modifier = modifier
        )
        HomeTipState.None -> Unit
    }
}

