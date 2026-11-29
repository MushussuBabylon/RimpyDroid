package com.rimpydroid.manager.core

import java.io.File
import java.io.InputStream

/** One mod a save was made with. [workshopId] is null for a mod that did not come from the Workshop. */
class SaveMod(val id: String, val name: String, val workshopId: Long?)

/** What the head of a RimWorld save file (.rws) says: the game version and the mods in the order the game loaded them. */
class SaveInfo(val gameVersion: String, val mods: List<SaveMod>) {

    /** "1.5" from "1.5.4297 rev1066"; empty when the version is not readable. */
    val shortVersion: String
        get() = Regex("""^\s*(\d+\.\d+)""").find(gameVersion)?.groupValues?.get(1).orEmpty()
}

enum class SaveModState {
    /** Installed and enabled. */
    ACTIVE,

    /** Installed, not enabled. */
    DISABLED,

    /** Not installed. */
    MISSING,

    /** Core or a DLC in a game that this app cannot see: it belongs to the game, the game knows if it has it. */
    GAME,
}

class SaveEntry(val mod: SaveMod, val state: SaveModState, val installed: ModEntry?)

/** A save set against what is installed and enabled now. */
class SaveComparison(
    val info: SaveInfo,
    /** The mods of the save, in its order. */
    val entries: List<SaveEntry>,
    /** Package ids that are enabled now but that the save was not made with. */
    val extraActive: List<String>,
    /** True when the enabled mods are exactly the mods of the save, in its order. */
    val sameOrder: Boolean,
) {
    val missing: List<SaveEntry> get() = entries.filter { it.state == SaveModState.MISSING }
    val disabled: List<SaveEntry> get() = entries.filter { it.state == SaveModState.DISABLED }

    /** Workshop ids of the missing mods that can be downloaded. */
    val downloadableIds: List<Long>
        get() = missing.mapNotNull { it.mod.workshopId }.distinct()

    /** Missing mods that have no Workshop id (a mod from somewhere else, or a DLC). */
    val notDownloadable: List<SaveEntry>
        get() = missing.filter { it.mod.workshopId == null }
}

/** Reads the mod list from the head of a RimWorld save file. Pure JVM. */
object SaveGame {

    /** The head of the file that is read. The list of mods comes first in a save, so this is far more than needed. */
    const val HEAD_BYTES = 1024 * 1024

    /** The first [HEAD_BYTES] of [ins] (less when the stream is shorter). */
    fun readHead(ins: InputStream, max: Int = HEAD_BYTES): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < max) {
            val n = ins.read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    fun readHead(file: File): ByteArray = file.inputStream().use { readHead(it) }

    /** What [head] (the start of a save file) says; null when it is not a RimWorld save or has no mod list. */
    fun parse(head: ByteArray): SaveInfo? {
        val text = XmlUtil.decode(head)
        if (!text.contains("<savegame")) return null
        val meta = XmlUtil.tagBlock(text, "meta") ?: return null

        fun list(tag: String): List<String> =
            XmlUtil.tagBlock(meta, tag)?.let { XmlUtil.liBlocks(it).map { s -> XmlUtil.unescape(s).trim() } }.orEmpty()

        val ids = list("modIds").map { it.lowercase() }
        if (ids.isEmpty()) return null
        val names = list("modNames")
        val steam = list("modSteamIds").map { it.toLongOrNull() }
        val mods = ArrayList<SaveMod>(ids.size)
        for ((i, id) in ids.withIndex()) {
            if (id.isEmpty()) continue
            val name = names.getOrNull(i)?.takeIf { it.isNotBlank() } ?: id
            mods.add(SaveMod(id, name, steam.getOrNull(i)?.takeIf { it > 0 }))
        }
        if (mods.isEmpty()) return null
        val version = XmlUtil.tagBlock(meta, "gameVersion")?.let { XmlUtil.unescape(it).trim() }.orEmpty()
        return SaveInfo(version, mods)
    }

    /**
     * Sets [info] against the installed [mods] and the enabled package ids [active]. With [skipOfficial] (the game is
     * not in a folder this app can see) Core and the DLC are the game's business and are not reported missing.
     */
    fun compare(info: SaveInfo, mods: List<ModEntry>, active: List<String>, skipOfficial: Boolean): SaveComparison {
        val index = ModIndex(mods)
        val activeIds = ActiveListOps.normalize(active)
        val activeSet = activeIds.toSet()
        val inSave = HashSet<String>()
        val entries = ArrayList<SaveEntry>(info.mods.size)
        for (m in info.mods) {
            inSave.add(m.id)
            val installed = index[m.id]
            val state = when {
                installed != null -> if (m.id in activeSet) SaveModState.ACTIVE else SaveModState.DISABLED
                skipOfficial && ModelOps.isOfficialId(m.id) -> SaveModState.GAME
                else -> SaveModState.MISSING
            }
            entries.add(SaveEntry(m, state, installed))
        }
        val extra = activeIds.filter { it !in inSave && !(skipOfficial && ModelOps.isOfficialId(it)) }
        val saveOrder = entries.filter { it.state == SaveModState.ACTIVE }.map { it.mod.id }
        val nowOrder = activeIds.filter { it in inSave }
        val same = extra.isEmpty() &&
            entries.none { it.state == SaveModState.DISABLED || it.state == SaveModState.MISSING } &&
            saveOrder == nowOrder
        return SaveComparison(info, entries, extra, same)
    }

    /** A saved list with the mods of [info], in the order of the save. */
    fun toList(name: String, info: SaveInfo, now: Long): ModList = ModList(
        name = name,
        entries = info.mods.map { ListEntry(it.id, it.name, it.workshopId) },
        gameVersion = info.shortVersion.ifEmpty { null },
        savedAt = now,
    )

    /**
     * The mods of [info] (not Core or a DLC) as members of a collection, in the order of the save: the Workshop mods, and
     * the mods from outside the Workshop that are installed in [mods] (a save names them by package id; the folder of
     * the installed mod is what a collection knows them by). A local mod that is not installed here is left out.
     */
    fun collectionMembers(info: SaveInfo, mods: List<ModEntry> = emptyList()): List<CollectionMember> {
        val index = ModIndex(mods)
        val seen = HashSet<Long>()
        val out = ArrayList<CollectionMember>()
        for (m in info.mods) {
            if (ModelOps.isOfficialId(m.id)) continue
            val ws = m.workshopId
            val member = if (ws != null && ws > 0) {
                CollectionMember(ws, m.name)
            } else {
                val installed = index[m.id.trim().lowercase()] ?: continue
                CollectionOps.memberOf(installed) ?: continue
            }
            if (seen.add(member.id)) out.add(member)
        }
        return out
    }
}
