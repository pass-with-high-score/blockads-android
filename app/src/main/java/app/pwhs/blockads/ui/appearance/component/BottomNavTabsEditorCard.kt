package app.pwhs.blockads.ui.appearance.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.pwhs.blockads.R
import app.pwhs.blockads.ui.data.BottomBarScreen
import app.pwhs.blockads.ui.settings.component.SettingsCard
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BottomNavTabsEditorCard(
    activeTabs: List<BottomBarScreen>,
    isCustomized: Boolean,
    onAddTab: (BottomBarScreen) -> Unit,
    onRemoveTab: (BottomBarScreen) -> Unit,
    onMoveTab: (Int, Int) -> Unit,
    onResetTabs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val defaultRowHeightPx = with(density) { 56.dp.toPx() }
    val gapPx = with(density) { 6.dp.toPx() }
    var rowHeightPx by remember { mutableFloatStateOf(defaultRowHeightPx) }
    var draggedIndex by remember { mutableStateOf<Int?>(null) }
    var targetIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val currentTabs by rememberUpdatedState(activeTabs)
    val currentMove by rememberUpdatedState(onMoveTab)
    val availableTabs = remember(activeTabs) {
        BottomBarScreen.entries.filterNot { it in activeTabs }
    }
    val isFull = activeTabs.size >= BottomBarScreen.MAX_TABS
    val canRemove = activeTabs.size > BottomBarScreen.MIN_TABS

    SettingsCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_nav_tabs_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        ) {
                            Text(
                                text = "${activeTabs.size}/${BottomBarScreen.MAX_TABS}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_nav_tabs_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isCustomized) {
                    TextButton(onClick = onResetTabs) {
                        Icon(
                            imageVector = Icons.Default.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringResource(R.string.settings_nav_tabs_reset))
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val stepPx = (rowHeightPx + gapPx).coerceAtLeast(1f)
                val activeDrag = draggedIndex
                val activeTarget = targetIndex
                activeTabs.forEachIndexed { index, tab ->
                    val isDragging = activeDrag == index
                    val neighborShiftTarget = if (activeDrag != null && activeTarget != null && !isDragging) {
                        when {
                            activeDrag < activeTarget && index in (activeDrag + 1)..activeTarget -> -stepPx
                            activeTarget < activeDrag && index in activeTarget until activeDrag -> stepPx
                            else -> 0f
                        }
                    } else {
                        0f
                    }
                    val animatedNeighborShift by animateFloatAsState(
                        targetValue = neighborShiftTarget,
                        animationSpec = spring(stiffness = 650f),
                        label = "tabNeighborShift",
                    )
                    // Snap neighbor displacement immediately after drop so list commit never double-animates.
                    val effectiveTranslationY = when {
                        isDragging -> dragOffsetY
                        activeDrag != null -> animatedNeighborShift
                        else -> 0f
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .onSizeChanged { if (it.height > 0) rowHeightPx = it.height.toFloat() }
                            .graphicsLayer {
                                translationY = effectiveTranslationY
                                scaleX = if (isDragging) 1.02f else 1f
                                scaleY = if (isDragging) 1.02f else 1f
                                shadowElevation = if (isDragging) 8.dp.toPx() else 0f
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isDragging) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 44.dp, height = 38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .pointerInput(tab) {
                                        try {
                                            detectDragGestures(
                                                onDragStart = {
                                                    val from = currentTabs.indexOf(tab)
                                                    if (from >= 0) {
                                                        draggedIndex = from
                                                        targetIndex = from
                                                        dragOffsetY = 0f
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                },
                                                onDragEnd = {
                                                    val from = draggedIndex
                                                    val to = targetIndex
                                                    draggedIndex = null
                                                    targetIndex = null
                                                    dragOffsetY = 0f
                                                    if (from != null && to != null && from != to) {
                                                        currentMove(from, to)
                                                    }
                                                },
                                                onDragCancel = {
                                                    draggedIndex = null
                                                    targetIndex = null
                                                    dragOffsetY = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    val from = draggedIndex ?: return@detectDragGestures
                                                    val count = currentTabs.size
                                                    if (count <= 1) return@detectDragGestures
                                                    change.consume()
                                                    val minOffset = -from * stepPx
                                                    val maxOffset = (count - 1 - from) * stepPx
                                                    dragOffsetY = (dragOffsetY + dragAmount.y).coerceIn(minOffset, maxOffset)
                                                    val newTarget = (from + (dragOffsetY / stepPx).roundToInt())
                                                        .coerceIn(0, count - 1)
                                                    if (newTarget != targetIndex) {
                                                        targetIndex = newTarget
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                },
                                            )
                                        } finally {
                                            if (draggedIndex == currentTabs.indexOf(tab)) {
                                                draggedIndex = null
                                                targetIndex = null
                                                dragOffsetY = 0f
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DragHandle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            Icon(
                                painter = painterResource(tab.icon),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )

                            Spacer(modifier = Modifier.width(12.dp))

                            Text(
                                text = stringResource(tab.labelRes),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )

                            if (tab.isRequired) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(end = 10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = stringResource(R.string.settings_nav_tabs_pinned),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.settings_nav_tabs_pinned),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { onRemoveTab(tab) },
                                    enabled = canRemove,
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.RemoveCircleOutline,
                                        contentDescription = null,
                                        tint = if (canRemove) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (availableTabs.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 14.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    thickness = 0.5.dp,
                )

                Text(
                    text = stringResource(R.string.settings_nav_tabs_available),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isFull) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_nav_tabs_max_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    availableTabs.forEach { tab ->
                        AssistChip(
                            onClick = { onAddTab(tab) },
                            enabled = !isFull,
                            label = { Text(text = stringResource(tab.labelRes)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
