package com.rimpydroid.manager.core

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What [ZipExport.export] made. */
data class ZipResult(
    /** The ZIP files, in order. More than one when the mods did not fit in one (see [ZipExport.MAX_ENTRIES]). */
    val files: List<File>,
    val mods: Int,
    val bytes: Long,
)

/**
 * Packs mod folders into ZIP files for playing the collection in another launcher (RimDroid, say): the mod folders
 * are at the top of the ZIP, nothing else, so the ZIP is unpacked into the Mods folder of the launcher. ModsConfig.xml
 * is not in it: it lives in another place.
 *
 * Android's ZipOutputStream cannot write the Zip64 format, so one ZIP holds at most 65,535 files and about 4 GB. A
 * bigger collection is split into several ZIPs, by whole mods (a mod is never cut in two). Pure JVM.
 */
object ZipExport {

    /** Below Android's limit of 65,535 entries, with room to spare. */
    const val MAX_ENTRIES = 60000

    /** Below the 4 GB that a ZIP without Zip64 can address, counted before compression. */
    const val MAX_BYTES = 3_500_000_000L

    /** RimpyDroid's own notes in a mod folder, and the downloader's: of no use in a ZIP for another launcher. */
    private val SKIP = setOf(InstallInfo.FILE_NAME, ".DepotDownloader")

    private const val BUFFER = 64 * 1024

    /** Files and bytes that [mod] adds to a ZIP. */
    fun measure(mod: File): Pair<Int, Long> = FileUtil.signature(mod, SKIP)

    /**
     * Splits [mods] into the groups that each go into one ZIP, in order. [sizes] says how big each mod is (files,
     * bytes). A mod that is over a limit by itself gets a group of its own.
     */
    fun plan(
        mods: List<File>,
        sizes: Map<File, Pair<Int, Long>>,
        maxEntries: Int = MAX_ENTRIES,
        maxBytes: Long = MAX_BYTES,
    ): List<List<File>> {
        val parts = ArrayList<MutableList<File>>()
        var cur = ArrayList<File>()
        var entries = 0
        var bytes = 0L
        for (m in mods) {
            val (n, b) = sizes[m] ?: (0 to 0L)
            if (cur.isNotEmpty() && (entries + n > maxEntries || bytes + b > maxBytes)) {
                parts.add(cur)
                cur = ArrayList()
                entries = 0
                bytes = 0L
            }
            cur.add(m)
            entries += n
            bytes += b
        }
        if (cur.isNotEmpty()) parts.add(cur)
        return parts
    }

    /** The name of ZIP number [index] (1-based) of [count], for a collection called [base]. */
    fun fileName(base: String, index: Int, count: Int): String {
        val name = FileUtil.safeFileName(base)
        return if (count <= 1) "$name.zip" else "$name - part $index of $count.zip"
    }

    /** Whether [fileName] is one of the ZIPs that [export] makes for [base]. */
    private fun isExportOf(base: String, fileName: String): Boolean {
        val name = FileUtil.safeFileName(base)
        return fileName == "$name.zip" || Regex(Regex.escape(name) + " - part \\d+ of \\d+\\.zip").matches(fileName)
    }

    /**
     * Writes the mod folders [mods] into ZIP files in [outDir], named after [base]. The ZIPs of an earlier export of the
     * same collection are replaced (and only those: nothing else in [outDir] is touched). A ZIP is written under a
     * temporary name and renamed when it is complete, so a stopped export leaves no broken ZIP. Throws [IOException]
     * when a file cannot be read or written, and [JobCancelled] when [control] was cancelled; the temporary file is
     * deleted in both cases.
     */
    fun export(mods: List<File>, outDir: File, base: String, control: JobControl = JobControl()): ZipResult {
        val real = mods.filter { it.isDirectory }.distinctBy { it.absolutePath }
        if (real.isEmpty()) throw IOException(Msg.t("There are no mods to pack."))
        if (!outDir.isDirectory && !outDir.mkdirs() && !outDir.isDirectory) throw IOException(Msg.t("Could not create {0}", outDir.path))

        val sizes = LinkedHashMap<File, Pair<Int, Long>>()
        for (m in real) {
            control.check()
            sizes[m] = measure(m)
        }
        val parts = plan(real, sizes)
        val total = real.size
        var done = 0
        var bytes = 0L

        val written = ArrayList<Pair<File, File>>() // temporary name -> final name
        try {
            for ((i, part) in parts.withIndex()) {
                val tmp = File(outDir, ".zipping-" + (i + 1) + ".tmp")
                FileUtil.deleteRecursive(tmp)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(tmp), BUFFER)).use { zip ->
                    zip.setLevel(Deflater.BEST_SPEED)
                    for (mod in part) {
                        control.check()
                        control.report(done, total, mod.name)
                        bytes += addMod(zip, mod, control)
                        done++
                    }
                }
                written.add(tmp to File(outDir, fileName(base, i + 1, parts.size)))
            }
            control.report(total, total)
            // all parts are complete: now the old ones of this collection make way for them
            for (old in outDir.listFiles { f -> f.isFile && isExportOf(base, f.name) }.orEmpty()) old.delete()
            val files = ArrayList<File>()
            for ((tmp, final) in written) {
                if (!tmp.renameTo(final)) throw IOException(Msg.t("Could not write {0}", final.path))
                files.add(final)
            }
            return ZipResult(files, real.size, bytes)
        } catch (e: Exception) {
            for ((tmp, _) in written) tmp.delete()
            for (i in 1..parts.size.coerceAtLeast(1)) File(outDir, ".zipping-$i.tmp").delete()
            // a full disk is said in words the person can act on; every other error is passed on as it is
            throw if (e is IOException) DiskErrors.friendly(e, outDir) else e
        }
    }

    /** Adds the files of [mod] under "<folder name>/..." and returns how many bytes that was. */
    private fun addMod(zip: ZipOutputStream, mod: File, control: JobControl): Long {
        var bytes = 0L
        val buf = ByteArray(BUFFER)
        fun walk(dir: File, prefix: String) {
            val children = dir.listFiles().orEmpty().sortedBy { it.name }
            for (c in children) {
                control.check()
                if (c.name in SKIP || java.nio.file.Files.isSymbolicLink(c.toPath())) continue
                if (c.isDirectory) {
                    walk(c, prefix + c.name + "/")
                } else {
                    val entry = ZipEntry(prefix + c.name)
                    entry.time = c.lastModified()
                    zip.putNextEntry(entry)
                    FileInputStream(c).use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            zip.write(buf, 0, n)
                            bytes += n
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        walk(mod, mod.name + "/")
        return bytes
    }
}
