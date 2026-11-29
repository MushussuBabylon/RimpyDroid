package com.rimpydroid.manager.core

/**
 * The steps of undo and redo for the load order. Every change of the order is recorded with the list as it was before;
 * [undo] gives that list back and keeps the one it replaced for [redo]. A new change after an undo ends the redo
 * steps (as in every editor). In memory only: a restart starts a new history. Pure JVM.
 */
class LoadOrderHistory(private val limit: Int = DEFAULT_LIMIT) {

    private val undoSteps = ArrayList<List<String>>()
    private val redoSteps = ArrayList<List<String>>()

    val undoCount: Int get() = synchronized(this) { undoSteps.size }
    val redoCount: Int get() = synchronized(this) { redoSteps.size }
    val canUndo: Boolean get() = undoCount > 0
    val canRedo: Boolean get() = redoCount > 0

    /** Notes a change from [before] to [after]. A change that changes nothing is not a step. */
    @Synchronized
    fun record(before: List<String>, after: List<String>) {
        if (before == after) return
        undoSteps.add(before)
        while (undoSteps.size > limit) undoSteps.removeAt(0)
        redoSteps.clear()
    }

    /** The list to go back to from [current], or null when there is nothing to undo. [current] becomes a redo step. */
    @Synchronized
    fun undo(current: List<String>): List<String>? {
        while (undoSteps.isNotEmpty()) {
            val previous = undoSteps.removeAt(undoSteps.size - 1)
            // a step that equals what is there now (the list was changed in another way meanwhile) would do nothing
            if (previous == current) continue
            redoSteps.add(current)
            return previous
        }
        return null
    }

    /** The list to go forward to from [current], or null when there is nothing to redo. [current] becomes an undo step. */
    @Synchronized
    fun redo(current: List<String>): List<String>? {
        while (redoSteps.isNotEmpty()) {
            val next = redoSteps.removeAt(redoSteps.size - 1)
            if (next == current) continue
            undoSteps.add(current)
            return next
        }
        return null
    }

    @Synchronized
    fun clear() {
        undoSteps.clear()
        redoSteps.clear()
    }

    companion object {
        const val DEFAULT_LIMIT = 100
    }
}
