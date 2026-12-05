package com.rimpydroid.manager.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.rimpydroid.manager.core.ModRow
import com.rimpydroid.manager.core.SwipeIntent
import com.rimpydroid.manager.core.SwipeTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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

/** Holds the animation that slides a row, so that a new touch can stop it. */
private class SwipeSettle {
    var job: Job? = null
}

/**
 * A row that slides aside to show a button ("Disable" or "Enable") when a finger swipes it sideways. The mod is switched
 * only when that button is tapped: a swipe made by mistake only shows the button, and a tap on the row puts it away again.
 *
 * Scrolling must never slide a row, so the touch is not handed to a ready-made swipe component (those decide by speed and
 * also take diagonal movements). It is read here and judged by [SwipeTracker]: the finger has to move a clear distance,
 * clearly sideways, to be a swipe at all; anything else is left to the list; and the button stays shown only when the row
 * was slid far enough and did not wander up or down. The movements are consumed only once it is a swipe, so the list scrolls
 * normally, the switch and the drag handle keep their own touches, and a touch that the list or the handle has already
 * taken is never a swipe.
 *
 * [open] says whether the screen wants this row's button shown: the screen keeps one row open at a time and puts it away
 * when the list scrolls. [onOpenChange] tells the screen that the row opened or closed by itself (a swipe, a tap on the
 * row, the button).
 */
@Composable
fun SwipeToToggleRow(
    active: Boolean,
    enabled: Boolean,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val toggle by rememberUpdatedState(onToggle)
    val openChange by rememberUpdatedState(onOpenChange)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settle = remember { SwipeSettle() }
    var offset by remember { mutableFloatStateOf(0f) } // where the row is shown now (px)
    var rest by remember { mutableFloatStateOf(0f) } // where it comes to rest: 0 closed, or the open place on one side (px)
    var showAction by remember { mutableStateOf(false) } // the button is part of the screen only while it can be seen

    /** Slides the row to [target] (0 closes it) and remembers that it rests there. */
    fun slideTo(target: Float) {
        settle.job?.cancel()
        rest = target
        val from = offset
        if (from == target) {
            if (target == 0f) showAction = false
            return
        }
        settle.job = scope.launch {
            animate(from, target, animationSpec = tween(160)) { v, _ -> offset = v }
            if (target == 0f) showAction = false
        }
    }

    // a row that cannot be swiped any more (a selection began, a drag started) must not stay half way
    LaunchedEffect(enabled) {
        if (!enabled) {
            settle.job?.cancel()
            offset = 0f
            rest = 0f
            showAction = false
        }
    }
    // another row was opened, or the list began to scroll: this one is put away
    LaunchedEffect(open) {
        if (!open && rest != 0f) slideTo(0f)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    // the children (the switch, the row itself) see the touch first and may use it: that does not matter here
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // a touch that comes while the row is still sliding takes it to where it was going
                    if (settle.job?.isActive == true) {
                        settle.job?.cancel()
                        offset = rest
                    }
                    val wasOpen = rest != 0f
                    val tracker = SwipeTracker(size.width.toFloat(), density, down.position.x, rest)
                    var lastRest = rest
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            tracker.cancel() // the system took the touch away
                            break
                        }
                        if (event.changes.count { it.pressed } > 1) tracker.cancel() // a second finger
                        if (!change.pressed) {
                            if (tracker.isSwipe) change.consume()
                            break
                        }
                        val d = change.positionChange()
                        tracker.move(d.x, d.y, takenByOther = change.isConsumed)
                        // only a swipe keeps the movements; everything else stays with the list
                        if (tracker.isSwipe) {
                            change.consume()
                            if (!showAction) showAction = true
                        }
                        offset = tracker.offset
                        val now = tracker.restingOffset()
                        if (tracker.isSwipe && now != lastRest) {
                            lastRest = now
                            if (now != 0f) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                    val target = tracker.restingOffset()
                    slideTo(target)
                    if ((target != 0f) != wasOpen) openChange(target != 0f)
                }
            },
    ) {
        if (showAction) {
            SwipeAction(
                Modifier.matchParentSize(),
                active = active,
                offset = { offset },
                onClick = {
                    toggle()
                    slideTo(0f)
                    openChange(false)
                },
            )
        }
        // the row must hide the button behind it when it is at rest
        Box(
            Modifier
                .graphicsLayer { translationX = offset }
                .background(MaterialTheme.colorScheme.background),
        ) {
            content()
            if (rest != 0f) {
                // while the button is shown, a tap on the row only puts the row back: it does not open the mod or press its switch
                Box(
                    Modifier
                        .matchParentSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = tr("Close"),
                        ) {
                            slideTo(0f)
                            openChange(false)
                        },
                )
            }
        }
    }
}

/**
 * The button that the slid row uncovers: the word for what it does, on a strip of colour as wide as [SwipeIntent.REVEAL_DP]
 * and as high as the row, on the side the row has moved away from (red for "Disable"). [offset] is read only while placing
 * it, so a swipe does not recompose anything.
 */
@Composable
private fun SwipeAction(modifier: Modifier, active: Boolean, offset: () -> Float, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val label = if (active) tr("Disable") else tr("Enable")
    val container = if (active) scheme.error else scheme.primary
    val onContainer = if (active) scheme.onError else scheme.onPrimary
    Box(
        modifier
            .layout { measurable, constraints ->
                val w = minOf(SwipeIntent.revealWidth(density).roundToInt(), constraints.maxWidth)
                val placeable = measurable.measure(Constraints.fixed(w, constraints.maxHeight))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    // the row moved to the right: the button is at the left of the screen, whichever way the text runs
                    val x = if (offset() >= 0f) 0 else constraints.maxWidth - w
                    placeable.place(x, 0)
                }
            }
            .background(container)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = onContainer,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}
