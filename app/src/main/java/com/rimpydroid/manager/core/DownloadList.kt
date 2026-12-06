package com.rimpydroid.manager.core

/**
 * The list of Workshop mods that were marked with the "+" while browsing Steam, to be downloaded together when the person
 * presses Download. A mod is on it at most once, in the order it was added. The list is a plain `List<Long>` that is never
 * changed in place (the screen keeps it in a state flow): every function here gives a new list, or the same one when
 * nothing changes. Pure JVM.
 */
object DownloadList {

    /**
     * The most mods the list holds. A person does not tick more than that by hand, and a limit keeps a page that misbehaves
     * (or a very long session of browsing) from growing the list, and the lookup that follows, without end.
     */
    const val MAX = 100

    /** Whether [id] is something that can be on the list: a Workshop id is a positive number. */
    fun valid(id: Long): Boolean = id > 0

    /** [list] with [id] at the end, or [list] itself when it is not a valid id, is on the list already or the list is full. */
    fun add(list: List<Long>, id: Long): List<Long> {
        if (!valid(id) || list.size >= MAX || id in list) return list
        return list + id
    }

    /** [list] without [id], or [list] itself when it was not on it. */
    fun remove(list: List<Long>, id: Long): List<Long> = if (id in list) list.filter { it != id } else list

    /** The list after the "+" of [id] was tapped: off the list when it was on it, on the list when it was not. */
    fun toggle(list: List<Long>, id: Long): List<Long> = if (id in list) remove(list, id) else add(list, id)

    /** Whether no other mod can be added. */
    fun isFull(list: List<Long>): Boolean = list.size >= MAX

    /**
     * What Download downloads: the mods of the list, and the mod whose page is open ([open], null when no page of a mod is
     * open). A mod that is both is downloaded once. The order is the order of the list, with the open mod last.
     */
    fun toDownload(list: List<Long>, open: Long?): List<Long> {
        val ids = LinkedHashSet<Long>()
        for (id in list) if (valid(id)) ids.add(id)
        if (open != null && valid(open)) ids.add(open)
        return ids.toList()
    }

    /**
     * The list after mods that were taken from it could not be handed over after all (Steam could not be reached): [back]
     * first, in their order, then whatever was added meanwhile, up to [MAX]. Nothing is lost and nothing is on it twice.
     */
    fun restore(list: List<Long>, back: List<Long>): List<Long> {
        val ids = LinkedHashSet<Long>()
        for (id in back) if (valid(id) && ids.size < MAX) ids.add(id)
        for (id in list) if (valid(id) && ids.size < MAX) ids.add(id)
        return ids.toList()
    }

    /** The list as a piece of script for the page: `[1,2,3]`. Only numbers go into it, so nothing from outside is ever written out. */
    fun toScriptArray(list: List<Long>): String = list.filter { valid(it) }.joinToString(prefix = "[", postfix = "]", separator = ",")
}
