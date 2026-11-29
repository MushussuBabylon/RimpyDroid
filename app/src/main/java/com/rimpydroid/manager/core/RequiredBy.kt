package com.rimpydroid.manager.core

/** A mod that needs another one, and whether it is enabled. */
class Dependent(val mod: ModEntry, val active: Boolean)

/**
 * "Required by": which mods need a mod. A dependency can be met by an alternative package id (see
 * [ModDependency.alternatives]), so a mod is only left without what it needs when none of the ways to meet the
 * dependency remains. Core and the DLC are left out: they come with the game. Pure JVM.
 */
object RequiredBy {

    private fun needs(m: ModEntry, id: String): Boolean =
        m.meta.dependencies.any { d -> id in d.allIds }

    /**
     * Every installed mod that lists [id] (as the mod itself or as an alternative) among its dependencies, enabled ones
     * first, each group by name. A mod is not its own dependent.
     */
    fun dependentsOf(id: String, mods: List<ModEntry>, active: Collection<String>): List<Dependent> {
        val k = ActiveListOps.key(id)
        if (k.isEmpty()) return emptyList()
        val activeSet = active.map { ActiveListOps.key(it) }.toSet()
        val out = ArrayList<Dependent>()
        val seen = HashSet<String>()
        for (m in mods) {
            if (m.id == k || m.id.isEmpty()) continue
            if (!needs(m, k)) continue
            if (!seen.add(m.key)) continue
            out.add(Dependent(m, m.id in activeSet))
        }
        return out.sortedWith(compareByDescending<Dependent> { it.active }.thenBy { it.mod.name.lowercase() })
    }

    /**
     * The enabled mods that would be left without something they need if the package ids [removed] were no longer
     * available: those that need one of them directly, then the ones that need those, and so on. [mods] are the mods
     * that remain installed (for a delete: without the ones that are deleted). The ids in [removed] themselves are not
     * in the result. The answer follows the order of [active].
     */
    fun brokenBy(removed: Collection<String>, mods: List<ModEntry>, active: List<String>): List<ModEntry> {
        val gone = HashSet<String>()
        for (r in removed) {
            val k = ActiveListOps.key(r)
            if (k.isNotEmpty()) gone.add(k)
        }
        if (gone.isEmpty()) return emptyList()
        val index = ModIndex(mods)
        val activeIds = ActiveListOps.normalize(active)
        val initiallyGone = HashSet(gone)
        val broken = LinkedHashSet<String>()

        var changed = true
        var rounds = 0
        while (changed && rounds < 100) {
            changed = false
            rounds++
            val stillActive = HashSet<String>()
            for (a in activeIds) if (a !in gone) stillActive.add(a)
            for (id in activeIds) {
                if (id in gone) continue
                val m = index[id] ?: continue
                for (d in m.meta.dependencies) {
                    val ids = d.allIds.map { ActiveListOps.key(it) }
                    if (ids.any { ModelOps.isOfficialId(it) }) continue
                    // met by something that stays: fine; not met by anything that was there before: not this change's doing
                    if (ids.any { it in stillActive }) continue
                    if (ids.none { it in gone }) continue
                    // it counts only when one of the ways to meet it was enabled before the change
                    if (ids.none { it in activeIds }) continue
                    gone.add(id)
                    broken.add(id)
                    changed = true
                    break
                }
            }
        }
        broken.removeAll(initiallyGone)
        return activeIds.filter { it in broken }.mapNotNull { index[it] }
    }
}
