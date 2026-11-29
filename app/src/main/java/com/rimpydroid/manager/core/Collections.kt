package com.rimpydroid.manager.core

import java.io.File

/**
 * The id that a mod from outside the Workshop (one the person put in the Mods folder, or got from GitHub) has in a
 * collection. Such a mod has no Workshop id, so its folder name is its id: the number is made from the name, it is
 * negative (a Workshop id is positive), and it is the same on every phone and in every run, so that a collection that
 * is shared or restored finds the mod again. It is never 0 and never [Long.MIN_VALUE] (the "no collection" marker).
 */
object LocalIds {

    fun of(folder: String): Long {
        // FNV-1a, 64 bits, over the lower-case name: the folder "MyMod" and "mymod" are the same mod on a phone
        var h = -3750763034362895579L // 0xcbf29ce484222325
        for (b in folder.trim().lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8)) {
            h = (h xor (b.toLong() and 0xff)) * 1099511628211L
        }
        val id = h or Long.MIN_VALUE
        return if (id == Long.MIN_VALUE) id + 1 else id
    }
}

/**
 * A mod of a collection. A Workshop mod is known by its Workshop [id] and has the title it had when the collection was
 * last read. A mod from outside the Workshop (a local mod) is known by its [folder] name: its [id] is [LocalIds.of] that
 * name, and [packageId] (when the mod has one) is what the load order knows it by.
 */
data class CollectionMember(val id: Long, val title: String, val folder: String = "", val packageId: String = "") {

    /** True for a mod that does not come from the Workshop. */
    val local: Boolean get() = folder.isNotEmpty()

    /** True when the id fits the kind of mod: a Workshop id is positive, a local mod's id is the one made from its folder. */
    val valid: Boolean get() = if (local) id == LocalIds.of(folder) else id > 0

    /** What to call the mod when it has no title. */
    val displayName: String get() = title.ifBlank { folder.ifEmpty { "#$id" } }

    companion object {
        /** The member for a mod from outside the Workshop that sits in [folder]. */
        fun local(folder: String, title: String, packageId: String = ""): CollectionMember =
            CollectionMember(LocalIds.of(folder), title, folder, packageId.trim().lowercase())
    }
}

/**
 * A collection, kept as one unit so that it can be updated, applied or deleted on its own. It is either a Workshop
 * collection that was downloaded (or added by its link), or one of the person's own ([own]). [members] are its mods,
 * nested collections already unfolded.
 *
 * The id of a Workshop collection is its Workshop id. The id of an own collection is negative, so that the two kinds
 * never meet and nothing mistakes an own collection for something that can be read from Steam.
 *
 * [order] remembers the load order the person arranged for this collection: Workshop ids, the mod that loads first at
 * the front. It may be empty, or leave out mods that were added later; see [CollectionOps.orderedMembers].
 */
data class CollectionRecord(
    val id: Long,
    val title: String,
    val members: List<CollectionMember>,
    val addedAt: Long,
    val updatedAt: Long,
    val order: List<Long> = emptyList(),
) {
    val own: Boolean get() = id < 0
    val memberIds: List<Long> get() = members.map { it.id }

    /** The page of the collection on the Workshop; an own collection has none. */
    val url: String get() = if (own) "" else "https://steamcommunity.com/sharedfiles/filedetails/?id=$id"
}

/** How a collection stands against what is on the phone. */
data class CollectionStatus(val total: Int, val installed: Int, val active: Int, val updates: Int) {
    val missing: Int get() = total - installed
}

/** What changed in a collection since it was last read. */
data class CollectionDiff(val added: List<CollectionMember>, val removed: List<CollectionMember>) {
    val isEmpty: Boolean get() = added.isEmpty() && removed.isEmpty()
}

object CollectionCodec {

    const val FORMAT = "rimpydroid-collection"

    fun toJson(r: CollectionRecord): String {
        val root = LinkedHashMap<String, Any?>()
        root["format"] = FORMAT
        root["version"] = 1
        root["id"] = r.id.toString()
        root["title"] = r.title
        root["addedAt"] = r.addedAt
        root["updatedAt"] = r.updatedAt
        if (r.order.isNotEmpty()) root["order"] = r.order.map { it.toString() }
        val mods = ArrayList<Any?>()
        for (m in r.members) {
            val o = LinkedHashMap<String, Any?>()
            o["id"] = m.id.toString()
            if (m.title.isNotBlank()) o["title"] = m.title
            if (m.local) {
                // a mod from outside the Workshop: its folder name is what it is known by
                o["local"] = m.folder
                if (m.packageId.isNotEmpty()) o["package"] = m.packageId
            }
            mods.add(o)
        }
        root["mods"] = mods
        return Json.stringify(root, pretty = true)
    }

    fun fromJson(text: String): CollectionRecord? {
        val root = Json.parseOrNull(text).asObj() ?: return null
        val id = root["id"].asLong()?.takeIf { it != 0L } ?: return null
        val mods = root["mods"].asArr() ?: return null
        val members = ArrayList<CollectionMember>()
        val seen = HashSet<Long>()
        for (m in mods) {
            val o = m.asObj() ?: continue
            val title = o["title"].asStr().orEmpty()
            val folder = o["local"].asStr()?.trim()?.takeIf { it.isNotEmpty() }
            val member = if (folder != null) {
                // the id is made from the folder name again, so it is right whatever was written
                CollectionMember.local(folder, title, o["package"].asStr().orEmpty())
            } else {
                CollectionMember(o["id"].asLong()?.takeIf { it > 0 } ?: continue, title)
            }
            if (seen.add(member.id)) members.add(member)
        }
        val title = root["title"].asStr()?.takeIf { it.isNotBlank() } ?: id.toString()
        val locals = members.filter { it.local }.map { it.id }.toHashSet()
        val order = ArrayList<Long>()
        for (o in root["order"].asArr().orEmpty()) {
            val v = o.asLong()?.takeIf { it > 0 || it in locals } ?: continue
            if (v !in order) order.add(v)
        }
        return CollectionRecord(id, title, members, root["addedAt"].asLong() ?: 0L, root["updatedAt"].asLong() ?: 0L, order)
    }
}

/** The collections that were downloaded, one JSON file each, named by the id of the collection. */
class CollectionStore(private val dir: File) {

    /** Every collection, the most recently updated first. The same collection is never listed twice. */
    fun all(): List<CollectionRecord> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        val byId = LinkedHashMap<Long, CollectionRecord>()
        for (f in files) {
            val text = FileUtil.readTextOrNull(f, 8 * 1024 * 1024) ?: continue
            val record = CollectionCodec.fromJson(text) ?: continue
            // a copied file holds the same collection again: the screen keys its rows by the id, so keep one
            val before = byId[record.id]
            if (before == null || record.updatedAt > before.updatedAt) byId[record.id] = record
        }
        return byId.values.sortedWith(compareByDescending<CollectionRecord> { it.updatedAt }.thenBy { it.title.lowercase() })
    }

    fun get(id: Long): CollectionRecord? {
        val text = FileUtil.readTextOrNull(fileFor(id), 8 * 1024 * 1024) ?: return null
        return CollectionCodec.fromJson(text)
    }

    fun save(record: CollectionRecord) {
        if (!dir.exists()) dir.mkdirs()
        FileUtil.writeTextAtomic(fileFor(record.id), CollectionCodec.toJson(record))
    }

    fun delete(id: Long): Boolean {
        val f = fileFor(id)
        return !f.exists() || f.delete()
    }

    private fun fileFor(id: Long): File = File(dir, "$id.json")
}

object CollectionOps {

    /** How [record] stands: [installed] maps Workshop ids to the mods on disk, [activeIds] is the load order. */
    fun status(
        record: CollectionRecord,
        installed: Map<Long, ModEntry>,
        activeIds: Set<String>,
        updateAvailable: (ModEntry) -> Boolean,
    ): CollectionStatus {
        var have = 0
        var active = 0
        var updates = 0
        for (m in record.members) {
            val mod = installed[m.id] ?: continue
            have++
            if (mod.id.isNotEmpty() && mod.id in activeIds) active++
            if (updateAvailable(mod)) updates++
        }
        return CollectionStatus(record.members.size, have, active, updates)
    }

    /** The mods of [record] that no other collection of [others] has as well: they go with it when it is deleted. */
    fun exclusiveMembers(record: CollectionRecord, others: Collection<CollectionRecord>): List<Long> {
        val shared = HashSet<Long>()
        for (o in others) {
            if (o.id != record.id) shared.addAll(o.memberIds)
        }
        return record.memberIds.filter { it !in shared }
    }

    /** What [fresh] has that [old] did not have, and what it no longer has. */
    fun diff(old: CollectionRecord, fresh: List<CollectionMember>): CollectionDiff {
        val before = old.memberIds.toSet()
        val after = fresh.map { it.id }.toSet()
        return CollectionDiff(
            added = fresh.filter { it.id !in before },
            removed = old.members.filter { it.id !in after },
        )
    }

    /**
     * The mods of [record] in the order to apply them: the order the person arranged for it (see [rememberOrder]) first,
     * then the mods that order does not mention (added later), in the order of the collection.
     */
    fun orderedMembers(record: CollectionRecord): List<CollectionMember> {
        if (record.order.isEmpty()) return record.members
        val byId = record.members.associateBy { it.id }
        val out = ArrayList<CollectionMember>(record.members.size)
        val placed = HashSet<Long>()
        for (id in record.order) {
            val m = byId[id] ?: continue
            if (placed.add(id)) out.add(m)
        }
        for (m in record.members) {
            if (placed.add(m.id)) out.add(m)
        }
        return out
    }

    /** True when the person arranged an order for [record] (at least one of its mods is in it). */
    fun hasSavedOrder(record: CollectionRecord): Boolean {
        val ids = record.memberIds.toSet()
        return record.order.any { it in ids }
    }

    /**
     * [record] as a list that [ListApplier] can apply, in the order to apply them: a Workshop mod by its Workshop id, a
     * local mod by its package id (or by its name when it has none).
     */
    fun asList(record: CollectionRecord): ModList = ModList(
        record.title,
        orderedMembers(record).map { m ->
            if (m.local) ListEntry(m.packageId, m.displayName, null) else ListEntry("", m.title.ifBlank { null }, m.id)
        },
        null,
        record.updatedAt,
    )

    /** The Workshop ids of the mods of [record] that are in the load order [active], in that order. */
    fun currentOrder(record: CollectionRecord, active: List<String>, installed: Map<Long, ModEntry>): List<Long> {
        val byPackage = HashMap<String, Long>()
        for (m in record.members) {
            val mod = installed[m.id] ?: continue
            if (mod.id.isNotEmpty()) byPackage.putIfAbsent(mod.id, m.id)
        }
        val out = ArrayList<Long>()
        for (id in active) {
            val ws = byPackage[id.trim().lowercase()] ?: continue
            if (ws !in out) out.add(ws)
        }
        return out
    }

    /**
     * [record] with the order of its mods in the load order [active] remembered. Mods that are not installed keep the
     * place they had before, after the ones that were found. Returns [record] itself when nothing is enabled.
     */
    fun rememberOrder(record: CollectionRecord, active: List<String>, installed: Map<Long, ModEntry>, now: Long): CollectionRecord {
        val current = currentOrder(record, active, installed)
        if (current.isEmpty()) return record
        val ids = record.memberIds.toSet()
        val rest = record.order.filter { it in ids && it !in current }
        return record.copy(order = current + rest, updatedAt = now)
    }

    /** Whether the order of [record]'s enabled mods is the one that is remembered (nothing to remember when none is enabled). */
    fun orderIsRemembered(record: CollectionRecord, active: List<String>, installed: Map<Long, ModEntry>): Boolean {
        val current = currentOrder(record, active, installed)
        if (current.isEmpty()) return true
        val set = current.toSet()
        return current == record.order.filter { it in set }
    }

    // ---- the person's own collections ---------------------------------------------------------------------

    /** A new id for an own collection: negative, from the time, and not one of [taken]. */
    fun newOwnId(taken: Collection<Long>, now: Long): Long {
        var id = -maxOf(now, 1L)
        while (id in taken) id--
        return id
    }

    /** [title] made different from [existing] titles, if it is the same as one: "Name", "Name (2)", "Name (3)". */
    fun uniqueTitle(title: String, existing: Collection<String>): String {
        val base = title.trim().ifEmpty { "Collection" }
        val taken = existing.map { it.trim().lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var n = 2
        while ("$base ($n)".lowercase() in taken) n++
        return "$base ($n)"
    }

    /** A new collection of the person's own with [members] (a mod only once), in the order given. */
    fun createOwn(title: String, members: List<CollectionMember>, taken: Collection<CollectionRecord>, now: Long): CollectionRecord {
        val id = newOwnId(taken.map { it.id }, now)
        return CollectionRecord(
            id = id,
            title = uniqueTitle(title, taken.map { it.title }),
            members = members.filter { it.valid }.distinctBy { it.id },
            addedAt = now,
            updatedAt = now,
        )
    }

    /** An own collection made from [record], for changing the mods of a Workshop collection without it being reset by Steam. */
    fun copyAsOwn(record: CollectionRecord, taken: Collection<CollectionRecord>, now: Long): CollectionRecord {
        val made = createOwn(record.title, record.members, taken, now)
        return made.copy(order = record.order)
    }

    /** [record] with [add] at the end (mods that are in it already are left where they are). */
    fun withMembers(record: CollectionRecord, add: List<CollectionMember>, now: Long): CollectionRecord {
        val have = record.memberIds.toHashSet()
        val fresh = add.filter { it.valid && have.add(it.id) }
        if (fresh.isEmpty()) return record
        return record.copy(members = record.members + fresh, updatedAt = now)
    }

    /** [record] without the mods [ids]. */
    fun withoutMembers(record: CollectionRecord, ids: Set<Long>, now: Long): CollectionRecord {
        if (record.members.none { it.id in ids }) return record
        return record.copy(
            members = record.members.filter { it.id !in ids },
            order = record.order.filter { it !in ids },
            updatedAt = now,
        )
    }

    fun renamed(record: CollectionRecord, title: String, now: Long): CollectionRecord {
        val t = title.trim()
        return if (t.isEmpty() || t == record.title) record else record.copy(title = t, updatedAt = now)
    }

    /** The collections that the mod [memberId] (a Workshop id, or the id of a local mod) is a mod of. */
    fun collectionsOf(memberId: Long, records: Collection<CollectionRecord>): List<CollectionRecord> =
        records.filter { r -> r.members.any { it.id == memberId } }

    // ---- local mods ---------------------------------------------------------------------------------------

    /**
     * What [mod] is in a collection: a Workshop mod by its Workshop id, any other mod by its folder name. Core and the
     * DLC are not mods of a collection (null).
     */
    fun memberOf(mod: ModEntry): CollectionMember? {
        if (mod.isOfficial) return null
        val ws = mod.workshopId
        if (ws != null && ws > 0) return CollectionMember(ws, mod.name)
        return CollectionMember.local(mod.dir.name, mod.name, mod.id)
    }

    /** The id [mod] has in collections (see [memberOf]), or null for Core and the DLC. */
    fun memberIdOf(mod: ModEntry): Long? {
        if (mod.isOfficial) return null
        val ws = mod.workshopId
        return if (ws != null && ws > 0) ws else LocalIds.of(mod.dir.name)
    }

    /** The installed mods by the id they have in collections: Workshop mods by Workshop id, the others by [LocalIds]. Core and the DLC are left out. */
    fun installedById(mods: Collection<ModEntry>): Map<Long, ModEntry> {
        val out = HashMap<Long, ModEntry>()
        for (m in mods) {
            val id = memberIdOf(m) ?: continue
            out.putIfAbsent(id, m)
        }
        return out
    }

    /** Workshop id (or the id of a local mod) -> the titles of the collections it is in, for the tags of the Mods tab. */
    fun membership(records: Collection<CollectionRecord>): Map<Long, List<String>> {
        val out = LinkedHashMap<Long, MutableList<String>>()
        for (r in records.sortedBy { it.title.lowercase() }) {
            for (m in r.members) out.getOrPut(m.id) { ArrayList() }.add(r.title)
        }
        return out
    }
}
