package com.rimpydroid.manager.core

import java.security.MessageDigest

/** One mod that has a newer version on the Workshop. */
data class PendingUpdate(val workshopId: Long, val name: String, val latest: String)

/**
 * What the daily update check says, and when. The check must not tell the same thing every day: once a set of updates
 * was announced it is quiet until the set changes (a mod was updated, or another one has a new version).
 * Pure logic, so it can be tested; the notification itself is in the service layer.
 */
object UpdateNotice {

    /** The mods of [result] that have an update, by name. */
    fun pending(mods: List<ModEntry>, result: Map<String, UpdateInfo>, held: Set<Long> = emptySet()): List<PendingUpdate> {
        val out = ArrayList<PendingUpdate>()
        for (m in mods) {
            val info = result[m.key] ?: continue
            if (info.state != UpdateState.UPDATE_AVAILABLE) continue
            val id = m.workshopId ?: continue
            if (id in held) continue
            val latest = info.item?.manifest ?: continue
            out.add(PendingUpdate(id, m.name, latest))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** The same set of updates gives the same text, whatever its order; a different set gives a different one. */
    fun signature(updates: Collection<PendingUpdate>): String {
        val text = updates.map { "${it.workshopId}:${it.latest}" }.sorted().joinToString(",")
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    /** Speak when there is something to say and it was not said before (for this very set). */
    fun shouldNotify(updates: Collection<PendingUpdate>, lastSignature: String?): Boolean =
        updates.isNotEmpty() && signature(updates) != lastSignature

    /** The names for the notification: the first few, and how many more there are. */
    fun headline(updates: List<PendingUpdate>, show: Int = 3): Pair<List<String>, Int> {
        val names = updates.map { it.name }
        return names.take(show) to (names.size - show).coerceAtLeast(0)
    }
}
