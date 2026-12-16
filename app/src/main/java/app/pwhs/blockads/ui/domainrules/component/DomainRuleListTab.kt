package app.pwhs.blockads.ui.domainrules.component

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.pwhs.blockads.ui.domainrules.dialog.formatPackageNamesLabel
import app.pwhs.blockads.ui.theme.TextSecondary
import app.pwhs.blockads.utils.ParsedFilterRule
import kotlinx.coroutines.delay

@Composable
internal fun DomainRuleListTab(
    rules: List<ParsedFilterRule>,
    emptyMessage: String,
    countSuffix: String,
    icon: ImageVector,
    iconTint: Color,
    appLabelMap: Map<String, String>,
    selectedIds: Set<String>,
    isManageMode: Boolean,
    onEnterManageWithItem: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onReorder: (List<ParsedFilterRule>) -> Unit,
    onToggle: (ParsedFilterRule) -> Unit,
    onRemove: (ParsedFilterRule) -> Unit,
    onEdit: (ParsedFilterRule) -> Unit,
) {
    if (rules.isEmpty()) {
        EmptyState(emptyMessage)
        return
    }

    val view = LocalView.current
    val density = LocalDensity.current
    val handleHitWidthPx = with(density) { 72.dp.toPx() }
    val autoScrollEdgePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollStepPx = with(density) { 14.dp.toPx() }
    val dragElevationPx = with(density) { 6.dp.toPx() }
    val cardShape = RoundedCornerShape(12.dp)

    val listState = rememberLazyListState()
    val displayRules = remember { mutableStateListOf<ParsedFilterRule>() }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var draggedGroup by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    var dragViewportHeight by remember { mutableFloatStateOf(0f) }
    var didReorder by remember { mutableStateOf(false) }

    val latestOnReorder by rememberUpdatedState(onReorder)

    fun clampDragOffset(activeKey: String, activeGroup: String, rawOffset: Float): Float {
        val currentIdx = displayRules.indexOfFirst { (it.id.ifEmpty { it.rawLine }) == activeKey }
        if (currentIdx == -1) return rawOffset
        val visible = listState.layoutInfo.visibleItemsInfo
        val itemInfo = visible.firstOrNull { it.key == activeKey } ?: return rawOffset
        val groupFirstIdx = displayRules.indexOfFirst { ruleGroup(it) == activeGroup }
        val groupLastIdx = displayRules.indexOfLast { ruleGroup(it) == activeGroup }

        val firstVisible = visible.firstOrNull { it.index == groupFirstIdx }
        val lastVisible = visible.firstOrNull { it.index == groupLastIdx }

        val minOffset = when {
            firstVisible != null -> (firstVisible.offset - itemInfo.offset).toFloat()
            currentIdx == groupFirstIdx -> 0f
            else -> Float.NEGATIVE_INFINITY
        }
        val maxOffset = when {
            lastVisible != null -> (lastVisible.offset + lastVisible.size - (itemInfo.offset + itemInfo.size)).toFloat()
            currentIdx == groupLastIdx -> 0f
            else -> Float.POSITIVE_INFINITY
        }
        return rawOffset.coerceIn(minOffset, maxOffset)
    }

    fun trySwapDraggedItem(activeKey: String, activeGroup: String) {
        val currentIdx = displayRules.indexOfFirst { (it.id.ifEmpty { it.rawLine }) == activeKey }
        if (currentIdx == -1) return
        val visible = listState.layoutInfo.visibleItemsInfo
        val itemInfo = visible.firstOrNull { it.key == activeKey } ?: return
        val itemTop = itemInfo.offset + dragOffsetY
        val itemBottom = itemTop + itemInfo.size

        val targetIdx = when {
            dragOffsetY > 0f && currentIdx < displayRules.lastIndex -> {
                val next = visible.firstOrNull { it.index == currentIdx + 1 }
                if (next != null &&
                    ruleGroup(displayRules[currentIdx + 1]) == activeGroup &&
                    itemBottom > next.offset + next.size / 2f
                ) currentIdx + 1 else -1
            }
            dragOffsetY < 0f && currentIdx > 0 -> {
                val prev = visible.firstOrNull { it.index == currentIdx - 1 }
                if (prev != null &&
                    ruleGroup(displayRules[currentIdx - 1]) == activeGroup &&
                    itemTop < prev.offset + prev.size / 2f
                ) currentIdx - 1 else -1
            }
            else -> -1
        }

        if (targetIdx != -1) {
            val neighborInfo = visible.firstOrNull { it.index == targetIdx }
            val movedItem = displayRules.removeAt(currentIdx)
            displayRules.add(targetIdx, movedItem)
            if (neighborInfo != null) {
                dragOffsetY -= (neighborInfo.offset - itemInfo.offset)
            }
            didReorder = true
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    LaunchedEffect(rules, draggedKey) {
        if (draggedKey == null) {
            displayRules.clear()
            displayRules.addAll(rules)
        }
    }

    // Auto-scroll smoothly when dragging near the top or bottom edge of the viewport.
    LaunchedEffect(draggedKey) {
        val activeKey = draggedKey ?: return@LaunchedEffect
        val activeGroup = draggedGroup ?: return@LaunchedEffect
        while (draggedKey == activeKey) {
            val vpH = dragViewportHeight
            if (vpH > 0f) {
                val delta = when {
                    dragPointerY < autoScrollEdgePx && listState.canScrollBackward -> {
                        val factor = ((autoScrollEdgePx - dragPointerY) / autoScrollEdgePx).coerceIn(0f, 1f)
                        -maxAutoScrollStepPx * factor
                    }
                    dragPointerY > vpH - autoScrollEdgePx && listState.canScrollForward -> {
                        val factor = ((dragPointerY - (vpH - autoScrollEdgePx)) / autoScrollEdgePx).coerceIn(0f, 1f)
                        maxAutoScrollStepPx * factor
                    }
                    else -> 0f
                }
                if (delta != 0f) {
                    val consumed = listState.scrollBy(delta)
                    if (consumed != 0f) {
                        dragOffsetY = clampDragOffset(activeKey, activeGroup, dragOffsetY + consumed)
                        trySwapDraggedItem(activeKey, activeGroup)
                    }
                }
            }
            delay(16L)
        }
    }

    val groupCounts = remember(displayRules.size, isManageMode) {
        displayRules.groupingBy { ruleGroup(it) }.eachCount()
    }

    val listDragModifier = if (isManageMode) {
        Modifier.pointerInput(isManageMode, handleHitWidthPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.position.x < size.width - handleHitWidthPx) return@awaitEachGesture

                val hitItem = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                    val top = info.offset + listState.layoutInfo.beforeContentPadding
                    down.position.y >= top && down.position.y <= top + info.size
                } ?: return@awaitEachGesture

                val hitIndex = hitItem.index
                if (hitIndex !in displayRules.indices) return@awaitEachGesture
                val activeRule = displayRules[hitIndex]
                val activeGroup = ruleGroup(activeRule)
                if (displayRules.count { ruleGroup(it) == activeGroup } < 2) return@awaitEachGesture

                val activeKey = activeRule.id.ifEmpty { activeRule.rawLine }
                down.consume()
                draggedKey = activeKey
                draggedGroup = activeGroup
                dragOffsetY = 0f
                dragPointerY = down.position.y
                dragViewportHeight = size.height.toFloat()
                didReorder = false
                var lastY = down.position.y
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

                try {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        val dy = change.position.y - lastY
                        lastY = change.position.y
                        dragPointerY = change.position.y
                        change.consume()

                        dragOffsetY = clampDragOffset(activeKey, activeGroup, dragOffsetY + dy)
                        trySwapDraggedItem(activeKey, activeGroup)
                        dragOffsetY = clampDragOffset(activeKey, activeGroup, dragOffsetY)
                    }
                } finally {
                    val snapshot = displayRules.toList()
                    val moved = didReorder
                    draggedKey = null
                    draggedGroup = null
                    dragOffsetY = 0f
                    didReorder = false
                    if (moved) latestOnReorder(snapshot)
                }
            }
        }
    } else {
        Modifier
    }

    Column {
        Text(
            text = "${displayRules.size} $countSuffix",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        LazyColumn(
            state = listState,
            userScrollEnabled = draggedKey == null,
            modifier = Modifier
                .fillMaxSize()
                .then(listDragModifier),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp
            )
        ) {
            itemsIndexed(
                items = displayRules,
                key = { _, it -> it.id.ifEmpty { it.rawLine } }
            ) { _, rule ->
                val ruleKey = rule.id.ifEmpty { rule.rawLine }
                val group = ruleGroup(rule)
                val isDraggable = isManageMode && (groupCounts[group] ?: 0) >= 2
                val isDragging = draggedKey == ruleKey

                val itemModifier = (if (!isDragging) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffsetY else 0f
                        scaleX = if (isDragging) 1.02f else 1f
                        scaleY = if (isDragging) 1.02f else 1f
                        shadowElevation = if (isDragging) dragElevationPx else 0f
                        shape = cardShape
                        clip = false
                    }

                val itemContent: @Composable () -> Unit = {
                    DomainItem(
                        domain = rule.param.ifEmpty { rule.type },
                        addedTimestamp = 0L,
                        iconTint = iconTint,
                        icon = icon,
                        isEnabled = rule.isEnabled,
                        ruleType = rule.type,
                        appLabel = formatPackageNamesLabel(rule.packageName, appLabelMap),
                        isManageMode = isManageMode,
                        isSelected = ruleKey in selectedIds,
                        showDragHandle = isDraggable,
                        isDragging = isDragging,
                        onToggleSelect = { onToggleSelect(ruleKey) },
                        onEnterManage = { onEnterManageWithItem(ruleKey) },
                        onToggle = { onToggle(rule) },
                        onEdit = { onEdit(rule) },
                        modifier = itemModifier
                    )
                }

                if (isManageMode) {
                    itemContent()
                } else {
                    SwipeToDismissItem(onDismiss = { onRemove(rule) }) {
                        itemContent()
                    }
                }
            }
        }
    }
}

private fun ruleGroup(rule: ParsedFilterRule): String =
    if (rule.rawLine.startsWith("whitelist:")) "whitelist" else "custom"
