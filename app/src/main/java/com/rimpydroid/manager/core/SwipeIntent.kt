package com.rimpydroid.manager.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/**
 * What a finger that moves over a mod row means: scrolling the list, or a deliberate swipe that slides the row aside to
 * show its button ("Disable" or "Enable"). The rules live here (and not in the touch code) so that they can be tested.
 *
 * A swipe never switches a mod by itself: it only shows the button, and the mod is switched when the person taps that button.
 * So a swipe made by mistake costs one tap on the row to put it away, and a mod cannot be switched while scrolling.
 *
 * The finger first has to move [DECIDE_DP] before anything is decided. A move that is clearly sideways ([HORIZONTAL_RATIO]
 * times more sideways than up or down) is a swipe; anything else, a vertical move and every diagonal one, is a scroll.
 * The decision is final for that touch: a scroll that wanders sideways later is still a scroll. A swipe leaves the button
 * shown when it is let go far enough ([OPEN_FRACTION] of [REVEAL_DP]) and did not drift up or down on the way; speed does
 * not count. A touch that starts at the edge of the screen (where Android's back gesture is) is never a swipe. Pure JVM;
 * distances are in pixels, [density] converts the numbers given in dp.
 */
object SwipeIntent {

    /** The finger moves this far (dp) before it is decided what it does. */
    const val DECIDE_DP = 18f

    /** A swipe is at least this many times more sideways than up or down. */
    const val HORIZONTAL_RATIO = 2.5f

    /** The width (dp) of the place where the button is shown once the row has been slid aside. */
    const val REVEAL_DP = 104f

    /** The share of [REVEAL_DP] that the row has to be slid for the button to stay shown when the finger lifts. */
    const val OPEN_FRACTION = 0.45f

    /** How far past the open place the row follows the finger. */
    const val OVERSHOOT = 1.3f

    /** At the end of a swipe, up or down may be at most this much of the sideways distance. */
    const val MAX_DRIFT_RATIO = 0.45f

    /** A touch that starts this close (dp) to the left or right edge of the row is left to Android's back gesture. */
    const val EDGE_GUARD_DP = 20f

    enum class Phase {
        /** The finger has not moved far enough to tell. */
        UNDECIDED,

        /** A deliberate swipe: the row follows the finger. */
        SWIPE,

        /** Scrolling, or anything else that is not ours. Final for this touch. */
        SCROLL,
    }

    /** What a finger that has moved ([dx], [dy]) pixels from where it touched down is doing. */
    fun decide(dx: Float, dy: Float, density: Float): Phase {
        if (hypot(dx, dy) < DECIDE_DP * density) return Phase.UNDECIDED
        return if (abs(dx) >= HORIZONTAL_RATIO * abs(dy)) Phase.SWIPE else Phase.SCROLL
    }

    /** The width (px) of the place where the button is shown. */
    fun revealWidth(density: Float): Float = REVEAL_DP * density

    /**
     * Where a row comes to rest when the finger lifts with the row at [offset] (px, negative = moved to the left): wide open
     * on the side it was moved to, or closed (0). It is a step, not a slope: the button is either fully shown or not at all.
     */
    fun settle(offset: Float, density: Float): Float {
        val reveal = revealWidth(density)
        return if (abs(offset) >= reveal * OPEN_FRACTION) sign(offset) * reveal else 0f
    }

    /** Whether a touch that went down at [x] (px, from the left edge of the row) is too close to an edge to be a swipe. */
    fun startsInEdgeGuard(x: Float, widthPx: Float, density: Float): Boolean {
        val guard = EDGE_GUARD_DP * density
        return x < guard || x > widthPx - guard
    }
}

/**
 * One touch of a mod row, from the finger going down to it lifting: the touch code feeds it the movements and asks where
 * the row is now and where it comes to rest. [startOffset] is where the row was when the finger went down (0 closed, or
 * the open place when the button was already shown). It holds no Android types and has no way to switch a mod.
 */
class SwipeTracker(private val widthPx: Float, private val density: Float, startX: Float, private val startOffset: Float = 0f) {

    var phase: SwipeIntent.Phase =
        if (SwipeIntent.startsInEdgeGuard(startX, widthPx, density)) SwipeIntent.Phase.SCROLL else SwipeIntent.Phase.UNDECIDED
        private set

    var dx: Float = 0f
        private set
    var dy: Float = 0f
        private set

    private var cancelled = false

    /**
     * The finger moved by ([ddx], [ddy]). [takenByOther] is true when something else already uses this movement (the list
     * has started to scroll, the drag handle is being dragged): then it is not ours, for good. Returns the phase.
     */
    fun move(ddx: Float, ddy: Float, takenByOther: Boolean): SwipeIntent.Phase {
        dx += ddx
        dy += ddy
        if (phase == SwipeIntent.Phase.UNDECIDED) {
            phase = if (takenByOther) SwipeIntent.Phase.SCROLL else SwipeIntent.decide(dx, dy, density)
        }
        return phase
    }

    /** A second finger came down, or the system took the touch away: the row stays where it was. */
    fun cancel() {
        cancelled = true
    }

    /** Whether this touch is a swipe that the row should follow (and the touch code should keep the movements for itself). */
    val isSwipe: Boolean get() = phase == SwipeIntent.Phase.SWIPE && !cancelled

    /**
     * Where the row is shown now (px): it follows the finger of a swipe, up to a little past the open place, and is
     * where it was for anything else.
     */
    val offset: Float
        get() {
            if (!isSwipe) return startOffset
            val limit = SwipeIntent.revealWidth(density) * SwipeIntent.OVERSHOOT
            return (startOffset + dx).coerceIn(-limit, limit)
        }

    /**
     * Where the row comes to rest if the finger lifts now: open on the side of the swipe when it went far enough and did
     * not drift up or down, closed when it did not go far enough; and where it was before for a scroll, a cancelled touch
     * or a swipe that wandered up or down (that one is not a deliberate swipe, so the row is left as it was).
     */
    fun restingOffset(): Float {
        if (!isSwipe) return startOffset
        if (abs(dy) > SwipeIntent.MAX_DRIFT_RATIO * abs(dx)) return startOffset
        return SwipeIntent.settle(offset, density)
    }
}
