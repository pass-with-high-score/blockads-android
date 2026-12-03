package app.pwhs.blockads.ui.component

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.pwhs.blockads.data.datastore.AppPreferences
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.ui.theme.BlockadsTheme
import kotlin.math.abs
import kotlin.math.roundToInt

val LocalFloatingBottomBarPadding = compositionLocalOf { 0.dp }

private fun Modifier.capsuleScrubGesture(
    motion: LiquidCapsuleMotionState,
    tabCount: Int,
    innerPaddingPx: Float,
    stepPx: Float,
    containerSpanPx: Float,
    maxDockShiftPx: Float,
    horizontal: Boolean,
    onPointerActiveChanged: (Boolean) -> Unit,
    onHapticTick: () -> Unit,
    onSelectIndex: (Int) -> Unit,
): Modifier = pointerInput(motion, tabCount, innerPaddingPx, stepPx, containerSpanPx, horizontal) {
    val cancelThreshold = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downAxis = if (horizontal) down.position.x else down.position.y
        val initialContinuous = resolveContinuousTabIndex(downAxis, innerPaddingPx, stepPx, tabCount)
        onPointerActiveChanged(true)
        motion.onPointerDown(down.position, initialContinuous, tabCount)

        var dragging = false
        var cancelled = false
        var lastHapticTab = initialContinuous.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
            if (change == null || !change.pressed) {
                onPointerActiveChanged(false)
                if (!cancelled && tabCount > 0) {
                    val axis = change?.let { if (horizontal) it.position.x else it.position.y } ?: downAxis
                    val target = resolveContinuousTabIndex(axis, innerPaddingPx, stepPx, tabCount)
                        .roundToInt().coerceIn(0, tabCount - 1)
                    motion.onPointerRelease(target)
                    onSelectIndex(target)
                } else {
                    motion.onPointerCancel()
                }
                break
            }

            val dx = change.position.x - down.position.x
            val dy = change.position.y - down.position.y
            val primaryDelta = if (horizontal) dx else dy
            val crossDelta = if (horizontal) dy else dx

            if (!dragging) {
                if (abs(crossDelta) > cancelThreshold && abs(crossDelta) > abs(primaryDelta)) {
                    cancelled = true
                    onPointerActiveChanged(false)
                    motion.onPointerCancel()
                    break
                }
                // Engage scrubbing immediately on axis motion with no touchSlop lag.
                if (abs(primaryDelta) >= 2f && abs(primaryDelta) >= abs(crossDelta)) {
                    dragging = true
                }
            }

            if (dragging) {
                change.consume()
                val axisPos = if (horizontal) change.position.x else change.position.y
                val continuous = resolveContinuousTabIndex(axisPos, innerPaddingPx, stepPx, tabCount)
                val rubberBand = computeRubberBandDockOffset(primaryDelta * 0.28f, containerSpanPx, maxDockShiftPx)
                motion.onPointerDrag(change.position, continuous, rubberBand, tabCount)
                val hovered = continuous.roundToInt().coerceIn(0, (tabCount - 1).coerceAtLeast(0))
                if (hovered != lastHapticTab) {
                    lastHapticTab = hovered
                    onHapticTick()
                }
            }
        }
    }
}

@Composable
fun FloatingCapsuleBottomBar(
    screens: List<BottomBarScreen>,
    currentTab: BottomBarScreen,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    onSelectTab: (BottomBarScreen) -> Unit,
    modifier: Modifier = Modifier,
) {
    val barHeight = if (showLabels) 64.dp else 56.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().height(barHeight)) {
            val innerPadding = 4.dp
            val tabWidth = (maxWidth - innerPadding * 2) / screens.size.coerceAtLeast(1)
            FloatingCapsuleTrack(
                screens, currentTab, firewallEnabled, showLabels, horizontal = true,
                innerPadding = innerPadding, containerSpan = maxWidth, itemStep = tabWidth,
                shape = CircleShape, cornerRadius = null, onSelectTab = onSelectTab, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun FloatingCapsuleNavigationRail(
    screens: List<BottomBarScreen>,
    currentTab: BottomBarScreen,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    onSelectTab: (BottomBarScreen) -> Unit,
    modifier: Modifier = Modifier,
) {
    val railWidth = if (showLabels) 84.dp else 64.dp
    val itemHeight = if (showLabels) 64.dp else 56.dp
    val innerPadding = 4.dp
    val totalHeight = itemHeight * screens.size.coerceAtLeast(1) + innerPadding * 2
    val cornerRadius = itemHeight / 2 + innerPadding
    Box(
        modifier = modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        FloatingCapsuleTrack(
            screens, currentTab, firewallEnabled, showLabels, horizontal = false,
            innerPadding = innerPadding, containerSpan = totalHeight, itemStep = itemHeight,
            shape = RoundedCornerShape(cornerRadius), cornerRadius = cornerRadius, onSelectTab = onSelectTab,
            modifier = Modifier.width(railWidth).height(totalHeight),
        )
    }
}

@Composable
private fun FloatingCapsuleTrack(
    screens: List<BottomBarScreen>,
    currentTab: BottomBarScreen,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    horizontal: Boolean,
    innerPadding: Dp,
    containerSpan: Dp,
    itemStep: Dp,
    shape: Shape,
    cornerRadius: Dp?,
    onSelectTab: (BottomBarScreen) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedIndex = screens.indexOf(currentTab).coerceAtLeast(0)
    val density = LocalDensity.current
    val view = LocalView.current
    val inspectionMode = LocalInspectionMode.current
    val backdrop = LocalLiquidGlassBackdrop.current
    val preset = LocalLiquidGlassPreset.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val motion = remember(horizontal) { LiquidCapsuleMotionState(selectedIndex, horizontal) }
    var originInWindow by remember { mutableStateOf(Offset.Zero) }
    val innerPaddingPx = with(density) { innerPadding.toPx() }
    val stepPx = with(density) { itemStep.toPx() }.coerceAtLeast(1f)
    val containerSpanPx = with(density) { containerSpan.toPx() }
    val maxDockShiftPx = with(density) { 3.5.dp.toPx() }

    val userReduceMotion = LocalReduceMotion.current
    motion.reduceMotion = !inspectionMode && (
        userReduceMotion ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled())
        )

    LaunchedEffect(selectedIndex) {
        motion.syncSelectedIndex(selectedIndex)
    }
    LaunchedEffect(motion, motion.activeSignal) {
        motion.runLoop()
    }

    val dockStyle = rememberDockGlassStyle(preset)
    val dropletStyleProvider = rememberDropletGlassStyleProvider(preset)
    val shadowAlpha = if (dockStyle.isDark) 0.45f else 0.16f
    val fallbackBgColor = MaterialTheme.colorScheme.background
    val useOpticalIconLens = !inspectionMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val backdropStrip = rememberDockBackdropStrip()
    val activeStrip = if (useOpticalIconLens && backdrop != null) backdropStrip else null
    val iconsLayer = rememberGraphicsLayer()
    val isMagnifying = useOpticalIconLens && motion.isMagnifying
    val freezeBackdrop = motion.isGliding || motion.isMagnifying

    LaunchedEffect(backdrop, freezeBackdrop) {
        backdrop?.freezeCapture = freezeBackdrop
        if (!freezeBackdrop) {
            backdrop?.requestRefresh()
        }
    }
    DisposableEffect(backdrop) {
        onDispose { backdrop?.freezeCapture = false }
    }

    // Keep position measurement and touch detection on the stationary outer wrapper so
    // dock translation never creates pointer coordinate oscillation.
    Box(
        modifier = modifier
            .onGloballyPositioned { originInWindow = it.positionInWindow() }
            .capsuleScrubGesture(
                motion, screens.size, innerPaddingPx, stepPx, containerSpanPx, maxDockShiftPx, horizontal,
                onPointerActiveChanged = { active -> if (active) backdrop?.freezeCapture = true },
                onHapticTick = { view.post { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } },
                onSelectIndex = { idx -> screens.getOrNull(idx)?.let(onSelectTab) },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { if (horizontal) translationX = motion.panelOffsetPx else translationY = motion.panelOffsetPx },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .shadow(12.dp, shape, clip = false, Color.Black.copy(alpha = shadowAlpha), Color.Black.copy(alpha = shadowAlpha))
                    .drawBehind {
                        if (useOpticalIconLens && backdrop != null && backdrop.layer.size.width > 0 && backdrop.layer.size.height > 0) {
                            backdrop.refreshSignal
                            val shift = if (horizontal) Offset(motion.panelOffsetPx, 0f) else Offset(0f, motion.panelOffsetPx)
                            captureDockBackdropStripIfNeeded(
                                backdropStrip, backdrop, originInWindow + shift,
                                IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                                fallbackBgColor, freezeBackdrop,
                            )
                        }
                    }
                    .liquidGlassSurface(
                        backdrop = backdrop,
                        styleProvider = { dockStyle },
                        surfaceOffsetInWindow = {
                            originInWindow + if (horizontal) Offset(motion.panelOffsetPx, 0f) else Offset(0f, motion.panelOffsetPx)
                        },
                        cornerRadius = cornerRadius,
                        touchPosProvider = { motion.touchPos },
                        touchGlowProvider = { motion.touchGlow },
                        backdropStrip = activeStrip,
                        recordOnlyOnStripChange = activeStrip != null,
                    ),
            )

            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                val dropletModifier = if (horizontal) Modifier.width(itemStep).fillMaxHeight() else Modifier.fillMaxWidth().height(itemStep)
                // Resting indicator behind icons crossfades with the optical lens as press fades out.
                Box(
                    modifier = dropletModifier
                        .zIndex(0f)
                        .graphicsLayer {
                            val axisPx = motion.visualIndex * stepPx
                            if (horizontal) translationX = axisPx else translationY = axisPx
                            scaleX = motion.scaleX
                            scaleY = motion.scaleY
                            alpha = if (useOpticalIconLens) 1f - (motion.press / 0.35f).coerceIn(0f, 1f) else 1f
                        }
                        .drawBehind {
                            val radius = CornerRadius(size.minDimension * 0.5f)
                            drawRoundRect(
                                color = primaryColor.copy(alpha = if (dockStyle.isDark) 0.22f else 0.16f),
                                cornerRadius = radius,
                            )
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    listOf(Color.White.copy(alpha = if (dockStyle.isDark) 0.10f else 0.32f), Color.Transparent),
                                ),
                                cornerRadius = radius,
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = if (dockStyle.isDark) 0.20f else 0.55f),
                                cornerRadius = radius,
                                style = Stroke(width = 0.65.dp.toPx()),
                            )
                        },
                )

                val renderTabs: @Composable (Modifier) -> Unit = { itemModifier ->
                    screens.forEachIndexed { index, screen ->
                        CapsuleTabItem(
                            screen, index == motion.highlightedIndex, motion.isPressed && index == motion.highlightedIndex,
                            firewallEnabled, showLabels, motion.reduceMotion, { onSelectTab(screen) }, itemModifier,
                        )
                    }
                }
                val iconsRecordModifier = Modifier
                    .fillMaxSize()
                    .zIndex(0.5f)
                    .drawWithContent {
                        if (isMagnifying) {
                            iconsLayer.record { this@drawWithContent.drawContent() }
                            drawLayer(iconsLayer)
                        } else {
                            drawContent()
                        }
                    }
                if (horizontal) {
                    Row(modifier = iconsRecordModifier) { renderTabs(Modifier.weight(1f).fillMaxHeight()) }
                } else {
                    Column(modifier = iconsRecordModifier) { renderTabs(Modifier.fillMaxWidth().height(itemStep)) }
                }

                if (isMagnifying) {
                    Box(
                        modifier = dropletModifier
                            .zIndex(1f)
                            .graphicsLayer {
                                val axisPx = motion.visualIndex * stepPx
                                if (horizontal) translationX = axisPx else translationY = axisPx
                                scaleX = motion.scaleX
                                scaleY = motion.scaleY
                                alpha = (motion.press / 0.35f).coerceIn(0f, 1f)
                            }
                            .liquidGlassSurface(
                                backdrop = backdrop,
                                styleProvider = { dropletStyleProvider(motion.press) },
                                surfaceOffsetInWindow = {
                                    val panelShift = if (horizontal) Offset(motion.panelOffsetPx, 0f) else Offset(0f, motion.panelOffsetPx)
                                    val axisPx = motion.visualIndex * stepPx
                                    val dShift = if (horizontal) Offset(innerPaddingPx + axisPx, innerPaddingPx) else Offset(innerPaddingPx, innerPaddingPx + axisPx)
                                    originInWindow + panelShift + dShift
                                },
                                touchPosProvider = {
                                    val touch = motion.touchPos
                                    if (!touch.isSpecified) Offset.Unspecified else {
                                        val axisPx = motion.visualIndex * stepPx
                                        touch - if (horizontal) Offset(innerPaddingPx + axisPx, innerPaddingPx) else Offset(innerPaddingPx, innerPaddingPx + axisPx)
                                    }
                                },
                                touchGlowProvider = { motion.touchGlow },
                                overlayColorProvider = { primaryColor.copy(alpha = (0.10f * (1f - motion.press)).coerceAtLeast(0f)) },
                                lensForegroundLayer = iconsLayer,
                                lensForegroundOffsetProvider = {
                                    val a = motion.visualIndex * stepPx
                                    if (horizontal) Offset(a, 0f) else Offset(0f, a)
                                },
                                refractForegroundProvider = { true },
                                lensBackdropTintColor = dockStyle.tintColor,
                                backdropStrip = activeStrip,
                                localOffsetInStripProvider = if (activeStrip != null) {
                                    {
                                        val a = motion.visualIndex * stepPx
                                        if (horizontal) Offset(innerPaddingPx + a, innerPaddingPx) else Offset(innerPaddingPx, innerPaddingPx + a)
                                    }
                                } else null,
                                recordOnlyOnStripChange = activeStrip != null,
                                fallbackSurfaceColor = primaryColor.copy(alpha = 0.16f),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun CapsuleTabItem(
    screen: BottomBarScreen,
    selected: Boolean,
    pressed: Boolean,
    firewallEnabled: Boolean,
    showLabels: Boolean,
    reduceMotion: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 1.08f
            selected -> 1.04f
            else -> 1f
        },
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        },
        label = "capsuleTabScale",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = if (reduceMotion) snap() else tween(),
        label = "capsuleTabColor",
    )

    Column(
        modifier = modifier
            .semantics {
                role = Role.Tab
                this.selected = selected
                onClick { onSelect(); true }
            }
            .onKeyEvent { event ->
                if (event.isDpadActivation()) {
                    onSelect()
                    true
                } else {
                    false
                }
            }
            .dpadFocusRing(RoundedCornerShape(14.dp))
            .focusable()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            NavTabIcon(screen = screen, firewallEnabled = firewallEnabled)
            if (showLabels) {
                Spacer(modifier = Modifier.height(2.dp))
                NavTabLabel(screen = screen)
            }
        }
    }
}

@Preview(name = "Liquid Glass Pill - Light", showBackground = true)
@Preview(name = "Liquid Glass Pill - Dark", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun FloatingCapsuleBottomBarPreview() {
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    BlockadsTheme(themeMode = if (isDark) AppPreferences.THEME_DARK else AppPreferences.THEME_LIGHT) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(Brush.horizontalGradient(listOf(Color(0xFF2563EB), Color(0xFF10B981), Color(0xFFF59E0B)))),
            contentAlignment = Alignment.BottomCenter,
        ) {
            FloatingCapsuleBottomBar(
                screens = listOf(BottomBarScreen.Home, BottomBarScreen.FilterSetup, BottomBarScreen.Firewall, BottomBarScreen.DomainRule, BottomBarScreen.Settings),
                currentTab = BottomBarScreen.Home,
                firewallEnabled = true,
                showLabels = false,
                onSelectTab = {},
            )
        }
    }
}
