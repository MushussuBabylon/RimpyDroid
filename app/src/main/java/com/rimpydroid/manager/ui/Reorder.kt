package com.rimpydroid.manager.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.rimpydroid.manager.core.ModRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// Moving mods in the load order by dragging, and switching them with a swipe.

/**
 * The state of a drag in the list of enabled mods. While a mod is dragged, [local] is the list as the person sees it
 * (the dragged mod already at its new place); when the finger lifts, the move is passed to [onDrop] and [local] stays
 * until the real list has caught up ([settling]), so that nothing jumps back for a moment.
 */
class ModReorder(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val edgePx: Float,
    private val speedPx: Float,
) {
    /** The rows as the list shows them while dragging and settling; null when nothing is going on. */
    var local by mutableStateOf<List<ModRow>?>(null)
        private set

    /** The key of the mod that is lifted (during the drag and the short animation after it). */
    var draggingKey by mutableStateOf<String?>(null)
        private set

    /** How far the lifted mod is moved away from its place in the list, in pixels. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** True from the drop until the real list shows the new order. */
    var settling by mutableStateOf(false)
        private set

    /** The real rows (set at every composition). */
    var source: List<ModRow> = emptyList()

    /** Called when a mod is dropped: the mod and its new neighbours (above and below; null at an end). */
    var onDrop: (moved: ModRow, above: ModRow?, below: ModRow?) -> Unit = { _, _, _ -> }

    private var fingerDown = false
    private var swapPending = false
    private var keysAtSwap: List<Any> = emptyList()
    private var pendingFrames = 0
    private var scrollJob: Job? = null
    private var dropJob: Job? = null

    fun start(key: String) {
        dropJob?.cancel()
        val rows = local ?: source
        if (rows.none { it.key == key }) return
        local = rows
        draggingKey = key
        offset = 0f
        fingerDown = true
        swapPending = false
        settling = false
        startAutoScroll()
    }

    fun dragBy(dy: Float) {
        if (!fingerDown) return
        offset += dy
        maybeSwap()
    }

    /** The finger was lifted: the mod is dropped where it is. */
    fun end() {
        if (!fingerDown) return
        fingerDown = false
        scrollJob?.cancel()
        val key = draggingKey ?: return
        val list = local
        if (list == null) {
            draggingKey = null
            return
        }
        val i = list.indexOfFirst { it.key == key }
        if (i < 0) {
            cancelNow()
            return
        }
        val src = source
        val unchanged = src.size == list.size && src.indices.all { src[it].key == list[it].key }
        if (unchanged) {
            local = null
        } else {
            settling = true
            onDrop(list[i], list.getOrNull(i - 1), list.getOrNull(i + 1))
        }
        // the lifted mod slides into its place
        dropJob = scope.launch {
            animate(offset, 0f, animationSpec = tween(120)) { v, _ -> offset = v }
            draggingKey = null
        }
    }

    /** The gesture was cancelled by the system, or the rows changed under the finger: nothing is moved. */
    fun cancel() {
        fingerDown = false
        scrollJob?.cancel()
        cancelNow()
    }

    private fun cancelNow() {
        dropJob?.cancel()
        draggingKey = null
        offset = 0f
        local = null
        settling = false
    }

    /** Called when the real rows change: ends the settling when they show the new order, and drops a drag that no longer fits. */
    fun rowsChanged(rows: List<ModRow>) {
        val mine = local ?: return
        val same = mine.size == rows.size && mine.indices.all { mine[it].key == rows[it].key }
        if (settling && same) {
            local = null
            settling = false
        } else if (fingerDown && mine.size != rows.size) {
            cancel()
        }
    }

    /** The real rows did not change after a drop (the list was not changed): back to them. */
    fun settleTimeout() {
        if (settling && !fingerDown) {
            local = null
            settling = false
        }
    }

    private fun visibleKeys(): List<Any> = listState.layoutInfo.visibleItemsInfo.map { it.key }

    private fun maybeSwap() {
        val key = draggingKey ?: return
        val list = local ?: return
        if (swapPending) return
        val infos = listState.layoutInfo.visibleItemsInfo
        val me = infos.firstOrNull { it.key == key } ?: return
        val center = me.offset + me.size / 2f + offset
        val neighbour: LazyListItemInfo? = when {
            offset > 0f -> infos.firstOrNull { it.index == me.index + 1 }
            offset < 0f -> infos.firstOrNull { it.index == me.index - 1 }
            else -> null
        }
        if (neighbour == null) return
        val down = neighbour.index > me.index
        val passed = if (down) center > neighbour.offset + neighbour.size / 2f else center < neighbour.offset + neighbour.size / 2f
        if (!passed) return
        val from = list.indexOfFirst { it.key == key }
        val to = list.indexOfFirst { it.key == neighbour.key }
        if (from < 0 || to < 0 || from == to) return
        val moved = list.toMutableList()
        val item = moved.removeAt(from)
        moved.add(to, item)
        local = moved
        // the lifted mod takes the place of the neighbour in the list; its picture is kept where the finger holds it
        offset += if (down) -neighbour.size.toFloat() else neighbour.size.toFloat()
        swapPending = true
        pendingFrames = 0
        keysAtSwap = visibleKeys()
    }

    private fun edgeSpeed(): Float {
        val info = listState.layoutInfo
        val me = info.visibleItemsInfo.firstOrNull { it.key == draggingKey } ?: return 0f
        val top = me.offset + offset
        val bottom = top + me.size
        val start = info.viewportStartOffset.toFloat()
        val end = info.viewportEndOffset.toFloat()
        return when {
            bottom > end - edgePx -> minOf((bottom - (end - edgePx)) / edgePx, 1f) * speedPx
            top < start + edgePx -> -minOf(((start + edgePx) - top) / edgePx, 1f) * speedPx
            else -> 0f
        }
    }

    private fun startAutoScroll() {
        scrollJob?.cancel()
        scrollJob = scope.launch {
            while (isActive && fingerDown) {
                withFrameNanos { }
                if (swapPending) {
                    pendingFrames++
                    if (visibleKeys() != keysAtSwap || pendingFrames > 20) {
                        swapPending = false
                        maybeSwap()
                    }
                }
                val speed = edgeSpeed()
                if (speed != 0f && !swapPending) {
                    val consumed = listState.scrollBy(speed)
                    // the list moved under the finger: the lifted mod is moved by the same amount to stay under it
                    offset += consumed
                    maybeSwap()
                }
            }
        }
    }
}

/** Makes a [ModReorder] for the list that shows [rows]; [onDrop] is told where a dragged mod was dropped. */
@Composable
fun rememberModReorder(
    listState: LazyListState,
    rows: List<ModRow>,
    onDrop: (moved: ModRow, above: ModRow?, below: ModRow?) -> Unit,
): ModReorder {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val state = remember(listState) {
        ModReorder(listState, scope, edgePx = with(density) { 72.dp.toPx() }, speedPx = with(density) { 14.dp.toPx() })
    }
    state.source = rows
    val drop by rememberUpdatedState(onDrop)
    state.onDrop = { moved, above, below -> drop(moved, above, below) }
    LaunchedEffect(rows) { state.rowsChanged(rows) }
    LaunchedEffect(state.settling) {
        if (state.settling) {
            delay(700)
            state.settleTimeout()
        }
    }
    return state
}

/**
 * The modifier of a row of the list: the lifted mod is drawn over the others and follows the finger, the others slide
 * out of its way. Use it on the root of the item.
 */
fun Modifier.reorderItem(state: ModReorder, scope: LazyItemScope, key: String): Modifier =
    if (state.draggingKey == key) {
        this
            .zIndex(1f)
            .graphicsLayer {
                translationY = state.offset
                shadowElevation = 12.dp.toPx()
            }
    } else {
        with(scope) { this@reorderItem.animateItem() }
    }

/** The handle of a row: pressing it and moving the finger up or down moves the mod in the load order. */
fun Modifier.dragHandle(state: ModReorder, key: String): Modifier =
    this.pointerInput(key) {
        detectDragGestures(
            onDragStart = { state.start(key) },
            onDrag = { change, amount ->
                change.consume()
                state.dragBy(amount.y)
            },
            onDragEnd = { state.end() },
            onDragCancel = { state.cancel() },
        )
    }

/** Three bars: the handle that tells that a row can be dragged. */
@Composable
fun DragHandleIcon(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier
            .size(24.dp)
            .drawBehind {
                val w = size.width * 0.62f
                val x0 = (size.width - w) / 2f
                val gap = size.height * 0.22f
                val y0 = size.height / 2f - gap
                for (i in 0..2) {
                    val y = y0 + gap * i
                    drawLine(color, Offset(x0, y), Offset(x0 + w, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
            },
    )
}

/**
 * A row that is switched on or off by swiping it to either side. The row slides back after the swipe: what it shows
 * follows from the change of the list.
 */
@Composable
fun SwipeToToggleRow(
    active: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val toggle by rememberUpdatedState(onToggle)
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value != SwipeToDismissBoxValue.Settled) toggle()
            false
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = enabled,
        enableDismissFromEndToStart = enabled,
        gesturesEnabled = enabled,
        backgroundContent = {
            val direction = state.dismissDirection
            if (direction != SwipeToDismissBoxValue.Settled) {
                val fill = if (active) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
                val onFill = if (active) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                Box(
                    Modifier.fillMaxSize().background(fill).padding(horizontal = 20.dp),
                    contentAlignment = if (direction == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd,
                ) {
                    Text(if (active) tr("Disable") else tr("Enable"), color = onFill, style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    ) {
        // the row must hide the colour behind it when it is at rest
        Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
    }
}
