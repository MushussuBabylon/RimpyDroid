package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The preview of an undo or a redo: it says what would change, and changes nothing itself. */
class HistoryPreviewTests {

    private fun name(id: String) = id.uppercase()

    private fun describe(now: List<String>, after: List<String>) = HistoryPreviews.describe(now, after, ::name)

    // ---- peeking at the history ------------------------------------------------------------------------------------

    private fun history3(): LoadOrderHistory {
        val h = LoadOrderHistory()
        h.record(listOf("a"), listOf("a", "b"))
        h.record(listOf("a", "b"), listOf("a", "b", "c"))
        h.record(listOf("a", "b", "c"), listOf("c", "a", "b"))
        return h
    }

    @Test
    fun peekUndoGivesWhatUndoWouldGive() {
        val h = history3()
        val now = listOf("c", "a", "b")
        assertEquals(listOf("a", "b", "c"), h.peekUndo(now))
        assertEquals(listOf("a", "b", "c"), h.undo(now))
    }

    @Test
    fun peekRedoGivesWhatRedoWouldGive() {
        val h = history3()
        val undone = h.undo(listOf("c", "a", "b"))!!
        assertEquals(listOf("c", "a", "b"), h.peekRedo(undone))
        assertEquals(listOf("c", "a", "b"), h.redo(undone))
    }

    @Test
    fun peekingChangesNeitherTheCountsNorTheNextSteps() {
        val h = history3()
        val now = listOf("c", "a", "b")
        repeat(25) {
            h.peekUndo(now)
            h.peekRedo(now)
        }
        assertEquals(3, h.undoCount)
        assertEquals(0, h.redoCount)
        // the steps come out in the same order as if nothing had been peeked at
        assertEquals(listOf("a", "b", "c"), h.undo(now))
        assertEquals(listOf("a", "b"), h.undo(listOf("a", "b", "c")))
        assertEquals(listOf("a"), h.undo(listOf("a", "b")))
        assertNull(h.undo(listOf("a")))
    }

    @Test
    fun peekingDoesNotEndTheRedoSteps() {
        val h = history3()
        h.undo(listOf("c", "a", "b"))
        val redoBefore = h.redoCount
        h.peekUndo(listOf("a", "b", "c"))
        h.peekRedo(listOf("a", "b", "c"))
        assertEquals(redoBefore, h.redoCount)
        assertTrue(h.canRedo)
    }

    @Test
    fun nothingToPeekAtIsNull() {
        val h = LoadOrderHistory()
        assertNull(h.peekUndo(listOf("a")))
        assertNull(h.peekRedo(listOf("a")))
    }

    @Test
    fun aStepThatWouldDoNothingIsPassedOverButNotRemovedByPeeking() {
        val h = LoadOrderHistory()
        h.record(listOf("x"), listOf("x", "y"))
        h.record(listOf("x", "y"), listOf("y"))
        // the list was changed in another way meanwhile and now equals the newest step
        val current = listOf("x", "y")
        assertEquals(listOf("x"), h.peekUndo(current))
        assertEquals(2, h.undoCount) // still both there
        assertEquals(listOf("x"), h.undo(current)) // and undo does the same as the peek said
    }

    @Test
    fun theListsGivenToThePeekAreNotChanged() {
        val h = history3()
        val now = mutableListOf("c", "a", "b")
        val copy = now.toList()
        val peeked = h.peekUndo(now)
        assertNotNull(peeked)
        assertEquals(copy, now)
    }

    // ---- the description of a change ---------------------------------------------------------------------------------

    @Test
    fun aModThatWouldBeSwitchedOnIsListedWithItsPlace() {
        val d = describe(listOf("core", "a"), listOf("core", "a", "b"))
        assertEquals(listOf(PreviewMod("b", "B", 3)), d.enabled)
        assertTrue(d.disabled.isEmpty())
        assertTrue(d.moved.isEmpty())
        assertEquals(2, d.countBefore)
        assertEquals(3, d.countAfter)
    }

    @Test
    fun aModThatWouldBeSwitchedOffIsListedWithThePlaceItHasNow() {
        val d = describe(listOf("core", "a", "b"), listOf("core", "b"))
        assertEquals(listOf(PreviewMod("a", "A", 2)), d.disabled)
        assertTrue(d.enabled.isEmpty())
        assertTrue(d.moved.isEmpty())
    }

    @Test
    fun aModThatWouldMoveIsListedWithBothPlaces() {
        val d = describe(listOf("a", "b", "c", "d", "e"), listOf("a", "c", "d", "e", "b"))
        assertEquals(listOf(PreviewMove("b", "B", 2, 5)), d.moved)
        assertTrue(d.enabled.isEmpty())
        assertTrue(d.disabled.isEmpty())
    }

    @Test
    fun aMixedChangeIsSplitIntoItsKinds() {
        val d = describe(listOf("core", "a", "b", "c"), listOf("core", "c", "b", "x"))
        assertEquals(listOf("A"), d.disabled.map { it.name })
        assertEquals(listOf("X"), d.enabled.map { it.name })
        assertEquals(4, d.enabled.single().place) // x is the fourth of the list after the change
        assertTrue(d.moved.isNotEmpty())
        // every mod that is in both and not moved keeps its relative place
        assertEquals(4, d.countBefore)
        assertEquals(4, d.countAfter)
    }

    @Test
    fun sameListsMeanNothingWouldChange() {
        assertTrue(describe(listOf("a", "b"), listOf("a", "b")).isEmpty)
        assertTrue(describe(emptyList(), emptyList()).isEmpty)
    }

    @Test
    fun capitalsAndBlanksDoNotMakeADifference() {
        val d = describe(listOf("Core", " A "), listOf("core", "a", ""))
        assertTrue(d.isEmpty)
    }

    @Test
    fun theNameComesFromTheCallerAndFallsBackToTheId() {
        val d = HistoryPreviews.describe(listOf("known.mod"), listOf("known.mod", "unknown.mod")) { id -> if (id == "known.mod") "Known" else id }
        assertEquals("unknown.mod", d.enabled.single().name)
        val e = HistoryPreviews.describe(listOf("known.mod", "z"), listOf("z")) { id -> if (id == "known.mod") "Known" else id }
        assertEquals("Known", e.disabled.single().name)
    }

    @Test
    fun describingChangesNeitherList() {
        val now = mutableListOf("a", "b", "c")
        val after = mutableListOf("c", "a", "x")
        val n = now.toList()
        val t = after.toList()
        describe(now, after)
        assertEquals(n, now)
        assertEquals(t, after)
    }

    @Test
    fun theLookOfThePreviewIsWhatTheUndoThenDoes() {
        // the real thing: make changes, look, undo, and compare what was shown with what happened
        val h = LoadOrderHistory()
        var list = listOf("core", "a", "b", "c", "d")
        fun change(to: List<String>) {
            h.record(list, to)
            list = to
        }
        change(listOf("core", "a", "b", "c", "d", "e")) // enabled e
        change(listOf("core", "b", "c", "d", "e")) // disabled a
        change(listOf("core", "e", "b", "c", "d")) // moved e

        val target = h.peekUndo(list)!!
        val shown = describe(list, target)
        val undoneCount = h.undoCount
        // looking did not use up a step
        assertEquals(3, undoneCount)

        val actual = h.undo(list)!!
        assertEquals(target, actual)
        // and what the preview said is what a comparison of the real before and after says
        val real = describe(list, actual)
        assertEquals(real, shown)
        assertEquals(listOf("E"), shown.moved.map { it.name })
        assertEquals(PreviewMove("e", "E", 2, 5), shown.moved.single())
    }

    @Test
    fun aHugeChangeIsDescribedCompletelyAndQuickly() {
        val now = (1..30_000).map { "m$it" }
        val after = now.drop(5_000).shuffled(java.util.Random(3)) + (1..2_000).map { "new$it" }
        val t = System.nanoTime()
        val d = describe(now, after)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertEquals(5_000, d.disabled.size)
        assertEquals(2_000, d.enabled.size)
        assertTrue(d.moved.size in 1..25_000) // the mods that both lists have: some keep their order, the others are listed
        assertEquals(now.size, d.countBefore)
        assertEquals(after.size, d.countAfter)
        assertTrue("took $ms ms", ms < 5_000)
        assertFalse(d.isEmpty)
    }
}
