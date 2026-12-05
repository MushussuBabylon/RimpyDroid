package com.rimpydroid.manager.core

import java.io.File

/**
 * Decides what goes into a ZIP that is made from the Mods tab, and what the ZIP is called. The packing itself is
 * [ZipExport] (the mod folders at the top of the ZIP, nothing else), which is also what [ZipInstaller] and other
 * launchers such as RimDroid take in. Pure JVM.
 */
object ModsZip {

    /**
     * The "collection id" of the file job of a ZIP made from the Mods tab. Collections have ids above 0 and 0 means "no
     * collection" elsewhere, so this can never be taken for the job of a collection.
     */
    const val JOB_ID = -1L

    /** What [pick] chose, and what it had to leave out (every skipped mod is counted: nothing is dropped silently). */
    class Pick(
        val mods: List<ModEntry>,
        /** Core and the DLC: every RimWorld has them, and they are not ours to hand out. */
        val officialSkipped: Int,
        /** Mods whose folder is not on the disk any more. */
        val missingSkipped: Int,
        /** Mods whose folder has the same name as one that is already in. A ZIP cannot hold two folders of one name. */
        val sameNameSkipped: Int,
    ) {
        val dirs: List<File> get() = mods.map { it.dir }
        val skipped: Int get() = officialSkipped + missingSkipped + sameNameSkipped
    }

    /** The mods of [entries] that can go into a ZIP, in the order given, each folder once. */
    fun pick(entries: List<ModEntry>): Pick {
        var official = 0
        var missing = 0
        var sameName = 0
        val folders = HashSet<String>()
        val names = HashSet<String>()
        val chosen = ArrayList<ModEntry>()
        for (e in entries) {
            if (e.isOfficial) {
                official++
                continue
            }
            if (!e.dir.isDirectory) {
                missing++
                continue
            }
            if (!folders.add(e.dir.absolutePath)) continue // the very same folder twice is not a second mod
            if (!names.add(e.dir.name.lowercase())) {
                sameName++
                continue
            }
            chosen.add(e)
        }
        return Pick(chosen, official, missing, sameName)
    }

    /** The name a ZIP of [count] mods gets when the person does not type one; [stamp] is the time, such as "2026-12-01 1550". */
    fun defaultName(count: Int, stamp: String): String = if (count == 1) "Mod $stamp" else "Mods ($count) $stamp"

    /**
     * The name to build the ZIP file name from: what the person [typed], without a ".zip" they may have added (the file
     * name gets one anyway) and without characters a file name cannot have; [fallback] when nothing usable is left.
     */
    fun baseName(typed: String, fallback: String): String {
        var name = typed.trim()
        while (name.endsWith(".zip", ignoreCase = true)) name = name.dropLast(4).trimEnd()
        val safe = FileUtil.safeFileName(name).trim('.', ' ')
        // safeFileName answers "list" for an empty name; that is not what this ZIP is about
        return if (name.isBlank() || safe.isEmpty()) fallback else safe
    }
}
