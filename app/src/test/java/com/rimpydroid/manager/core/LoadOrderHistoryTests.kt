package com.rimpydroid.manager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Undo and redo of the load order, and moving several mods at once. Pure JVM. */
class LoadOrderHistoryTests {

    private val a = listOf("core")
    private val b = listOf("core", "x")
    private val c = listOf("core", "x", "y")

    @Test
    fun undoGoesBackStepByStepAndRedoForward() {
        val h = LoadOrderHistory()
        h.record(a, b)
        h.record(b, c)
        assertEquals(b, h.undo(c))
        assertEquals(a, h.undo(b))
        assertNull(h.undo(a))
        assertEquals(b, h.redo(a))
        assertEquals(c, h.redo(b))
        assertNull(h.redo(c))
    }

    @Test
    fun aNewChangeAfterUndoEndsTheRedoSteps() {
        val h = LoadOrderHistory()
        h.record(a, b)
        h.record(b, c)
        h.undo(c)
        assertTrue(h.canRedo)
        h.record(b, listOf("core", "z"))
        assertFalse(h.canRedo)
    }

    @Test
    fun aChangeThatChangesNothingIsNotAStep() {
        val h = LoadOrderHistory()
        h.record(a, a)
        assertFalse(h.canUndo)
    }

    @Test
    fun theHistoryIsLimited() {
        val h = LoadOrderHistory(limit = 3)
        for (i in 0 until 10) h.record(listOf("m$i"), listOf("m${i + 1}"))
        assertEquals(3, h.undoCount)
        assertEquals(listOf("m9"), h.undo(listOf("m10")))
        assertEquals(listOf("m8"), h.undo(listOf("m9")))
        assertEquals(listOf("m7"), h.undo(listOf("m8")))
        assertNull(h.undo(listOf("m7")))
    }

    @Test
    fun aStepThatWouldChangeNothingIsSkipped() {
        val h = LoadOrderHistory()
        h.record(a, b)
        h.record(b, c)
        // the list was put back to b in another way: the step "back to b" would do nothing
        assertEquals(a, h.undo(b))
    }

    @Test
    fun clearForgetsEverything() {
        val h = LoadOrderHistory()
        h.record(a, b)
        h.undo(b)
        h.clear()
        assertFalse(h.canUndo)
        assertFalse(h.canRedo)
    }

    @Test
    fun aGroupGoesToTheTopOrBottomInItsOwnOrder() {
        val list = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("b", "d", "a", "c", "e"), ActiveListOps.moveGroupToEdge(list, listOf("d", "b"), top = true))
        assertEquals(listOf("a", "c", "e", "b", "d"), ActiveListOps.moveGroupToEdge(list, listOf("d", "b"), top = false))
        assertEquals(list, ActiveListOps.moveGroupToEdge(list, listOf("zzz"), top = true))
        assertEquals(listOf("b", "a", "c"), ActiveListOps.moveGroupToEdge(listOf("a", "b", "c"), listOf(" B "), top = true))
    }

    @Test
    fun aGroupMovesNextToAnAnchor() {
        val list = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("a", "c", "b", "e", "d"), ActiveListOps.moveGroupNextTo(list, listOf("e", "b"), "c", after = true))
        assertEquals(listOf("b", "e", "a", "c", "d"), ActiveListOps.moveGroupNextTo(list, listOf("e", "b"), "a", after = false))
        // the anchor is one of the moved mods, or is not in the list: nothing happens
        assertEquals(list, ActiveListOps.moveGroupNextTo(list, listOf("b", "c"), "c", after = true))
        assertEquals(list, ActiveListOps.moveGroupNextTo(list, listOf("b"), "nope", after = true))
    }
}
