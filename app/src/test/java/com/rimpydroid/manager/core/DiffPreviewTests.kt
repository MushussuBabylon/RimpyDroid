package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The compare dialog shows a preview of a long list and all of it on request, and never loses a line or a count. */
class DiffPreviewTests {

    private fun entries(prefix: String, range: IntRange) = range.map { CompareEntry("pk:$prefix$it", "$prefix$it") }

    @Test
    fun aShortListHasNoButtonAndShowsEverything() {
        for (total in 0..DiffPreview.PREVIEW_LINES) {
            assertFalse("total=$total", DiffPreview.needsToggle(total))
            assertEquals(total, DiffPreview.visibleCount(total, expanded = false))
            assertEquals(total, DiffPreview.visibleCount(total, expanded = true))
            assertEquals(0, DiffPreview.hiddenCount(total, expanded = false))
        }
    }

    @Test
    fun aLongListShowsThePreviewWhileClosedAndAllOfItWhenOpen() {
        for (total in listOf(41, 42, 100, 1_000, 123_456)) {
            assertTrue(DiffPreview.needsToggle(total))
            assertEquals(DiffPreview.PREVIEW_LINES, DiffPreview.visibleCount(total, expanded = false))
            assertEquals(total - DiffPreview.PREVIEW_LINES, DiffPreview.hiddenCount(total, expanded = false))
            assertEquals(total, DiffPreview.visibleCount(total, expanded = true))
            assertEquals(0, DiffPreview.hiddenCount(total, expanded = true))
        }
    }

    @Test
    fun theShownAndTheHeldBackLinesAlwaysAddUpToTheRealCount() {
        for (total in 0..300) for (open in listOf(false, true)) {
            assertEquals("total=$total open=$open", total, DiffPreview.visibleCount(total, open) + DiffPreview.hiddenCount(total, open))
        }
    }

    @Test
    fun theBoundaryIsExactlyThePreviewSize() {
        val n = DiffPreview.PREVIEW_LINES
        assertFalse(DiffPreview.needsToggle(n))
        assertTrue(DiffPreview.needsToggle(n + 1))
        assertEquals(n + 1, DiffPreview.visibleCount(n + 1, expanded = true))
        assertEquals(n, DiffPreview.visibleCount(n + 1, expanded = false))
    }

    @Test
    fun anEmptyOrNegativeListShowsNothingAndTakesNoItems() {
        assertEquals(0, DiffPreview.visibleCount(0, true))
        assertEquals(0, DiffPreview.visibleCount(-5, true))
        assertEquals(0, DiffPreview.itemCount(0, false))
        assertEquals(0, DiffPreview.itemCount(0, true))
        assertEquals(0, DiffPreview.hiddenCount(-3, false))
    }

    @Test
    fun theItemCountIsTheHeadingTheLinesAndTheButton() {
        assertEquals(1 + 7, DiffPreview.itemCount(7, expanded = false)) // heading + 7 lines, no button
        assertEquals(1 + 40 + 1, DiffPreview.itemCount(500, expanded = false)) // heading + preview + "Show all"
        assertEquals(1 + 500 + 1, DiffPreview.itemCount(500, expanded = true)) // heading + all + "Show less"
    }

    @Test
    fun aDifferentPreviewSizeIsHonoured() {
        assertEquals(3, DiffPreview.visibleCount(10, expanded = false, preview = 3))
        assertEquals(10, DiffPreview.visibleCount(10, expanded = true, preview = 3))
        assertFalse(DiffPreview.needsToggle(3, preview = 3))
        assertTrue(DiffPreview.needsToggle(4, preview = 3))
    }

    // ---- the comparison itself must hand over every difference, not a cut-off one ---------------------------------

    @Test
    fun aComparisonKeepsEveryDifferenceOfAHugeListAndTheCountsAreExact() {
        // 3,000 only in the first, 2,500 only in the second, 4,000 shared; the shared ones in the opposite order
        val shared = entries("s", 1..4_000)
        val first = entries("a", 1..3_000) + shared
        val second = entries("b", 1..2_500) + shared.reversed()
        val d = OrderCompare.compare(first, second)
        assertEquals(3_000, d.onlyFirst.size)
        assertEquals(2_500, d.onlySecond.size)
        // a reversed run keeps one mod in place; every other one has moved
        assertEquals(3_999, d.moved.size)
        assertEquals(1, d.sameCount)
        // nothing is lost: each list holds every name once, in a sensible order
        assertEquals(entries("a", 1..3_000).map { it.name }, d.onlyFirst.map { it.name })
        assertEquals(entries("b", 1..2_500).map { it.name }, d.onlySecond.map { it.name })
        assertEquals(3_999, d.moved.map { it.entry.key }.toSet().size)
        // and the dialog's numbers for them
        assertEquals(40, DiffPreview.visibleCount(d.onlyFirst.size, false))
        assertEquals(3_000, DiffPreview.visibleCount(d.onlyFirst.size, true))
        assertEquals(3_999, DiffPreview.visibleCount(d.moved.size, true))
    }

    @Test
    fun everyModOfBothListsIsAccountedForExactlyOnce() {
        val first = entries("m", 1..1_000)
        val second = (entries("m", 301..1_000).shuffled(java.util.Random(7)) + entries("n", 1..50))
        val d = OrderCompare.compare(first, second)
        assertEquals(300, d.onlyFirst.size)
        assertEquals(50, d.onlySecond.size)
        // the mods both have are either "the same" or "moved"
        assertEquals(700, d.sameCount + d.moved.size)
        // the moved ones are reported with their real places (1 = first) in both lists
        val posFirst = first.withIndex().associate { it.value.key to it.index + 1 }
        val posSecond = second.withIndex().associate { it.value.key to it.index + 1 }
        for (m in d.moved) {
            assertEquals(posFirst[m.entry.key], m.from)
            assertEquals(posSecond[m.entry.key], m.to)
        }
    }

    @Test
    fun aHugeComparisonIsFast() {
        val first = entries("x", 1..50_000)
        val second = entries("x", 1..50_000).shuffled(java.util.Random(1))
        val t = System.nanoTime()
        val d = OrderCompare.compare(first, second)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(50_000, d.sameCount + d.moved.size)
        assertTrue("took $ms ms", ms < 5_000)
    }
}
