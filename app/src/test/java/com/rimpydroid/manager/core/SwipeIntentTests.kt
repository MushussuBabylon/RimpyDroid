package com.rimpydroid.manager.core

import com.rimpydroid.manager.core.SwipeIntent.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The rules that decide whether a finger on a mod row scrolls the list or slides the row aside to show its "Disable" /
 * "Enable" button. A swipe never switches a mod: only a tap on the button does. The rules still keep a scroll from sliding
 * a row: a row must not open while the person only scrolls. Pure JVM; sizes are in dp and turned into pixels with a density,
 * as the app does.
 */
class SwipeIntentTests {

    private val width = 360f // dp, a phone

    private fun px(dp: Float, density: Float) = dp * density

    /**
     * Plays a finger that goes down at ([startXdp], 0) on a row that is at [startOffsetDp], moves along [steps] (dp, relative
     * to where it went down) and lifts, through a [SwipeTracker] the way the touch code does. [takenByOther] is asked at
     * every step. Returns where the row comes to rest, in dp.
     */
    private fun play(
        steps: List<Pair<Float, Float>>,
        density: Float,
        startXdp: Float = width / 2,
        startOffsetDp: Float = 0f,
        takenByOther: (Int) -> Boolean = { false },
    ): Float {
        val t = SwipeTracker(px(width, density), density, px(startXdp, density), px(startOffsetDp, density))
        var px0 = 0f
        var py0 = 0f
        for ((i, s) in steps.withIndex()) {
            val x = px(s.first, density)
            val y = px(s.second, density)
            t.move(x - px0, y - py0, takenByOther(i))
            px0 = x
            py0 = y
        }
        return t.restingOffset() / density
    }

    private val reveal = SwipeIntent.REVEAL_DP

    /** A straight-ish move of [lengthDp] at [angleDeg] from the horizontal, in [n] steps, with [jitterDp] of noise. */
    private fun line(lengthDp: Float, angleDeg: Double, n: Int, rnd: Random, jitterDp: Float = 0f, flip: Boolean = false): List<Pair<Float, Float>> {
        val a = Math.toRadians(angleDeg)
        val sx = if (flip) -1f else 1f
        return (1..n).map { i ->
            val f = lengthDp * i / n
            Pair(
                sx * (f * cos(a).toFloat() + (rnd.nextFloat() - 0.5f) * 2 * jitterDp),
                (f * sin(a).toFloat() + (rnd.nextFloat() - 0.5f) * 2 * jitterDp),
            )
        }
    }

    // ---- deciding --------------------------------------------------------------------------------------------

    @Test
    fun aFingerThatHasNotMovedFarEnoughIsUndecided() {
        assertEquals(Phase.UNDECIDED, SwipeIntent.decide(10f, 0f, 1f))
        assertEquals(Phase.UNDECIDED, SwipeIntent.decide(0f, 17f, 1f))
        assertEquals(Phase.UNDECIDED, SwipeIntent.decide(12f, 12f, 1f)) // 17 diagonal
    }

    @Test
    fun aSidewaysMoveIsASwipe() {
        assertEquals(Phase.SWIPE, SwipeIntent.decide(30f, 0f, 1f))
        assertEquals(Phase.SWIPE, SwipeIntent.decide(-30f, 4f, 1f))
        assertEquals(Phase.SWIPE, SwipeIntent.decide(40f, 14f, 1f)) // 2.86 times more sideways
    }

    @Test
    fun aVerticalMoveIsAScroll() {
        assertEquals(Phase.SCROLL, SwipeIntent.decide(0f, 30f, 1f))
        assertEquals(Phase.SCROLL, SwipeIntent.decide(3f, -40f, 1f))
    }

    @Test
    fun everyDiagonalMoveIsAScrollNotASwipe() {
        assertEquals(Phase.SCROLL, SwipeIntent.decide(30f, 30f, 1f))
        assertEquals(Phase.SCROLL, SwipeIntent.decide(40f, 25f, 1f))
        assertEquals(Phase.SCROLL, SwipeIntent.decide(-35f, 20f, 1f)) // 1.75 times: not clearly sideways
    }

    @Test
    fun theSameMoveInDpIsDecidedTheSameOnEveryScreenDensity() {
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f)) {
            assertEquals(Phase.UNDECIDED, SwipeIntent.decide(10f * density, 0f, density))
            assertEquals(Phase.SWIPE, SwipeIntent.decide(30f * density, 5f * density, density))
            assertEquals(Phase.SCROLL, SwipeIntent.decide(30f * density, 30f * density, density))
        }
    }

    // ---- showing the button ------------------------------------------------------------------------------------

    @Test
    fun theButtonIsEitherFullyShownOrNotAtAll() {
        // below the share of the place that has to be covered: closed
        val need = reveal * SwipeIntent.OPEN_FRACTION
        assertEquals(0f, SwipeIntent.settle(need - 1f, 1f), 0f)
        assertEquals(0f, SwipeIntent.settle(-(need - 1f), 1f), 0f)
        assertEquals(0f, SwipeIntent.settle(0f, 1f), 0f)
        // at it or above: open, wide, on the side of the move
        assertEquals(reveal, SwipeIntent.settle(need, 1f), 0f)
        assertEquals(reveal, SwipeIntent.settle(300f, 1f), 0f)
        assertEquals(-reveal, SwipeIntent.settle(-need, 1f), 0f)
        assertEquals(-reveal, SwipeIntent.settle(-300f, 1f), 0f)
        // in pixels of a denser screen it is the same distance in dp
        assertEquals(reveal * 3f, SwipeIntent.settle(need * 3f, 3f), 0.01f)
        assertEquals(0f, SwipeIntent.settle(need * 3f - 1f, 3f), 0f)
    }

    @Test
    fun aShortSwipeLeavesTheRowClosedEvenWhenItIsFast() {
        // speed is not looked at: only how far it went
        assertEquals(0f, play(listOf(Pair(25f, 0f), Pair(40f, 0f)), 2f), 0f)
        assertEquals(0f, play(listOf(Pair(-25f, 0f), Pair(-40f, 0f)), 2f), 0f)
    }

    @Test
    fun aSwipeToTheRightShowsTheButtonOnTheLeftAndTheOtherWayRound() {
        assertEquals(reveal, play(line(90f, 0.0, 10, Random(1)), 2.5f), 0.01f)
        assertEquals(-reveal, play(line(90f, 0.0, 10, Random(1), flip = true), 2.5f), 0.01f)
    }

    @Test
    fun aSwipeThatDriftedUpOrDownDoesNotShowTheButton() {
        // starts sideways, then the finger goes down a long way before it lifts
        val steps = listOf(Pair(30f, 2f), Pair(80f, 10f), Pair(120f, 80f), Pair(150f, 130f))
        assertEquals(0f, play(steps, 2f), 0f)
    }

    @Test
    fun theRowFollowsTheFingerOnlyDuringASwipeAndStopsJustPastTheOpenPlace() {
        val t = SwipeTracker(360f, 1f, 180f)
        t.move(10f, 0f, false)
        assertEquals(0f, t.offset, 0f) // undecided: the row does not move
        t.move(40f, 0f, false)
        assertEquals(50f, t.offset, 0.01f)
        t.move(400f, 0f, false)
        assertEquals(reveal * SwipeIntent.OVERSHOOT, t.offset, 0.01f)
        assertEquals(reveal, t.restingOffset(), 0.01f)
        t.move(-900f, 0f, false)
        assertEquals(-reveal * SwipeIntent.OVERSHOOT, t.offset, 0.01f)
        val scroll = SwipeTracker(360f, 1f, 180f)
        scroll.move(0f, 60f, false)
        assertEquals(0f, scroll.offset, 0f)
    }

    // ---- a row whose button is already shown ---------------------------------------------------------------------

    @Test
    fun aSwipeBackClosesTheRow() {
        // the button is on the left (row moved right); the finger goes left by 80 dp
        assertEquals(0f, play(line(80f, 0.0, 8, Random(4), flip = true), 2f, startOffsetDp = reveal), 0.01f)
    }

    @Test
    fun aShortSwipeBackLeavesTheButtonShown() {
        assertEquals(reveal, play(line(30f, 0.0, 4, Random(5), flip = true), 2f, startOffsetDp = reveal), 0.01f)
    }

    @Test
    fun aSwipeFurtherInTheSameDirectionKeepsTheRowOpen() {
        val t = SwipeTracker(360f, 1f, 180f, startOffset = reveal)
        t.move(100f, 0f, false)
        assertEquals(reveal * SwipeIntent.OVERSHOOT, t.offset, 0.01f)
        assertEquals(reveal, t.restingOffset(), 0.01f)
    }

    @Test
    fun aLongSwipeAcrossAnOpenRowOpensItOnTheOtherSide() {
        assertEquals(-reveal, play(line(260f, 0.0, 20, Random(6), flip = true), 2f, startOffsetDp = reveal), 0.01f)
    }

    @Test
    fun scrollingOrATapLeavesAnOpenRowWhereItWas() {
        // a tap does not move the finger at all
        val tap = SwipeTracker(360f, 1f, 180f, startOffset = -reveal)
        assertEquals(-reveal, tap.offset, 0f)
        assertEquals(-reveal, tap.restingOffset(), 0f)
        // the finger scrolls the list
        assertEquals(reveal, play(listOf(Pair(2f, 30f), Pair(3f, 90f)), 2f, startOffsetDp = reveal), 0.01f)
    }

    @Test
    fun aTouchTakenAwayWhileTheRowWasOpenKeepsItOpen() {
        val t = SwipeTracker(360f, 1f, 180f, startOffset = reveal)
        t.move(-70f, 0f, false)
        t.cancel()
        assertEquals(reveal, t.offset, 0f)
        assertEquals(reveal, t.restingOffset(), 0f)
    }

    // ---- the touch as a whole ----------------------------------------------------------------------------------

    @Test
    fun aScrollThatWandersSidewaysLaterIsStillAScroll() {
        // 40 dp down first (decided: scroll), then 300 dp sideways: the row never opens
        val steps = listOf(Pair(1f, 20f), Pair(2f, 40f), Pair(80f, 42f), Pair(200f, 45f), Pair(300f, 45f))
        assertEquals(0f, play(steps, 2f), 0f)
    }

    @Test
    fun aSwipeThatTurnsIntoAScrollIsNotUndone() {
        // sideways first (a swipe), and it stays one: the decision is final the other way too
        val t = SwipeTracker(360f, 1f, 180f)
        t.move(30f, 2f, false)
        assertEquals(Phase.SWIPE, t.phase)
        t.move(0f, 200f, false)
        assertEquals(Phase.SWIPE, t.phase)
        assertEquals(0f, t.restingOffset(), 0f) // but the drift keeps the button away
    }

    @Test
    fun whenTheListOrTheDragHandleHasTheMovementItIsNotASwipe() {
        // a drag of the handle moves sideways a long way and must not slide the row
        val steps = line(220f, 0.0, 15, Random(2))
        assertEquals(0f, play(steps, 2f, takenByOther = { true }), 0f)
        // taken only after the decision: it was already a swipe then
        assertEquals(reveal, play(steps, 2f, takenByOther = { it > 8 }), 0.01f)
    }

    @Test
    fun aTouchAtTheEdgeOfTheScreenIsLeftToTheBackGesture() {
        val steps = line(220f, 0.0, 15, Random(3))
        assertEquals(0f, play(steps, 2f, startXdp = 5f), 0f)
        assertEquals(0f, play(steps, 2f, startXdp = width - 5f, takenByOther = { false }), 0f)
        assertEquals(reveal, play(steps, 2f, startXdp = 60f), 0.01f)
        assertTrue(SwipeIntent.startsInEdgeGuard(10f * 3f, 360f * 3f, 3f))
        assertFalse(SwipeIntent.startsInEdgeGuard(30f * 3f, 360f * 3f, 3f))
    }

    @Test
    fun aSecondFingerOrTheSystemCancelsTheSwipe() {
        val t = SwipeTracker(360f, 1f, 180f)
        t.move(200f, 0f, false)
        assertEquals(reveal, t.restingOffset(), 0.01f)
        t.cancel()
        assertEquals(0f, t.restingOffset(), 0f)
        assertEquals(0f, t.offset, 0f)
        assertFalse(t.isSwipe)
    }

    // ---- each rule on its own: either one alone keeps a diagonal move from sliding a row ---------------------------

    @Test
    fun theSidewaysRuleAloneRefusesEveryMoveMoreThanAboutTwentyTwoDegreesOffTheHorizontal() {
        for (density in listOf(1f, 2f, 3f)) {
            var deg = 24.0
            while (deg <= 90.0) {
                val a = Math.toRadians(deg)
                val dx = (60.0 * cos(a)).toFloat() * density
                val dy = (60.0 * sin(a)).toFloat() * density
                assertEquals("at $deg degrees", Phase.SCROLL, SwipeIntent.decide(dx, dy, density))
                deg += 1.0
            }
        }
    }

    @Test
    fun theDriftRuleAloneRefusesEverySwipeEndingMoreThanAboutTwentyFiveDegreesOffTheHorizontal() {
        // a swipe that is decided early (sideways) and then ends at an angle: the row stays closed
        var deg = 25.0
        while (deg <= 89.0) {
            val a = Math.toRadians(deg)
            val dx = (300.0 * cos(a)).toFloat()
            val dy = (300.0 * sin(a)).toFloat()
            for (sign in listOf(1f, -1f)) {
                val t = SwipeTracker(360f, 1f, 180f)
                t.move(sign * 30f, 0f, false) // sideways: decided as a swipe
                t.move(sign * (dx - 30f), dy, false)
                assertEquals("at $deg degrees", 0f, t.restingOffset(), 0f)
            }
            deg += 1.0
        }
    }

    @Test
    fun aMoveAtThirtyDegreesFromTheHorizontalIsAScrollEvenWithShakyFingers() {
        // this is the case that a looser rule lets through when the noise tips the decision
        val rnd = Random(30L)
        repeat(500) {
            assertEquals(0f, play(line(250f, 30.0, 25, rnd, jitterDp = 2f, flip = rnd.nextBoolean()), 2f), 0f)
        }
    }

    // ---- the guarantee, with many gestures ---------------------------------------------------------------------

    @Test
    fun noScrollingGestureEverSlidesARow() {
        val rnd = Random(20261201L)
        val densities = floatArrayOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f)
        repeat(3000) {
            val density = densities[rnd.nextInt(densities.size)]
            // a finger that is meant to scroll: up to 62 degrees from vertical, which is 28 from the horizontal
            val fromVertical = (rnd.nextDouble() * 2 - 1) * 62.0
            val angleFromHorizontal = 90.0 - abs(fromVertical)
            val length = 30f + rnd.nextFloat() * 900f
            val steps = line(length, angleFromHorizontal, 6 + rnd.nextInt(40), rnd, jitterDp = 1.5f, flip = rnd.nextBoolean())
                .map { Pair(it.first, if (rnd.nextBoolean()) it.second else -it.second) }
            // the list begins to scroll only some of the time: the rules must hold without that help too
            val takenAfter = if (rnd.nextBoolean()) 3 + rnd.nextInt(5) else Int.MAX_VALUE
            // closed stays closed, and an open row stays open: a scroll changes nothing about the row
            val before = if (rnd.nextBoolean()) 0f else if (rnd.nextBoolean()) reveal else -reveal
            assertEquals("scroll #$it (angle $fromVertical, length $length, density $density) moved a row",
                before, play(steps, density, startXdp = 40f + rnd.nextFloat() * 280f, startOffsetDp = before, takenByOther = { i -> i >= takenAfter }), 0.01f)
        }
    }

    @Test
    fun everyDeliberateSwipeShowsTheButtonOnItsSide() {
        val rnd = Random(77L)
        val densities = floatArrayOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f)
        repeat(2000) {
            val density = densities[rnd.nextInt(densities.size)]
            val angle = (rnd.nextDouble() * 2 - 1) * 15.0 // within 15 degrees of the horizontal
            val length = 70f + rnd.nextFloat() * 200f
            val flip = rnd.nextBoolean()
            val steps = line(length, abs(angle), 8 + rnd.nextInt(20), rnd, jitterDp = 0.5f, flip = flip)
                .map { Pair(it.first, if (angle < 0) -it.second else it.second) }
            val rest = play(steps, density, startXdp = 60f + rnd.nextFloat() * 240f)
            assertEquals("swipe #$it (angle $angle, length $length, density $density)", if (flip) -reveal else reveal, rest, 0.01f)
        }
    }
}
