package com.rimpydroid.manager.core

/** How the lists of the Mods tab are put in order. */
enum class ModSort(val label: String) {
    /** The load order for enabled mods, the name for the others. */
    ORDER("Load order"),
    NAME("Name"),
    SIZE("Size"),
}

/** The size of the mods on the phone: the biggest ones, and the lists in order of size. Pure JVM. */
object ModSizes {

    /** The [n] biggest mods that are not Core or a DLC, biggest first, with their sizes; mods without a known size are left out. */
    fun biggest(mods: List<ModEntry>, sizes: Map<String, Long>, n: Int = 25): List<Pair<ModEntry, Long>> =
        mods.filter { !it.isOfficial }
            .mapNotNull { m -> sizes[m.key]?.takeIf { it > 0L }?.let { m to it } }
            .sortedWith(compareByDescending<Pair<ModEntry, Long>> { it.second }.thenBy { it.first.name.lowercase() })
            .take(n)

    /**
     * [rows] in the order [sort] asks for. [ModSort.ORDER] leaves them as they are. Rows without a known size come last
     * when sorting by size; equal sizes keep the order of [rows].
     * Only the display order is made: the rows (and so the load order they stand for) are not changed.
     */
    fun sortRows(rows: List<ModRow>, sizes: Map<String, Long>, sort: ModSort): List<ModRow> = when (sort) {
        ModSort.ORDER -> rows
        ModSort.NAME -> rows.sortedBy { it.name.lowercase() }
        ModSort.SIZE -> rows.sortedByDescending { r -> r.mod?.let { sizes[it.key] } ?: -1L }
    }

    /** The total of [sizes] for the mods in [mods]. */
    fun total(mods: Collection<ModEntry>, sizes: Map<String, Long>): Long = mods.sumOf { sizes[it.key] ?: 0L }
}
