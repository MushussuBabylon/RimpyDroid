package com.rimpydroid.manager.service

import android.content.Context
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.FolderRestore
import com.rimpydroid.manager.core.FolderSync
import com.rimpydroid.manager.core.JobCancelled
import com.rimpydroid.manager.core.JobControl
import com.rimpydroid.manager.core.JobProgress
import com.rimpydroid.manager.core.ZipBatchEntry
import com.rimpydroid.manager.core.ZipBatchResult
import com.rimpydroid.manager.core.ZipInstallResult
import com.rimpydroid.manager.core.ZipOutcome
import com.rimpydroid.manager.core.ZipResult
import com.rimpydroid.manager.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The long jobs on files: copying the mods of a collection into its folder, making its ZIP, bringing mods back from a
 * folder, and unpacking the mods of a ZIP into the Mods folder (INSTALL).
 */
enum class JobKind { COPY, EXPORT, RESTORE, INSTALL }

/** One job as the screens and the notification see it. */
data class FileJobInfo(
    val id: Long,
    val kind: JobKind,
    val collectionId: Long,
    val title: String,
    /** False while it waits for the job before it. */
    val running: Boolean,
    val progress: JobProgress = JobProgress(0, 0),
)

/** What a job came to. Exactly one of [sync], [zip], [restore] is set for a job that was not cancelled and did not fail. */
data class FileJobResult(
    val kind: JobKind,
    val collectionId: Long,
    val title: String,
    val sync: FolderSync? = null,
    val zip: ZipResult? = null,
    val restore: FolderRestore? = null,
    /** For a ZIP that was unpacked into the Mods folder. */
    val install: ZipInstallResult? = null,
    /** For several ZIP files installed as one job: what became of each of them (one ZIP is [install], as it always was). */
    val batch: ZipBatchResult? = null,
    val cancelled: Boolean = false,
    val error: String? = null,
    /** For a ZIP: how many mods of the collection are not in it (not installed, and no copy in its folder). */
    val notIncluded: Int = 0,
    /** A job that the person did not ask for (a mod was installed and was copied): it speaks up only when something went wrong. */
    val quiet: Boolean = false,
)

/**
 * The queue of the long file jobs of the whole app. They run one at a time (the disk of a phone is slow, and two
 * big copies at once would only make both slower) on a thread of their own, independent of the screens, so a job goes
 * on when the screen is closed. [FileJobService] keeps the process alive and shows the progress as a notification.
 */
object FileJobs {

    private class Pending(
        val id: Long,
        val kind: JobKind,
        val collectionId: Long,
        val title: String,
        var only: Set<Long>?,
        val quiet: Boolean,
        val run: (Set<Long>?, JobControl) -> FileJobResult,
    )

    private val lock = Any()
    private val queue = ArrayList<Pending>()
    private var current: Pending? = null
    private var currentControl: JobControl? = null
    private var currentProgress = JobProgress(0, 0)
    private var looping = false
    private var nextId = 1L
    private var lastPublish = 0L
    private var appContext: Context? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Whoever works inside the folders of the collections holds this while it does: the jobs, and the deleting of a folder
     * or of a copy. So a folder is never deleted under a copy that is in the middle of it.
     */
    val diskLock = Any()

    private val _jobs = MutableStateFlow<List<FileJobInfo>>(emptyList())
    val jobs: StateFlow<List<FileJobInfo>> = _jobs.asStateFlow()

    private val _results = MutableSharedFlow<FileJobResult>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val results: SharedFlow<FileJobResult> = _results.asSharedFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Puts a job in the queue. [run] gets the Workshop ids it is to work on ([only], null = all of them) and a control to report
     * progress and to look at for a cancel. A copy job for a collection that has one waiting already is not queued twice:
     * the two are merged, which is what keeps a collection of two hundred mods from being copied two hundred times when its
     * mods are installed one after the other. Returns the id of the job.
     */
    fun submit(
        kind: JobKind,
        collectionId: Long,
        title: String,
        only: Set<Long>? = null,
        quiet: Boolean = false,
        run: (Set<Long>?, JobControl) -> FileJobResult,
    ): Long {
        val id: Long
        synchronized(lock) {
            val waiting = if (kind == JobKind.COPY) queue.firstOrNull { it.kind == kind && it.collectionId == collectionId } else null
            if (waiting != null) {
                val a = waiting.only
                waiting.only = if (a == null || only == null) null else a + only
                id = waiting.id
            } else {
                id = nextId++
                queue.add(Pending(id, kind, collectionId, title, only, quiet, run))
            }
            publishLocked(force = true)
            if (!looping) {
                looping = true
                scope.launch { loop() }
            }
        }
        appContext?.let { FileJobService.start(it) }
        return id
    }

    /** Stops job [id]: the one that runs is cancelled (it cleans up what it had begun), a waiting one is taken out. */
    fun cancel(id: Long) {
        synchronized(lock) {
            if (current?.id == id) currentControl?.cancel() else queue.removeAll { it.id == id }
            publishLocked(force = true)
        }
    }

    /** Stops every job that is about collection [collectionId] (the one that runs, and the ones that wait). */
    fun cancelFor(collectionId: Long) {
        synchronized(lock) {
            if (current?.collectionId == collectionId) currentControl?.cancel()
            queue.removeAll { it.collectionId == collectionId }
            publishLocked(force = true)
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            queue.clear()
            currentControl?.cancel()
            publishLocked(force = true)
        }
    }

    /** Whether a job of [kind] for collection [collectionId] is running or waiting. */
    fun isBusy(kind: JobKind, collectionId: Long): Boolean = _jobs.value.any { it.kind == kind && it.collectionId == collectionId }

    private fun publishLocked(force: Boolean) {
        val now = System.nanoTime()
        if (!force && now - lastPublish < 250_000_000L) return
        lastPublish = now
        val out = ArrayList<FileJobInfo>()
        current?.let { out.add(FileJobInfo(it.id, it.kind, it.collectionId, it.title, true, currentProgress)) }
        for (p in queue) out.add(FileJobInfo(p.id, p.kind, p.collectionId, p.title, false))
        _jobs.value = out
    }

    private fun loop() {
        while (true) {
            var job: Pending? = null
            var control: JobControl? = null
            synchronized(lock) {
                job = queue.removeFirstOrNull()
                if (job == null) {
                    looping = false
                    current = null
                    currentControl = null
                    currentProgress = JobProgress(0, 0)
                } else {
                    control = JobControl { p ->
                        synchronized(lock) {
                            currentProgress = p
                            publishLocked(force = p.total > 0 && p.done >= p.total)
                        }
                    }
                    current = job
                    currentControl = control
                    currentProgress = JobProgress(0, 0)
                }
                publishLocked(force = true)
            }
            val j = job ?: return
            val c = control ?: return
            val result = try {
                synchronized(diskLock) { j.run(j.only, c) }
            } catch (e: JobCancelled) {
                FileJobResult(j.kind, j.collectionId, j.title, cancelled = true)
            } catch (e: Exception) {
                AppLog.w("FileJobs", "A file job failed", e)
                FileJobResult(j.kind, j.collectionId, j.title, error = e.message ?: e.javaClass.simpleName)
            }
            _results.tryEmit(result.copy(quiet = j.quiet && !result.cancelled && result.error == null))
        }
    }
}

/** What to tell the person about [this] result; null when there is nothing worth saying. */
fun FileJobResult.message(): String? {
    // several ZIP files: the totals (a cancel is in them: "ZIP files not installed (cancelled)")
    batch?.let { return it.summary().ifEmpty { tr("No mod was found in \"{0}\". A mod has an About/About.xml file.", title) } }
    if (cancelled) {
        return when (kind) {
            JobKind.COPY -> tr("Copying to the folder of \"{0}\" cancelled.", title)
            JobKind.EXPORT -> tr("The ZIP of \"{0}\" was cancelled.", title)
            JobKind.RESTORE -> tr("Restoring the mods of \"{0}\" was cancelled.", title)
            JobKind.INSTALL -> tr("Installing \"{0}\" was cancelled.", title)
        }
    }
    if (error != null) {
        return when (kind) {
            JobKind.EXPORT -> tr("Could not make the ZIP of \"{0}\": {1}", title, error)
            JobKind.INSTALL -> tr("Could not install \"{0}\": {1}", title, error)
            else -> tr("Could not copy the mods of \"{0}\": {1}", title, error)
        }
    }
    sync?.let { s ->
        if (quiet) return if (s.problems > 0) tr("{0} mods could not be copied. Is there enough space on the phone?", s.problems) else null
        val parts = ArrayList<String>()
        if (s.copied > 0) parts.add(tr("Copied {0} mods to the folder of \"{1}\".", s.copied, title))
        if (s.problems > 0) parts.add(tr("{0} mods could not be copied. Is there enough space on the phone?", s.problems))
        if (parts.isEmpty()) {
            parts.add(
                if (s.upToDate > 0) tr("The folder of \"{0}\" is up to date.", title)
                else tr("Nothing to copy: none of its mods is installed yet."),
            )
        }
        return parts.joinToString(" ")
    }
    zip?.let { z ->
        val size = FileUtil.humanSize(z.bytes)
        val saved = if (z.files.size <= 1) {
            tr("ZIP of \"{0}\" saved: {1} ({2}) in RimpyDroid/Exports.", title, z.files.firstOrNull()?.name ?: "", size)
        } else {
            tr("ZIP of \"{0}\" saved in {1} parts ({2}) in RimpyDroid/Exports.", title, z.files.size, size)
        }
        return if (notIncluded > 0) saved + " " + tr("{0} mods are not in it: they are not installed.", notIncluded) else saved
    }
    install?.let { r ->
        if (r.installed.isEmpty()) return tr("No mod was found in \"{0}\". A mod has an About/About.xml file.", title)
        val updated = r.installed.count { it.replaced }
        val fresh = r.installed.size - updated
        val parts = ArrayList<String>()
        if (fresh > 0) parts.add(if (fresh == 1) tr("Installed 1 mod from \"{0}\".", title) else tr("Installed {0} mods from \"{1}\".", fresh, title))
        if (updated > 0) parts.add(if (updated == 1) tr("1 mod was replaced by the newer copy.") else tr("{0} mods were replaced by the newer copy.", updated))
        if (r.failed.isNotEmpty()) parts.add(tr("Could not put in place: {0}", r.failed.joinToString(", ") { it.name }))
        if (r.unsafeEntries > 0) parts.add(tr("Unsafe files skipped: {0}.", r.unsafeEntries))
        return parts.joinToString(" ")
    }
    restore?.let { r ->
        val parts = ArrayList<String>()
        if (r.restored.isNotEmpty()) parts.add(tr("Brought back {0} mods of \"{1}\" from the folders of your collections.", r.restored.size, title))
        if (r.problems > 0) parts.add(tr("Could not restore {0} mods. Is there enough space on the phone?", r.problems))
        if (r.notFound.isNotEmpty()) parts.add(tr("{0} mods are in no folder. Update downloads them.", r.notFound.size))
        if (parts.isEmpty()) parts.add(tr("Nothing to bring back: every mod of \"{0}\" is in the Mods folder.", title))
        return parts.joinToString(" ")
    }
    return null
}

/** What to tell about one ZIP of a batch: the same words as for a ZIP that is installed alone. */
fun ZipBatchEntry.message(): String = when (outcome) {
    ZipOutcome.NOT_STARTED -> tr("\"{0}\" was not installed because the job was cancelled.", name)
    else -> FileJobResult(
        JobKind.INSTALL, 0L, name,
        install = install,
        cancelled = outcome == ZipOutcome.CANCELLED,
        error = error,
    ).message().orEmpty()
}

/** Whether everything of this ZIP was installed (the report marks the ones that were not). */
val ZipBatchEntry.isWell: Boolean get() = outcome == ZipOutcome.INSTALLED && install?.failed.isNullOrEmpty()
