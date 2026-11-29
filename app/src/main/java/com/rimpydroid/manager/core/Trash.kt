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

/**
 * The recycle bin: the folder "Trash" of the RimpyDroid folder. When the person chooses not to delete a mod for good,
 * the mod's folder is moved here (a rename on the same storage, so it is instant, however big the mod is) and can be
 * restored to the Mods folder later. Every entry is a folder with the mod in it and a small JSON file about it. The
 * bin is emptied only when the person says so. Pure JVM.
 */
class Trash(private val dir: File) {

    companion object {
        private const val META = "trash.json"
        private const val MOD = "mod"
    }

    /**
     * Moves the mod folder [mod] into the bin. Returns the entry, or null when it could not be moved (nothing is lost
     * then: the mod stays where it was).
     */
    fun moveIn(mod: File, name: String, workshopId: Long?, now: Long): TrashEntry? {
        if (!mod.isDirectory) return null
        try {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
            var n = 0
            var entryDir: File
            do {
                entryDir = File(dir, "$now" + (if (n == 0) "" else "-$n") + "-" + safe(mod.name))
                n++
            } while (entryDir.exists())
            if (!entryDir.mkdirs()) return null
            val target = File(entryDir, MOD)
            val moved = mod.renameTo(target) || moveByCopy(mod, target)
            if (!moved) {
                FileUtil.deleteRecursive(entryDir)
                return null
            }
            val meta = LinkedHashMap<String, Any?>()
            meta["name"] = name
            meta["folder"] = mod.name
            meta["workshopId"] = workshopId?.toString()
            meta["deletedAt"] = now
            FileUtil.writeTextAtomic(File(entryDir, META), Json.stringify(meta, pretty = true))
            return TrashEntry(entryDir.name, target, name, mod.name, workshopId, now)
        } catch (e: IOException) {
            return null
        } catch (e: SecurityException) {
            return null
        }
    }

    /** When the bin is on another storage than the mod, a rename is not possible: copy it, and delete the original once it is all there. */
    private fun moveByCopy(src: File, dst: File): Boolean {
        return try {
            FileUtil.copyTree(src, dst)
            if (FileUtil.signature(src) != FileUtil.signature(dst)) {
                FileUtil.deleteRecursive(dst)
                false
            } else {
                FileUtil.deleteRecursive(src)
                !src.exists()
            }
        } catch (e: IOException) {
            FileUtil.deleteRecursive(dst)
            false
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
     * "<name> (restored)"). Returns the folder, or null when it could not be moved.
     */
    fun restore(entry: TrashEntry, modsDir: File): File? {
        if (!entry.dir.isDirectory) return null
        try {
            if (!modsDir.isDirectory && !modsDir.mkdirs() && !modsDir.isDirectory) return null
            var target = File(modsDir, entry.folderName)
            var n = 1
            while (target.exists()) {
                target = File(modsDir, entry.folderName + " (restored" + (if (n == 1) "" else " $n") + ")")
                n++
            }
            val moved = entry.dir.renameTo(target) || moveByCopy(entry.dir, target)
            if (!moved) return null
            FileUtil.deleteRecursive(entry.dir.parentFile ?: return target)
            return target
        } catch (e: SecurityException) {
            return null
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

    /** The bytes the bin takes. */
    fun size(): Long = FileUtil.dirSize(dir)

    private fun safe(s: String): String = FileUtil.safeFileName(s).take(40)
}
