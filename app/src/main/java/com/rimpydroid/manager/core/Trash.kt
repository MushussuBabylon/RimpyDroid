package com.rimpydroid.manager.core

import java.io.File
import java.io.IOException

/** A mod folder that lies in the recycle bin. */
data class TrashEntry(
    /** The name of its folder in the bin. */
    val id: String,
    /** The mod folder as it lies in the bin. */
    val dir: File,
    /** What the mod was called. */
    val name: String,
    /** What its folder was called in the Mods folder. */
    val folderName: String,
    val workshopId: Long?,
    val deletedAt: Long,
)

/** Why a mod could not be moved into the recycle bin, or out of it. */
enum class TrashFailure {
    /** The folder to move is not there (any more). */
    MISSING,

    /** The recycle bin folder, or the Mods folder, could not be made. */
    FOLDER,

    /** The other storage has no room for the copy. */
    NO_ROOM,

    /** Copying to the other storage failed or came out incomplete. The mod stays where it was. */
    COPY,

    /** The copy is in the bin, but the original could not be removed, and what had been removed could not be put back. */
    STAYS,
}

/** What [Trash.moveInDetailed] did. */
sealed class TrashMove {
    /**
     * The mod is in the bin. With [leftover], part of its old folder could not be removed from the Mods folder (the bin
     * has all of the mod, so nothing is lost).
     */
    class Moved(val entry: TrashEntry, val leftover: Boolean = false) : TrashMove()

    /** Nothing was lost: the mod is where it was. [message] says why, in the language of the app. */
    class Failed(val why: TrashFailure, val message: String) : TrashMove()
}

/** What [Trash.restoreDetailed] did. */
sealed class TrashRestore {
    /** The mod is back in [folder]. With [leftover], what remained of it in the bin could not be deleted completely. */
    class Restored(val folder: File, val leftover: Boolean = false) : TrashRestore()

    /** The mod is still in the bin. */
    class Failed(val why: TrashFailure, val message: String) : TrashRestore()
}

/**
 * The file operations the bin depends on. A rename between two storages fails, a delete can fail half way, and a disk
 * can be full: [Real] does the real thing and the tests of the bin replace single operations to make those happen.
 */
interface TrashOps {
    fun rename(from: File, to: File): Boolean
    fun copy(src: File, dst: File)
    fun delete(f: File): Boolean
    fun freeSpace(dir: File): Long
    fun writeText(file: File, text: String)

    object Real : TrashOps {
        override fun rename(from: File, to: File): Boolean = from.renameTo(to)
        override fun copy(src: File, dst: File) = FileUtil.copyTree(src, dst, preserveTimes = true)
        override fun delete(f: File): Boolean = FileUtil.deleteRecursive(f)
        override fun freeSpace(dir: File): Long = dir.usableSpace
        override fun writeText(file: File, text: String) = FileUtil.writeTextAtomic(file, text)
    }
}

/**
 * The recycle bin: the folder "Trash" of the RimpyDroid folder. When the person chooses not to delete a mod for good,
 * the mod's folder is moved here (a rename on the same storage, so it is instant, however big the mod is) and can be
 * restored to the Mods folder later. Every entry is a folder with the mod in it and a small JSON file about it. The
 * bin is emptied only when the person says so.
 *
 * The bin and the Mods folder may be on different storages (an SD card, another volume): a rename is not possible then,
 * and the mod is copied, checked, and only then removed from where it was. The rules, in this order, so that a failure at
 * any point leaves the mod whole in at least one place:
 *
 *   1. the note about the mod is written before anything is moved (a failed write moves nothing);
 *   2. the copy is made under a temporary name and given its real name only when it is complete and matches the original;
 *   3. only then is the original removed. If that fails half way, what was removed is put back from the copy, so the
 *      mod stays where it was and the move is reported as failed; if even that fails, the copy stays in the bin.
 *
 * The copy keeps the times of the files: the age of a mod decides which copy of it is the newer one. Pure JVM.
 */
class Trash(private val dir: File, private val ops: TrashOps = TrashOps.Real) {

    companion object {
        private const val META = "trash.json"
        private const val MOD = "mod"
        private const val PART = "mod.part"
        private const val GONE = "mod.gone"

        /** The prefix of the folder a mod is copied into in the Mods folder while it comes out of the bin. */
        const val RESTORE_PREFIX = ".rimpy-restore-"

        /** Room that is kept free on top of the size of a copy (folders, rounding). */
        private const val MARGIN = 4L * 1024 * 1024
    }

    /**
     * Moves the mod folder [mod] into the bin. Returns the entry, or null when it could not be moved (nothing is lost
     * then: the mod stays where it was). [moveInDetailed] says why.
     */
    fun moveIn(mod: File, name: String, workshopId: Long?, now: Long): TrashEntry? =
        (moveInDetailed(mod, name, workshopId, now) as? TrashMove.Moved)?.entry

    fun moveInDetailed(mod: File, name: String, workshopId: Long?, now: Long): TrashMove {
        if (!mod.isDirectory) return TrashMove.Failed(TrashFailure.MISSING, Msg.t("The folder is not there any more."))
        var entryDir: File? = null
        var originalTouched = false
        try {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return noBin()
            var n = 0
            var candidate: File
            do {
                candidate = File(dir, "$now" + (if (n == 0) "" else "-$n") + "-" + safe(mod.name))
                n++
            } while (candidate.exists())
            if (!candidate.mkdirs()) return noBin()
            entryDir = candidate

            // 1. the note first: if it cannot be written, nothing has been moved yet
            val meta = LinkedHashMap<String, Any?>()
            meta["name"] = name
            meta["folder"] = mod.name
            meta["workshopId"] = workshopId?.toString()
            meta["deletedAt"] = now
            ops.writeText(File(candidate, META), Json.stringify(meta, pretty = true))

            val target = File(candidate, MOD)
            val entry = TrashEntry(candidate.name, target, name, mod.name, workshopId, now)
            if (ops.rename(mod, target)) return TrashMove.Moved(entry)

            // 2. another storage: copy under a temporary name, check, give it its name
            val (_, bytes) = FileUtil.signature(mod)
            val free = ops.freeSpace(candidate)
            if (free > 0 && bytes + bytes / 20 + MARGIN > free) {
                ops.delete(candidate)
                return TrashMove.Failed(
                    TrashFailure.NO_ROOM,
                    Msg.t("Not enough room for the recycle bin: {0} needed, {1} free.", FileUtil.humanSize(bytes + bytes / 20 + MARGIN), FileUtil.humanSize(free)),
                )
            }
            val part = File(candidate, PART)
            ops.copy(mod, part)
            if (FileUtil.signature(mod) != FileUtil.signature(part)) {
                ops.delete(candidate)
                return TrashMove.Failed(TrashFailure.COPY, Msg.t("The copy in the recycle bin was not complete, so the mod stays where it was."))
            }
            if (!ops.rename(part, target)) {
                ops.delete(candidate)
                return TrashMove.Failed(TrashFailure.COPY, Msg.t("The copy in the recycle bin could not be finished, so the mod stays where it was."))
            }

            // 3. the bin has all of the mod: now the original may go
            originalTouched = true
            if (ops.delete(mod) && !mod.exists()) return TrashMove.Moved(entry)
            // it did not go completely: put back what was removed, so that the mod is whole where it was
            copyMissing(target, mod)
            if (FileUtil.signature(mod) == FileUtil.signature(target)) {
                ops.delete(candidate)
                return TrashMove.Failed(
                    TrashFailure.STAYS,
                    Msg.t("Some files could not be removed from the Mods folder, so the mod stays where it was."),
                )
            }
            // not even that: the copy in the bin is the whole mod, and it is kept
            return TrashMove.Moved(entry, leftover = true)
        } catch (e: IOException) {
            // before the original was touched, it is whole: only what was begun in the bin goes
            if (!originalTouched) entryDir?.let { ops.delete(it) }
            return if (DiskErrors.isNoSpace(e)) {
                TrashMove.Failed(TrashFailure.NO_ROOM, Msg.t("There is no room for the recycle bin. Free some space and try again."))
            } else {
                TrashMove.Failed(TrashFailure.COPY, Msg.t("Could not copy the mod into the recycle bin: {0}", e.message ?: e.javaClass.simpleName))
            }
        } catch (e: SecurityException) {
            if (!originalTouched) entryDir?.let { ops.delete(it) }
            return TrashMove.Failed(TrashFailure.COPY, Msg.t("Could not copy the mod into the recycle bin: {0}", e.message ?: e.javaClass.simpleName))
        }
    }

    private fun noBin() = TrashMove.Failed(TrashFailure.FOLDER, Msg.t("The recycle bin folder could not be created: {0}", dir.path))

    /** Copies what is in [src] and not in [dst] (files that are there are left alone). Never throws: the caller checks the result. */
    private fun copyMissing(src: File, dst: File) {
        try {
            if (!dst.isDirectory && !dst.mkdirs() && !dst.isDirectory) return
            for (c in src.listFiles().orEmpty()) {
                if (java.nio.file.Files.isSymbolicLink(c.toPath())) continue
                val t = File(dst, c.name)
                if (c.isDirectory) {
                    copyMissing(c, t)
                } else if (!t.exists()) {
                    c.copyTo(t, overwrite = false)
                    t.setLastModified(c.lastModified())
                }
            }
            dst.setLastModified(src.lastModified())
        } catch (e: Exception) {
            // what could not be put back shows in the comparison of the caller
        }
    }

    /** What is in the bin, the most recently deleted first. */
    fun list(): List<TrashEntry> {
        val out = ArrayList<TrashEntry>()
        for (d in dir.listFiles { f -> f.isDirectory }.orEmpty()) {
            val mod = File(d, MOD)
            if (!mod.isDirectory) continue
            val obj = FileUtil.readTextOrNull(File(d, META), 64 * 1024)?.let { Json.parseOrNull(it).asObj() }
            val folder = obj?.get("folder").asStr()?.takeIf { it.isNotBlank() } ?: d.name
            out.add(
                TrashEntry(
                    id = d.name,
                    dir = mod,
                    name = obj?.get("name").asStr()?.takeIf { it.isNotBlank() } ?: folder,
                    folderName = folder,
                    workshopId = obj?.get("workshopId").asLong(),
                    deletedAt = obj?.get("deletedAt").asLong() ?: d.lastModified(),
                ),
            )
        }
        return out.sortedWith(compareByDescending<TrashEntry> { it.deletedAt }.thenBy { it.name.lowercase() })
    }

    /**
     * Puts the mod of [entry] back into [modsDir] under its old folder name (another name when that is taken now:
     * "<name> (restored)"). Returns the folder, or null when it could not be moved ([restoreDetailed] says why).
     */
    fun restore(entry: TrashEntry, modsDir: File): File? = (restoreDetailed(entry, modsDir) as? TrashRestore.Restored)?.folder

    fun restoreDetailed(entry: TrashEntry, modsDir: File): TrashRestore {
        if (!entry.dir.isDirectory) return TrashRestore.Failed(TrashFailure.MISSING, Msg.t("The folder is not in the recycle bin any more."))
        var stage: File? = null
        try {
            if (!modsDir.isDirectory && !modsDir.mkdirs() && !modsDir.isDirectory) {
                return TrashRestore.Failed(TrashFailure.FOLDER, Msg.t("The Mods folder could not be created: {0}", modsDir.path))
            }
            var target = File(modsDir, entry.folderName)
            var n = 1
            while (target.exists()) {
                target = File(modsDir, entry.folderName + " (restored" + (if (n == 1) "" else " $n") + ")")
                n++
            }
            val shell = entry.dir.parentFile
            if (ops.rename(entry.dir, target)) {
                if (shell != null) ops.delete(shell) // only the note is left in it
                return TrashRestore.Restored(target)
            }

            // another storage: copy next to the place under a name the scanner does not look at, check, give it its name
            val (_, bytes) = FileUtil.signature(entry.dir)
            val free = ops.freeSpace(modsDir)
            if (free > 0 && bytes + bytes / 20 + MARGIN > free) {
                return TrashRestore.Failed(
                    TrashFailure.NO_ROOM,
                    Msg.t("Not enough room in the Mods folder: {0} needed, {1} free.", FileUtil.humanSize(bytes + bytes / 20 + MARGIN), FileUtil.humanSize(free)),
                )
            }
            val st = File(modsDir, RESTORE_PREFIX + System.currentTimeMillis() + "-" + entry.folderName)
            stage = st
            ops.copy(entry.dir, st)
            if (FileUtil.signature(entry.dir) != FileUtil.signature(st)) {
                ops.delete(st)
                return TrashRestore.Failed(TrashFailure.COPY, Msg.t("The copy was not complete, so the mod stays in the recycle bin."))
            }
            if (!ops.rename(st, target)) {
                ops.delete(st)
                return TrashRestore.Failed(TrashFailure.COPY, Msg.t("The copy could not be finished, so the mod stays in the recycle bin."))
            }
            stage = null
            // the mod is back: what is left of it in the bin goes. The mod folder is renamed first, so that an entry that
            // cannot be deleted completely does not look like a whole mod in the bin
            var leftover = false
            if (shell != null) {
                ops.rename(entry.dir, File(shell, GONE))
                leftover = !ops.delete(shell)
            }
            return TrashRestore.Restored(target, leftover)
        } catch (e: IOException) {
            stage?.let { ops.delete(it) }
            return if (DiskErrors.isNoSpace(e)) {
                TrashRestore.Failed(TrashFailure.NO_ROOM, Msg.t("There is no room in the Mods folder. Free some space and try again."))
            } else {
                TrashRestore.Failed(TrashFailure.COPY, Msg.t("Could not copy the mod out of the recycle bin: {0}", e.message ?: e.javaClass.simpleName))
            }
        } catch (e: SecurityException) {
            stage?.let { ops.delete(it) }
            return TrashRestore.Failed(TrashFailure.COPY, Msg.t("Could not copy the mod out of the recycle bin: {0}", e.message ?: e.javaClass.simpleName))
        }
    }

    /** Deletes the entry for good. */
    fun delete(entry: TrashEntry): Boolean {
        val folder = entry.dir.parentFile ?: return false
        if (folder.parentFile?.absoluteFile != dir.absoluteFile) return false
        return FileUtil.deleteRecursive(folder)
    }

    /** Deletes everything in the bin for good. Returns how many entries could not be deleted completely. */
    fun empty(): Int {
        var left = 0
        for (d in dir.listFiles { f -> f.isDirectory }.orEmpty()) {
            if (!FileUtil.deleteRecursive(d)) left++
        }
        return left
    }

    /**
     * Deletes what a move that was cut short (the app was closed in the middle of it) left in the bin: a folder without
     * a mod in it that is older than [olderThanMs] (so a move that is going on right now is not touched). Returns how many.
     */
    fun sweepIncomplete(now: Long, olderThanMs: Long = 10 * 60 * 1000L): Int {
        var n = 0
        for (d in dir.listFiles { f -> f.isDirectory }.orEmpty()) {
            if (File(d, MOD).isDirectory) continue
            if (now - d.lastModified() < olderThanMs) continue
            if (FileUtil.deleteRecursive(d)) n++
        }
        return n
    }

    /** The bytes the bin takes. */
    fun size(): Long = FileUtil.dirSize(dir)

    private fun safe(s: String): String = FileUtil.safeFileName(s).take(40)
}
