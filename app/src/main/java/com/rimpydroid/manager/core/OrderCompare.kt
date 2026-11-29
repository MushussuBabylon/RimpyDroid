package com.rimpydroid.manager.core

/** One mod in a load order that is compared: [key] says which mod it is (the same in every list), [name] is shown. */
data class CompareEntry(val key: String, val name: String)

/** A mod that is in both orders but not at the same place. [from] and [to] are its places (1 = first) in the first and in the second. */
data class OrderMove(val entry: CompareEntry, val from: Int, val to: Int)

/**
 * What differs between two load orders. [onlyFirst] and [onlySecond] are the mods only one of them has; [moved] are the
 * mods that both have but that sit differently relative to the others; [sameCount] is the number of mods in both that
 * keep their place relative to each other.
 */
data class OrderDiff(
    val onlyFirst: List<CompareEntry>,
    val onlySecond: List<CompareEntry>,
    val moved: List<OrderMove>,
    val sameCount: Int,
) {
    val identical: Boolean get() = onlyFirst.isEmpty() && onlySecond.isEmpty() && moved.isEmpty()
}

/** Compares two load orders. Pure. */
object OrderCompare {

    /**
     * The key of a mod across lists that know it by different things: its Workshop id when one is known (from the list
     * or from the installed mod with that package id), otherwise its package id.
     */
    fun keyOf(packageId: String, workshopId: Long?, installedByPackage: Map<String, ModEntry>): String {
        val pid = packageId.trim().lowercase()
        val ws = workshopId ?: installedByPackage[pid]?.workshopId
        return if (ws != null && ws > 0) "ws:$ws" else "pk:$pid"
    }

    /** The load order [active] (package ids) as entries. */
    fun fromActive(active: List<String>, installed: Collection<ModEntry>): List<CompareEntry> {
        val byPackage = packageIndex(installed)
        return active.filter { it.isNotBlank() }.map { id ->
            CompareEntry(keyOf(id, null, byPackage), byPackage[id.trim().lowercase()]?.name ?: id)
        }
    }

    /** The saved list [list] as entries. */
    fun fromList(list: ModList, installed: Collection<ModEntry>): List<CompareEntry> {
        val byPackage = packageIndex(installed)
        return list.entries.filter { it.id.isNotBlank() || it.workshopId != null }.map { e ->
            val mod = byPackage[e.id.trim().lowercase()]
            CompareEntry(keyOf(e.id, e.workshopId, byPackage), e.name?.takeIf { it.isNotBlank() } ?: mod?.name ?: e.id.ifBlank { "#" + e.workshopId })
        }
    }

    /** The mods of [record] in the order they would be applied, as entries. */
    fun fromCollection(record: CollectionRecord): List<CompareEntry> =
        CollectionOps.orderedMembers(record).map { m ->
            // a local mod is known by its package id in the load order, like any mod that has no Workshop id
            val key = when {
                !m.local -> "ws:" + m.id
                m.packageId.isNotEmpty() -> "pk:" + m.packageId
                else -> "loc:" + m.folder.lowercase()
            }
            CompareEntry(key, m.displayName)
        }

    private fun packageIndex(installed: Collection<ModEntry>): Map<String, ModEntry> {
        val out = HashMap<String, ModEntry>()
        for (m in installed) if (m.id.isNotEmpty()) out.putIfAbsent(m.id, m)
        return out
    }

    /** Core and the DLC left out of [entries] (a collection never has them, so they would only be noise). */
    fun withoutOfficial(entries: List<CompareEntry>): List<CompareEntry> =
        entries.filter { !(it.key.startsWith("pk:") && ModelOps.isOfficialId(it.key.removePrefix("pk:"))) }

    fun compare(first: List<CompareEntry>, second: List<CompareEntry>): OrderDiff {
        val a = first.distinctBy { it.key }
        val b = second.distinctBy { it.key }
        val posA = HashMap<String, Int>()
        for ((i, e) in a.withIndex()) posA[e.key] = i
        val posB = HashMap<String, Int>()
        for ((i, e) in b.withIndex()) posB[e.key] = i

        val onlyFirst = a.filter { it.key !in posB }
        val onlySecond = b.filter { it.key !in posA }

        // the mods both have, in the order of the first; the longest run of them that is in the same order in the
        // second keeps its place, every other one has moved
        val common = a.filter { it.key in posB }
        val seq = common.map { posB.getValue(it.key) }
        val keep = longestIncreasing(seq)
        val moved = ArrayList<OrderMove>()
        for ((i, e) in common.withIndex()) {
            if (i !in keep) moved.add(OrderMove(e, posA.getValue(e.key) + 1, posB.getValue(e.key) + 1))
        }
        moved.sortBy { it.to }
        return OrderDiff(onlyFirst, onlySecond, moved, keep.size)
    }

    /** The indexes of one longest strictly increasing subsequence of [seq]. */
    private fun longestIncreasing(seq: List<Int>): Set<Int> {
        if (seq.isEmpty()) return emptySet()
        val tails = ArrayList<Int>() // index in seq of the smallest tail of an increasing run of each length
        val prev = IntArray(seq.size) { -1 }
        for (i in seq.indices) {
            var lo = 0
            var hi = tails.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (seq[tails[mid]] < seq[i]) lo = mid + 1 else hi = mid
            }
            if (lo > 0) prev[i] = tails[lo - 1]
            if (lo == tails.size) tails.add(i) else tails[lo] = i
        }
        val out = HashSet<Int>()
        var k = tails.last()
        while (k >= 0) {
            out.add(k)
            k = prev[k]
        }
        return out
    }
}
