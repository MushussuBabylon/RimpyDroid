package com.rimpydroid.manager.core

/** A mod that an undo or a redo would switch on or off. [place] (1 = first): where it is now (switched off) or will be (switched on). */
data class PreviewMod(val id: String, val name: String, val place: Int)

/** A mod that stays enabled but changes its place: [from] now, [to] after (1 = first). */
data class PreviewMove(val id: String, val name: String, val from: Int, val to: Int)

/**
 * What an undo or a redo would do to the load order, worked out beforehand: the mods it would switch on, the mods it would
 * switch off, and the mods that would change their place, with the places before and after. Only a description: making it
 * changes neither the load order nor the history.
 */
data class HistoryPreview(
    val enabled: List<PreviewMod>,
    val disabled: List<PreviewMod>,
    val moved: List<PreviewMove>,
    /** How many mods are enabled now, and how many would be. */
    val countBefore: Int,
    val countAfter: Int,
) {
    val isEmpty: Boolean get() = enabled.isEmpty() && disabled.isEmpty() && moved.isEmpty()
}

/** Describes what changes between two load orders. Pure JVM. */
object HistoryPreviews {

    private fun keyOf(id: String) = id.trim().lowercase()

    /**
     * The change from [current] to [target] (lists of package ids). [nameOf] gives the name to show for an id (the id itself
     * for a mod that is not installed). Neither list is changed.
     */
    fun describe(current: List<String>, target: List<String>, nameOf: (String) -> String): HistoryPreview {
        val a = current.filter { it.isNotBlank() }
        val b = target.filter { it.isNotBlank() }
        val first = a.map { CompareEntry(keyOf(it), it.trim()) }
        val second = b.map { CompareEntry(keyOf(it), it.trim()) }
        val diff = OrderCompare.compare(first, second)

        // places as the lists have them, with a repeated id counted at its first place (as the compare does)
        val placeNow = HashMap<String, Int>(a.size * 2)
        for ((i, id) in a.withIndex()) placeNow.putIfAbsent(keyOf(id), i + 1)
        val placeAfter = HashMap<String, Int>(b.size * 2)
        for ((i, id) in b.withIndex()) placeAfter.putIfAbsent(keyOf(id), i + 1)

        return HistoryPreview(
            enabled = diff.onlySecond.map { PreviewMod(it.name, nameOf(it.name), placeAfter[it.key] ?: 0) },
            disabled = diff.onlyFirst.map { PreviewMod(it.name, nameOf(it.name), placeNow[it.key] ?: 0) },
            moved = diff.moved.map { PreviewMove(it.entry.name, nameOf(it.entry.name), it.from, it.to) },
            countBefore = first.distinctBy { it.key }.size,
            countAfter = second.distinctBy { it.key }.size,
        )
    }
}

/**
 * How a finished undo or redo is put into words: the mod that it changed and what happened to it. With one change the
 * sentence says it ("Undo: Map Preview enabled"); with several it names the first and counts the others.
 */
class StepNote(val kind: Kind, val name: String, val more: Int) {
    enum class Kind { ENABLED, DISABLED, MOVED, SEVERAL }

    /** The sentence, in the language of the app now. [action] is the word of the button that was used (Undo or Redo). */
    fun text(action: String): String = when (kind) {
        Kind.ENABLED -> Msg.t("{0}: {1} enabled", action, name)
        Kind.DISABLED -> Msg.t("{0}: {1} disabled", action, name)
        Kind.MOVED -> Msg.t("{0}: {1} moved", action, name)
        Kind.SEVERAL -> Msg.t("{0}: {1} and {2} more changed", action, name, more)
    }
}

/**
 * What a step of the history changed, as a [StepNote]; null when it changed nothing that can be named (the caller then uses
 * a general sentence). The first mod named is the first one switched on, else the first one switched off, else the first one
 * that moved.
 */
fun HistoryPreview.toStepNote(): StepNote? {
    val total = enabled.size + disabled.size + moved.size
    if (total == 0) return null
    if (total > 1) {
        val name = enabled.firstOrNull()?.name ?: disabled.firstOrNull()?.name ?: moved.first().name
        return StepNote(StepNote.Kind.SEVERAL, name, total - 1)
    }
    return when {
        enabled.isNotEmpty() -> StepNote(StepNote.Kind.ENABLED, enabled[0].name, 0)
        disabled.isNotEmpty() -> StepNote(StepNote.Kind.DISABLED, disabled[0].name, 0)
        else -> StepNote(StepNote.Kind.MOVED, moved[0].name, 0)
    }
}
