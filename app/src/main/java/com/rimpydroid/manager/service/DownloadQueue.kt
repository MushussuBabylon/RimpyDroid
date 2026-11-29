package com.rimpydroid.manager.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.core.AppConfig
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.InstallInfo
import com.rimpydroid.manager.core.ResumePolicy
import com.rimpydroid.manager.steam.ChunkGate
import com.rimpydroid.manager.steam.DownloadOutcome
import com.rimpydroid.manager.steam.DownloadRequest
import com.rimpydroid.manager.steam.GatedBackend
import com.rimpydroid.manager.steam.JavaSteamBackend
import com.rimpydroid.manager.steam.SteamDownloader
import com.rimpydroid.manager.ui.tr
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

enum class TaskStatus { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val workshopId: Long,
    val title: String,
    val installDir: String,
    val isUpdate: Boolean,
    val expectedManifest: String?,
    val timeUpdated: Long?,
    val sizeHint: Long,
    val status: TaskStatus = TaskStatus.QUEUED,
    val percent: Float = 0f,
    val bytes: Long = 0L,
    val message: String = "",
    /** Waits (status QUEUED) for the network to come back, or for [retryAt]: the connection dropped and the mod goes on by itself. */
    val waiting: Boolean = false,
    /** Not tried again before this time (epoch millis) while [waiting]; 0 = as soon as the network is there. */
    val retryAt: Long = 0L,
    /** How many times it was put back to wait without making progress in between (see [ResumePolicy]). */
    val resumes: Int = 0,
    /** When the first of these waits began, 0 = none. */
    val waitingSince: Long = 0L,
)

/** What the UI asks for. */
data class QueueRequest(
    val workshopId: Long,
    val title: String,
    val installDir: File,
    val isUpdate: Boolean,
    val expectedManifest: String?,
    val timeUpdated: Long?,
    val sizeHint: Long,
)

/**
 * The list of downloads of the whole app. Up to [maxParallelMods] worker threads take the waiting mods in order,
 * so several mods download at the same time. Every worker has its own Steam connection (a downloader is not
 * thread-safe). A gate holds all workers together to [totalConnections] chunks in flight, because every chunk
 * costs memory, so a high number of mods at once cannot use up the heap of the phone. [DownloadService] keeps the
 * process alive and shows the notification.
 */
object DownloadQueue {

    /** Heap that is reckoned for one chunk in flight (it needs several MB while it is downloaded and unpacked). */
    private const val HEAP_PER_CONNECTION = 32L * 1024 * 1024
    private const val MIN_CONNECTIONS = 4
    private const val MAX_CONNECTIONS = 16

    /** Tries per item for failures that may pass (a bad download server, a dropped connection). */
    private const val MAX_ATTEMPTS = 3

    /** Workers that start together log in to Steam one after the other, not all in the same moment. */
    private const val WORKER_STAGGER_MS = 400L

    /** The list on screen is not redrawn for every single progress report of every mod. */
    private const val PROGRESS_PUSH_MS = 500L

    private val lock = Any()
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    private val _installed = MutableSharedFlow<Long>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Emits the Workshop id of every mod that was installed or updated successfully. */
    val installed: SharedFlow<Long> = _installed.asSharedFlow()

    /** Connections (chunks in flight) for all mods together, as chosen in the settings. See [totalConnections]. */
    @Volatile
    var maxDownloads: Int = 8
        set(value) {
            field = value
            chunkGate.setLimit(totalConnections())
        }

    /** Every chunk in flight, of whichever mod, passes this gate. */
    private val chunkGate = ChunkGate(totalConnections())

    /**
     * How many mods download at the same time, [AppConfig.MIN_PARALLEL_MODS] to [AppConfig.MAX_PARALLEL_MODS].
     * A change counts at once: more workers start when mods are waiting; when the number is lowered, the surplus
     * workers stop after the mod they are busy with.
     */
    @Volatile
    var maxParallelMods: Int = AppConfig.DEFAULT_PARALLEL_MODS
        set(value) {
            field = value.coerceIn(AppConfig.MIN_PARALLEL_MODS, AppConfig.MAX_PARALLEL_MODS)
            synchronized(lock) { startWorkersLocked() }
        }

    /** Test hook: how long a transfer may deliver nothing before it counts as stuck. */
    @Volatile
    var stallMs: Long = 120_000L

    /** Test hook: how a worker gets its downloader. Every worker asks for its own. */
    @Volatile
    var downloaderFactory: () -> SteamDownloader = {
        SteamDownloader(connectionsPerMod(), stallMs, backend = GatedBackend(JavaSteamBackend(), chunkGate))
    }

    /** The most chunks that fit into the memory of this phone at once. */
    fun memoryCap(): Int =
        (Runtime.getRuntime().maxMemory() / HEAP_PER_CONNECTION).toInt().coerceIn(MIN_CONNECTIONS, MAX_CONNECTIONS)

    /** Chunks in flight over all mods: the choice in the settings, but never more than [memoryCap]. */
    fun totalConnections(): Int = maxDownloads.coerceIn(2, memoryCap())

    /**
     * Threads (connections) one mod uses. The gate holds all mods together to [totalConnections]; a mod may have up
     * to twice its fair share of threads, so it can use what the others leave free. A downloader never uses fewer than 2.
     */
    fun connectionsPerMod(): Int = maxOf(2, minOf(totalConnections(), 2 * totalConnections() / maxParallelMods))

    /** Test hook: base pause before another attempt at an item that failed for a reason that may pass. */
    @Volatile
    var retryPauseMs: Long = 2_000L

    @Volatile
    private var appContext: Context? = null

    /** Called once from the Application so the queue can start the foreground service. */
    fun init(context: Context) {
        appContext = context.applicationContext
        watchNetwork(context.applicationContext)
    }

    // ---- the network: downloads that were cut off go on by themselves --------------------------------

    @Volatile
    private var connectivity: ConnectivityManager? = null

    /** When the network was lost last (epoch millis). A mod that was downloading at that time is waited for, not failed. */
    @Volatile
    private var lastLossAt = 0L

    private val waker: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "download-waker").apply { isDaemon = true } }
    }

    private fun watchNetwork(context: Context) {
        if (connectivity != null) return
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            connectivity = cm
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    wake()
                }

                override fun onLost(network: Network) {
                    lastLossAt = System.currentTimeMillis()
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) wake()
                }
            })
        } catch (e: Exception) {
            AppLog.w("Queue", "The network cannot be watched; cut-off downloads are tried again after a pause only", e)
        }
    }

    /** True when there is a network that is meant to reach the internet; true as well when that cannot be found out. */
    private fun networkUp(): Boolean {
        val cm = connectivity ?: return true
        return try {
            val n = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false
        } catch (e: Exception) {
            true
        }
    }

    /** The network is back (or a pause is over): the downloads that wait try again now. */
    private fun wake() {
        synchronized(lock) {
            if (_tasks.value.none { it.waiting }) return
            _tasks.update { list -> list.map { if (it.waiting) it.copy(retryAt = 0L) else it } }
            startWorkersLocked()
        }
    }

    private fun scheduleWake(delayMs: Long) {
        try {
            waker.schedule({ synchronized(lock) { startWorkersLocked() } }, delayMs + 50L, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            AppLog.w("Queue", "A pause could not be scheduled", e)
        }
    }

    /** True when [t] may be taken by a worker now. A task that waits needs the network, and its pause to be over. */
    private fun claimable(t: DownloadTask, now: Long): Boolean =
        t.status == TaskStatus.QUEUED && (!t.waiting || (now >= t.retryAt && networkUp()))

    /** Folders this queue made for a download that is waiting: they are removed when the download is given up. */
    private val husks = ConcurrentHashMap.newKeySet<Long>()

    private fun startService() {
        appContext?.let { DownloadService.start(it) }
    }

    /** Number of worker threads that are alive. Guarded by [lock]. */
    private var workerCount = 0
    private var nextWorkerId = 1

    private val cancelled = ConcurrentHashMap.newKeySet<Long>()

    val isBusy: Boolean
        get() = _tasks.value.any { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }

    /** Adds downloads. Items that are already queued or running are skipped. Returns how many were added. */
    fun enqueue(requests: List<QueueRequest>): Int {
        var added = 0
        synchronized(lock) {
            // update() repeats the change when a worker changed a task meanwhile, so no progress or result gets lost
            _tasks.update { current ->
                val list = current.toMutableList()
                var n = 0
                for (r in requests) {
                    val i = list.indexOfFirst { it.workshopId == r.workshopId }
                    if (i >= 0) {
                        val old = list[i]
                        if (old.status == TaskStatus.QUEUED || old.status == TaskStatus.RUNNING) continue
                        list.removeAt(i)
                    }
                    cancelled.remove(r.workshopId)
                    list.add(
                        DownloadTask(
                            workshopId = r.workshopId,
                            title = r.title.ifBlank { tr("Workshop item {0}", r.workshopId) },
                            installDir = r.installDir.absolutePath,
                            isUpdate = r.isUpdate,
                            expectedManifest = r.expectedManifest,
                            timeUpdated = r.timeUpdated,
                            sizeHint = r.sizeHint,
                        ),
                    )
                    n++
                }
                added = n
                list
            }
            if (added > 0) startWorkersLocked()
        }
        if (added > 0) startService()
        return added
    }

    fun cancel(workshopId: Long) {
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.workshopId == workshopId } ?: return
            when (t.status) {
                TaskStatus.QUEUED -> {
                    replace(workshopId) { it.copy(status = TaskStatus.CANCELLED, waiting = false, message = tr("Cancelled")) }
                    discardHusk(t)
                }
                TaskStatus.RUNNING -> cancelled.add(workshopId)
                else -> {}
            }
        }
    }

    fun cancelAll() {
        synchronized(lock) {
            for (t in _tasks.value) {
                if (t.status == TaskStatus.QUEUED) discardHusk(t)
            }
            _tasks.update { list ->
                list.map { if (it.status == TaskStatus.QUEUED) it.copy(status = TaskStatus.CANCELLED, waiting = false, message = tr("Cancelled")) else it }
            }
            // what is running stops as soon as its worker notices
            for (t in _tasks.value) {
                if (t.status == TaskStatus.RUNNING) cancelled.add(t.workshopId)
            }
        }
    }

    /** Puts failed and cancelled downloads back in the queue. */
    fun retryFailed(): Int {
        var n = 0
        synchronized(lock) {
            val ids = HashSet<Long>()
            for (t in _tasks.value) {
                if (t.status == TaskStatus.FAILED || t.status == TaskStatus.CANCELLED) ids.add(t.workshopId)
            }
            if (ids.isNotEmpty()) {
                for (id in ids) cancelled.remove(id)
                _tasks.update { list ->
                    list.map {
                        if (it.workshopId in ids && (it.status == TaskStatus.FAILED || it.status == TaskStatus.CANCELLED)) {
                            it.copy(status = TaskStatus.QUEUED, percent = 0f, bytes = 0L, message = "", waiting = false, retryAt = 0L, resumes = 0, waitingSince = 0L)
                        } else {
                            it
                        }
                    }
                }
                n = ids.size
                startWorkersLocked()
            }
        }
        if (n > 0) startService()
        return n
    }

    /** Removes finished entries (done, failed, cancelled) from the list. */
    fun clearFinished() {
        synchronized(lock) {
            _tasks.update { list -> list.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING } }
        }
    }

    // ---- workers -----------------------------------------------------------------------------------

    private fun replace(id: Long, change: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.workshopId == id) change(it) else it } }
    }

    private fun isCancelled(id: Long): Boolean = cancelled.contains(id)

    /**
     * Starts as many workers as are useful: never more than [maxParallelMods], and none for which no mod is waiting.
     * Call with [lock] held.
     */
    private fun startWorkersLocked() {
        val list = _tasks.value
        val running = list.count { it.status == TaskStatus.RUNNING }
        val now = System.currentTimeMillis()
        val queued = list.count { claimable(it, now) }
        val idle = (workerCount - running).coerceAtLeast(0) // alive, but no mod taken yet
        val wanted = minOf(maxParallelMods - workerCount, queued - idle)
        var started = 0
        while (started < wanted) {
            workerCount++
            val id = nextWorkerId++
            val delayMs = started * WORKER_STAGGER_MS
            val t = Thread({ runWorker(delayMs) }, "download-worker-$id")
            t.isDaemon = true
            t.start()
            started++
        }
    }

    /**
     * Takes the next waiting mod and marks it as running; null when there is none. A mod whose folder is being
     * written by another worker right now is left for later. Call with [lock] held.
     */
    private fun claimNextLocked(): DownloadTask? {
        val snapshot = _tasks.value
        val busyDirs = HashSet<String>()
        for (t in snapshot) {
            if (t.status == TaskStatus.RUNNING) busyDirs.add(t.installDir)
        }
        val now = System.currentTimeMillis()
        val next = snapshot.firstOrNull { claimable(it, now) && it.installDir !in busyDirs } ?: return null
        replace(next.workshopId) { it.copy(status = TaskStatus.RUNNING, waiting = false, retryAt = 0L, percent = 0f, message = tr("Connecting…")) }
        return next
    }

    private fun runWorker(startDelayMs: Long) {
        var downloader: SteamDownloader? = null
        var connections = 0 // the number of connections the downloader above was made for
        var current: DownloadTask? = null
        try {
            if (startDelayMs > 0) {
                try {
                    Thread.sleep(startDelayMs)
                } catch (e: InterruptedException) {
                    // nobody interrupts a worker that has not started yet; just go on
                }
            }
            while (true) {
                val task: DownloadTask
                synchronized(lock) {
                    // a worker that is too many for the current limit stops between two mods
                    val next = if (workerCount > maxParallelMods) null else claimNextLocked()
                    if (next == null) {
                        workerCount--
                        return
                    }
                    task = next
                }
                current = task
                // a new downloader (a new login to Steam) only when the settings changed since the last mod
                val want = connectionsPerMod()
                val existing = downloader
                val dl: SteamDownloader
                if (existing != null && want == connections) {
                    dl = existing
                } else {
                    downloader = null
                    existing?.close()
                    dl = downloaderFactory()
                    downloader = dl
                    connections = want
                }
                val noConnection = runTask(dl, task)
                current = null
                if (noConnection) {
                    // Every other item would wait through the same failed connection attempts; say so right away.
                    failQueued(tr("Could not reach Steam. Check your internet connection, then tap Retry."))
                }
            }
        } catch (e: Throwable) {
            AppLog.e("Queue", "Worker crashed", e)
            synchronized(lock) {
                workerCount = (workerCount - 1).coerceAtLeast(0)
                val id = current?.workshopId
                if (id != null) {
                    // only the mod of this worker fails; the other workers go on
                    replace(id) {
                        if (it.status == TaskStatus.RUNNING) it.copy(status = TaskStatus.FAILED, message = tr("Internal error: {0}", e.message)) else it
                    }
                    cancelled.remove(id)
                    startWorkersLocked()
                }
            }
        } finally {
            downloader?.close()
        }
    }

    /** Runs one download (with retries). Returns true when Steam could not be reached at all. */
    private fun runTask(downloader: SteamDownloader, task: DownloadTask): Boolean {
        val dir = File(task.installDir)
        // a folder that an earlier try of this download made (and that waits for the network) is still "new"
        val existedBefore = dir.exists() && task.workshopId !in husks
        val startedAt = System.currentTimeMillis()
        var progressed = false

        // not enough room is much better reported before downloading than as a half-written mod
        if (task.sizeHint > 0) {
            val parent = if (existedBefore) dir else dir.parentFile
            val free = try {
                parent?.usableSpace ?: Long.MAX_VALUE
            } catch (e: Exception) {
                Long.MAX_VALUE
            }
            val needed = task.sizeHint + task.sizeHint / 4 + 20L * 1024 * 1024
            if (free < needed) {
                husks.remove(task.workshopId)
                replace(task.workshopId) {
                    it.copy(
                        status = TaskStatus.FAILED,
                        message = "Not enough free space (need ${FileUtil.humanSize(needed)}, have ${FileUtil.humanSize(free)}).",
                    )
                }
                AppLog.w("Queue", "No space for ${task.workshopId}: need $needed, have $free")
                return false
            }
        }

        if (!existedBefore) husks.add(task.workshopId)
        dir.mkdirs()
        // An interrupted download must not look like an up-to-date mod, so the record is cleared first.
        InstallInfo.write(dir, InstallInfo.Info(task.workshopId, null, null, task.title))

        val request = DownloadRequest(task.workshopId, task.title, dir, task.expectedManifest, task.timeUpdated)
        var attempt = 1
        var outcome: DownloadOutcome
        var lastPushMs = 0L
        var lastStatus = ""
        while (true) {
            outcome = downloader.download(
                request,
                onProgress = { p ->
                    if (p.bytes > 0L) progressed = true
                    val now = System.nanoTime() / 1_000_000L
                    if (p.status != lastStatus || now - lastPushMs >= PROGRESS_PUSH_MS || p.percent >= 1f) {
                        lastStatus = p.status
                        lastPushMs = now
                        replace(task.workshopId) { it.copy(percent = p.percent, bytes = p.bytes, message = p.status) }
                    }
                },
                isCancelled = { isCancelled(task.workshopId) },
            )
            val failed = outcome as? DownloadOutcome.Failed
            if (failed != null && failed.retryable && attempt < MAX_ATTEMPTS && !isCancelled(task.workshopId)) {
                attempt++
                AppLog.w("Queue", "Download of ${task.workshopId} failed (${failed.message}); attempt $attempt of $MAX_ATTEMPTS")
                replace(task.workshopId) { it.copy(message = tr("Retrying ({0}/{1}): {2}", attempt, MAX_ATTEMPTS, failed.message)) }
                // what was downloaded stays on disk, so the next attempt continues instead of starting over
                if (!pause(retryPauseMs * (attempt - 1), task.workshopId)) {
                    outcome = DownloadOutcome.Cancelled
                    break
                }
                continue
            }
            break
        }

        var noConnection = false
        when (val result = outcome) {
            is DownloadOutcome.Success -> {
                husks.remove(task.workshopId)
                replace(task.workshopId) { it.copy(status = TaskStatus.DONE, percent = 1f, waiting = false, message = if (task.isUpdate) tr("Updated") else tr("Installed")) }
                _installed.tryEmit(task.workshopId)
            }
            is DownloadOutcome.Cancelled -> {
                discardIfNew(dir, existedBefore)
                husks.remove(task.workshopId)
                replace(task.workshopId) { it.copy(status = TaskStatus.CANCELLED, waiting = false, message = tr("Cancelled")) }
            }
            is DownloadOutcome.Failed -> {
                val now = System.currentTimeMillis()
                val drop = ResumePolicy.looksLikeDrop(
                    retryable = result.retryable,
                    noConnection = result.noConnection,
                    networkUp = networkUp(),
                    lostDuringRun = lastLossAt >= startedAt,
                    hadProgress = progressed || task.resumes > 0,
                )
                // a try that made progress starts a new wait: only a mod that never gets anywhere gives up
                val since = if (progressed || task.waitingSince == 0L) now else task.waitingSince
                val resumes = if (progressed) 0 else task.resumes
                if (drop && !isCancelled(task.workshopId) && !ResumePolicy.giveUp(now - since)) {
                    // the partial download stays on disk: the next try continues where this one stopped
                    val pause = ResumePolicy.pauseMs(resumes)
                    AppLog.w("Queue", "Download of ${task.workshopId} was cut off (${result.message}); it waits and goes on by itself")
                    replace(task.workshopId) {
                        it.copy(
                            status = TaskStatus.QUEUED, waiting = true, retryAt = now + pause, resumes = resumes + 1,
                            waitingSince = since, message = tr("Waiting for the network…"),
                        )
                    }
                    scheduleWake(pause)
                    cancelled.remove(task.workshopId)
                    return false
                }
                discardIfNew(dir, existedBefore)
                husks.remove(task.workshopId)
                AppLog.w("Queue", "Download of ${task.workshopId} failed: ${result.message}")
                replace(task.workshopId) { it.copy(status = TaskStatus.FAILED, waiting = false, message = result.message) }
                noConnection = result.noConnection
            }
        }
        cancelled.remove(task.workshopId)
        return noConnection
    }

    /** Waits [ms], but gives up early (false) when the download is cancelled meanwhile. */
    private fun pause(ms: Long, id: Long): Boolean {
        var left = ms
        while (left > 0) {
            if (isCancelled(id)) return false
            val step = minOf(left, 200L)
            try {
                Thread.sleep(step)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
            left -= step
        }
        return !isCancelled(id)
    }

    private fun failQueued(message: String) {
        synchronized(lock) {
            _tasks.update { list ->
                // a download that waits for the network keeps waiting: it is not part of this failure
                list.map { if (it.status == TaskStatus.QUEUED && !it.waiting) it.copy(status = TaskStatus.FAILED, message = message) else it }
            }
        }
    }

    /** A download that gave up while it waited: the folder this queue made for it is removed. */
    private fun discardHusk(t: DownloadTask) {
        if (t.workshopId in husks) {
            husks.remove(t.workshopId)
            discardIfNew(File(t.installDir), false)
        }
    }

    /** A folder this run created and that never became a mod is removed so no empty husks remain. */
    private fun discardIfNew(dir: File, existedBefore: Boolean) {
        if (existedBefore) return
        try {
            FileUtil.deleteRecursive(dir)
        } catch (e: Exception) {
            AppLog.w("Queue", "Could not remove ${dir.name}", e)
        }
    }
}
