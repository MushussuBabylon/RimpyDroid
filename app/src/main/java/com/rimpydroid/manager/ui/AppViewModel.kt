package com.rimpydroid.manager.ui

import android.app.Application
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimpydroid.manager.AppLog
import com.rimpydroid.manager.RimpyDroidApp
import com.rimpydroid.manager.Settings
import com.rimpydroid.manager.core.ActiveListOps
import com.rimpydroid.manager.core.Analyzer
import com.rimpydroid.manager.core.AppConfig
import com.rimpydroid.manager.core.ApplyResult
import com.rimpydroid.manager.core.CommunityRules
import com.rimpydroid.manager.core.UpdateState
import com.rimpydroid.manager.core.ResolvedInput
import com.rimpydroid.manager.core.CollectionFolders
import com.rimpydroid.manager.core.CollectionStore
import com.rimpydroid.manager.core.FolderInfo
import com.rimpydroid.manager.core.FolderSync
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.CollectionOps
import com.rimpydroid.manager.core.CollectionMember
import com.rimpydroid.manager.core.DownloadPlan
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.GameLocator
import com.rimpydroid.manager.core.ChangeNote
import com.rimpydroid.manager.core.ChangeNotes
import com.rimpydroid.manager.core.HeldMod
import com.rimpydroid.manager.core.DownloadList
import com.rimpydroid.manager.core.HistoryPreview
import com.rimpydroid.manager.core.HistoryPreviews
import com.rimpydroid.manager.core.toStepNote
import com.rimpydroid.manager.core.HeldStore
import com.rimpydroid.manager.core.Http
import com.rimpydroid.manager.core.HttpStatusException
import com.rimpydroid.manager.core.IgnoreKey
import com.rimpydroid.manager.core.IgnoreStore
import com.rimpydroid.manager.core.IgnoredProblems
import com.rimpydroid.manager.core.IncomingLinks
import com.rimpydroid.manager.core.LoadOrderHistory
import com.rimpydroid.manager.core.ModSort
import com.rimpydroid.manager.core.RecentSearches
import com.rimpydroid.manager.core.RequiredBy
import com.rimpydroid.manager.core.SaveGame
import com.rimpydroid.manager.core.SizeChecks
import com.rimpydroid.manager.core.ZipBatch
import com.rimpydroid.manager.core.ZipBatchResult
import com.rimpydroid.manager.core.ZipInstaller
import com.rimpydroid.manager.core.ZipInstallResult
import com.rimpydroid.manager.core.ZipOutcome
import com.rimpydroid.manager.core.ZipSource
import com.rimpydroid.manager.core.Issue
import com.rimpydroid.manager.core.Library
import com.rimpydroid.manager.core.ListCodec
import com.rimpydroid.manager.core.ListApplier
import com.rimpydroid.manager.core.ListEntry
import com.rimpydroid.manager.core.ListImporter
import com.rimpydroid.manager.core.ModEntry
import com.rimpydroid.manager.core.ModIndex
import com.rimpydroid.manager.core.ModList
import com.rimpydroid.manager.core.ModRow
import com.rimpydroid.manager.core.ModScanner
import com.rimpydroid.manager.core.ModSource
import com.rimpydroid.manager.core.ModelOps
import com.rimpydroid.manager.core.ModsConfigXml
import com.rimpydroid.manager.core.ModsZip
import com.rimpydroid.manager.core.NameLookup
import com.rimpydroid.manager.core.OfficialDlc
import com.rimpydroid.manager.core.ProfileStore
import com.rimpydroid.manager.core.RulesStore
import com.rimpydroid.manager.core.SearchSort
import com.rimpydroid.manager.core.StorageLayout
import com.rimpydroid.manager.core.UpdateChecker
import com.rimpydroid.manager.core.XmlUtil
import com.rimpydroid.manager.core.UpdateInfo
import com.rimpydroid.manager.core.UpdateSummary
import com.rimpydroid.manager.core.WorkshopApi
import com.rimpydroid.manager.core.WorkshopItem
import com.rimpydroid.manager.core.WorkshopUtil
import com.rimpydroid.manager.core.Trash
import com.rimpydroid.manager.core.TrashEntry
import com.rimpydroid.manager.core.TrashMove
import com.rimpydroid.manager.core.TrashRestore
import com.rimpydroid.manager.core.ZipExport
import com.rimpydroid.manager.service.DownloadQueue
import com.rimpydroid.manager.service.DownloadTask
import com.rimpydroid.manager.service.FileJobInfo
import com.rimpydroid.manager.service.FileJobResult
import com.rimpydroid.manager.service.FileJobs
import com.rimpydroid.manager.service.JobKind
import com.rimpydroid.manager.service.isWell
import com.rimpydroid.manager.service.message
import com.rimpydroid.manager.service.QueueRequest
import com.rimpydroid.manager.service.TaskStatus
import com.rimpydroid.manager.service.UpdateScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Holds everything the screens show and performs every action. Disk and network work runs on
 * background dispatchers; state is only ever replaced through the flows below.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        /** The index of the Workshop tab in the tab bar. */
        const val TAB_WORKSHOP = 1
    }

    private val settings = Settings(app)
    private val rulesStore = RulesStore(File(app.filesDir, "community-rules.json"))
    private val profiles = ProfileStore(File(app.filesDir, "lists"))
    private val ignoreStore = IgnoreStore(File(app.filesDir, "ignored-problems.json"))
    private val heldStore = HeldStore(File(app.filesDir, "held-updates.json"))

    /** The steps of undo and redo for the load order (see [LoadOrderHistory]). */
    private val history = LoadOrderHistory()

    private val _config = MutableStateFlow(settings.load())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    private val _library = MutableStateFlow(
        LibraryState(
            ignoredKeys = try { ignoreStore.load() } catch (e: Exception) { emptySet() },
            held = try { heldStore.load() } catch (e: Exception) { emptyMap() },
        ),
    )
    val library: StateFlow<LibraryState> = _library.asStateFlow()

    private val _rulesInfo = MutableStateFlow(RulesInfo())
    val rulesInfo: StateFlow<RulesInfo> = _rulesInfo.asStateFlow()

    private val _workshop = MutableStateFlow(WorkshopState(versionTag = _config.value.versionTag))
    val workshop: StateFlow<WorkshopState> = _workshop.asStateFlow()

    private val _lists = MutableStateFlow<List<ModList>>(emptyList())
    val lists: StateFlow<List<ModList>> = _lists.asStateFlow()

    // the collections that were downloaded (or added by their link), each kept as one unit
    private val collectionStore = CollectionStore(File(app.filesDir, "collections"))
    private val _collections = MutableStateFlow<List<CollectionRecord>>(emptyList())
    val collections: StateFlow<List<CollectionRecord>> = _collections.asStateFlow()

    // each collection has a folder of its own in Collections, with its own copies of its mods (see CollectionFolders)
    private val _collectionFolders = MutableStateFlow<Map<Long, FolderInfo>>(emptyMap())
    val collectionFolders: StateFlow<Map<Long, FolderInfo>> = _collectionFolders.asStateFlow()
    private val folderTick = MutableStateFlow(0)

    /** The copying, ZIP and restoring jobs that run or wait (see FileJobs). */
    val fileJobs: StateFlow<List<FileJobInfo>> = FileJobs.jobs

    private val _storage = MutableStateFlow(StorageState())
    val storage: StateFlow<StorageState> = _storage.asStateFlow()
    private var sweptLeftovers = false

    private val _page = MutableStateFlow<Page>(Page.None)
    val page: StateFlow<Page> = _page.asStateFlow()

    private val _hasStorageAccess = MutableStateFlow(true)
    val hasStorageAccess: StateFlow<Boolean> = _hasStorageAccess.asStateFlow()

    /** Workshop ids of mods installed in this session that the user has not looked at yet. */
    private val _newMods = MutableStateFlow<Set<Long>>(emptySet())
    val newMods: StateFlow<Set<Long>> = _newMods.asStateFlow()

    private val _detect = MutableStateFlow(DetectState())
    val detect: StateFlow<DetectState> = _detect.asStateFlow()

    private val _backups = MutableStateFlow<List<BackupInfo>>(emptyList())
    val backups: StateFlow<List<BackupInfo>> = _backups.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 16)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    val downloads: StateFlow<List<DownloadTask>> = DownloadQueue.tasks

    @Volatile
    private var rules: CommunityRules = CommunityRules.EMPTY

    private var loadJob: Job? = null
    private var analysisJob: Job? = null
    private var saveJob: Job? = null
    private var updatesJob: Job? = null
    private var searchJob: Job? = null
    private var listLookupJob: Job? = null

    /** "Update all" was asked for (the notification): it is done as soon as the check for updates has an answer. */
    @Volatile
    private var pendingUpdateAll = false

    /** A change of the owned DLC (from, to) that the load order has not been given yet: the next load, or [applyDlcChange], does it. */
    private var pendingDlc: Pair<List<String>, List<String>>? = null

    @Volatile
    private var configStamp = 0L
    private var pendingList: ModList? = null

    /** Items seen in searches and update checks (so that a download does not need another lookup). */
    private val known = ConcurrentHashMap<Long, WorkshopItem>()
    private val installedSinceIdle = HashSet<Long>()
    private val pendingMerges = AtomicInteger(0)

    val storageRoots: List<File> by lazy { computeStorageRoots() }

    init {
        DownloadQueue.maxDownloads = _config.value.maxDownloads
        DownloadQueue.maxParallelMods = _config.value.parallelMods
        rules = rulesStore.cached() ?: CommunityRules.EMPTY
        publishRulesInfo()
        refreshLists()
        refreshCollections()
        viewModelScope.launch { watchCollectionFolders() }
        viewModelScope.launch { FileJobs.results.collect { onJobResult(it) } }
        viewModelScope.launch { DownloadQueue.installed.collect { onInstalled(it) } }
        viewModelScope.launch { watchQueue() }
        refreshRulesIfStale()
    }

    // ---- small helpers --------------------------------------------------------------------------

    private fun say(text: String) {
        _messages.tryEmit(UiMessage(text))
    }

    private fun say(message: UiMessage) {
        _messages.tryEmit(message)
    }

    private fun describe(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> tr("No internet connection.")
        is java.net.SocketTimeoutException -> tr("The connection timed out.")
        is HttpStatusException -> if (e.code == 429) tr("Steam is limiting requests, try again in a minute.") else (e.message ?: "HTTP ${e.code}")
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun withMods(s: LibraryState, mods: List<ModEntry>): LibraryState {
        // Workshop mods by Workshop id, every other mod by the id made from its folder name (negative): see LocalIds
        return s.copy(mods = mods, workshopInstalled = CollectionOps.installedById(mods))
    }

    // ---- navigation -----------------------------------------------------------------------------

    /** The page to go back to when the page on top is closed: a mod that was opened from a collection goes back to it. */
    private var returnTo: Page? = null

    fun openPage(p: Page) {
        val here = _page.value
        // a mod opened from a collection, or from the "Required by" list of another mod, goes back to where it came from
        returnTo = if (p is Page.ModDetails && (here is Page.Collection || here is Page.ModDetails)) here else null
        _page.value = p
    }

    fun closePage() {
        _page.value = returnTo ?: Page.None
        returnTo = null
    }

    /** The page with Steam's website cannot work without Android's WebView: say so and go back. */
    fun browserUnavailable() {
        say(tr("The in-app browser needs Android System WebView, which is missing or switched off on this device. Use the Workshop tab instead."))
        closePage()
    }

    // ---- lifecycle ------------------------------------------------------------------------------

    /** Called whenever the app comes to the foreground. */
    fun onResume(hasStorage: Boolean) {
        val had = _hasStorageAccess.value
        _hasStorageAccess.value = hasStorage
        if (hasStorage && !sweptLeftovers) {
            sweptLeftovers = true
            sweepLeftovers()
        }
        val s = _library.value
        if (hasStorage && (!s.loaded || !had) && !s.loading) {
            reload()
            return
        }
        if (hasStorage && s.loaded && !s.loading && !s.dirty) syncConfigFromDisk()
    }

    /** Called when the app goes to the background: pending changes are written right away. */
    fun flushSave() {
        if (_config.value.autoSave && _library.value.dirty) {
            saveJob?.cancel()
            viewModelScope.launch { saveNow(quiet = true) }
        }
    }

    // ---- settings -------------------------------------------------------------------------------

    fun updateConfig(change: (AppConfig) -> AppConfig) {
        val old = _config.value
        val new = change(old)
        if (new == old) return
        _config.value = new
        settings.save(new)
        DownloadQueue.maxDownloads = new.maxDownloads
        DownloadQueue.maxParallelMods = new.parallelMods
        if (new.dailyUpdateCheck != old.dailyUpdateCheck) UpdateScheduler.apply(getApplication(), new.dailyUpdateCheck)
        val pathsChanged = new.gameDir != old.gameDir || new.modsDir != old.modsDir || new.configPath != old.configPath
        val dlcChanged = new.dlcChosen != old.dlcChosen || new.ownedDlc != old.ownedDlc
        if (pathsChanged) {
            reload()
        } else if (dlcChanged) {
            applyDlcChange()
        } else if (new.autoSave && !old.autoSave && _library.value.dirty) {
            scheduleSave()
        }
    }

    // ---- DLC ------------------------------------------------------------------------------------

    /**
     * The person says which DLC they own (the DLC list in Settings, the question after an update). Core and these DLC
     * stand in for a game folder the app cannot see: they join the load order, are written to ModsConfig.xml, and are
     * checked like installed mods. A DLC that is no longer owned leaves the list.
     */
    fun setOwnedDlc(ids: Collection<String>) {
        val old = _config.value
        val after = OfficialDlc.normalize(ids)
        val before = if (old.dlcChosen) old.ownedDlc else emptyList()
        if (old.dlcChosen && before == after) return
        pendingDlc = (pendingDlc?.first ?: before) to after
        updateConfig { it.copy(dlcChosen = true, ownedDlc = after, dlcPrompted = true) }
    }

    /** The question about the DLC was answered with "Not now" or closed: it is not asked again. */
    fun dismissDlcPrompt() = updateConfig { it.copy(dlcPrompted = true) }

    /** Every DLC is ticked when the RimpyDroid folder is chosen: whoever lacks one unticks it. */
    private fun allDlcIds(): List<String> = OfficialDlc.ALL.map { it.id }

    /** Brings the loaded library in line with a changed DLC choice without scanning the mods folder again. */
    private fun applyDlcChange() {
        val s = _library.value
        // a load that is running started with the old choice: run it again with the new one
        if (s.loading) {
            reload()
            return
        }
        val cfg = _config.value
        if (!s.loaded || (cfg.gameDirFile == null && cfg.modsDirFile == null)) return // the next load applies it
        val pend = pendingDlc ?: return
        pendingDlc = null
        val real = s.mods.filterNot { OfficialDlc.isStandIn(it) }
        _library.update { withMods(it, OfficialDlc.withChosen(real, cfg)) }
        val next = OfficialDlc.applyChoice(s.active, pend.first, pend.second, OfficialDlc.loadsBeforeCore(s.mods))
        if (next != s.active) setActive(next) else scheduleRecompute()
    }

    fun applyPick(purpose: PickPurpose, file: File) {
        when (purpose) {
            PickPurpose.GAME_DIR -> updateConfig { it.copy(gameDir = file.absolutePath) }
            PickPurpose.MODS_DIR -> updateConfig { it.copy(modsDir = file.absolutePath) }
            PickPurpose.CONFIG -> updateConfig { it.copy(configPath = GameLocator.configTarget(file).absolutePath) }
            PickPurpose.RIMPY_PARENT -> {
                // the page stays open when the folder cannot be made, so that another place can be chosen
                viewModelScope.launch {
                    val error = useRimpyFolder(StorageLayout.rootIn(file))
                    if (error == null) closePage() else say(error)
                }
                return
            }
        }
        closePage()
    }

    /** Where the RimpyDroid folder is made when it is not given another place: Download/RimpyDroid. */
    val defaultDataDir: String get() = settings.defaultDataDir()

    /**
     * Makes the RimpyDroid folder [root] (with Mods, Config and Lists, and the ".nomedia" file) and uses it for the
     * mods and the load order. Returns a short reason when that is not possible, otherwise null.
     */
    suspend fun useRimpyFolder(root: File): String? {
        val error = withContext(Dispatchers.IO) { StorageLayout.create(root) }
        if (error != null) return if (_hasStorageAccess.value) error else tr("Allow file access first.")
        // The game is not in a folder this app can see, so it cannot find the DLC. Every one of them is ticked from
        // the start (RimpyDroid folder = RimDroid, which has them all): whoever lacks one unticks it in Settings.
        // A choice made earlier is kept.
        if (!_config.value.dlcChosen) pendingDlc = (pendingDlc?.first ?: emptyList()) to allDlcIds()
        updateConfig {
            it.copy(
                gameDir = "",
                dataDir = root.absolutePath,
                modsDir = StorageLayout.modsDir(root).absolutePath,
                configPath = StorageLayout.configFile(root).absolutePath,
                dlcChosen = true,
                ownedDlc = if (it.dlcChosen) it.ownedDlc else allDlcIds(),
                dlcPrompted = true,
            )
        }
        return null
    }

    private var exportsIndexed = false

    /**
     * In the RimpyDroid folder an empty ".nomedia" file keeps the previews of the mods out of the phone's gallery. It is
     * made here as well, for a folder that was made before the app did that. The ZIP files that are already in Exports are
     * also shown to the media index of the phone once (see [indexZips]), for the ones that were made before the app did that
     * itself. Call from a background thread.
     */
    private fun keepOutOfGallery(cfg: AppConfig) {
        val root = cfg.rimpyRoot ?: return
        if (StorageLayout.ensureNoMedia(root)) {
            try {
                // has the gallery look at the folder again, so that previews it already knows disappear
                MediaScannerConnection.scanFile(getApplication<Application>(), arrayOf(File(root, StorageLayout.NOMEDIA).absolutePath), null, null)
            } catch (e: Exception) {
                AppLog.w("Library", "The gallery could not be told about the .nomedia file", e)
            }
        }
        if (!exportsIndexed) {
            exportsIndexed = true
            indexZips(StorageLayout.exportsDir(root).listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }?.toList().orEmpty())
        }
    }

    /**
     * Tells the media index of the phone about the ZIP files [files] (just made, or already there). The file pickers of the
     * phone, and so the one of RimDroid, list a file only when the index knows it; a file that was only written into a
     * folder is not always in it, and may not be for a long time. Can be called from any thread.
     */
    private fun indexZips(files: List<File>) {
        val paths = files.filter { it.isFile }.map { it.absolutePath }
        if (paths.isEmpty()) return
        try {
            MediaScannerConnection.scanFile(getApplication<Application>(), paths.toTypedArray(), Array(paths.size) { "application/zip" }, null)
        } catch (e: Exception) {
            AppLog.w("Library", "The media index could not be told about the ZIP files", e)
        }
    }

    private fun computeStorageRoots(): List<File> {
        val out = LinkedHashSet<File>()
        try {
            @Suppress("DEPRECATION")
            out.add(Environment.getExternalStorageDirectory())
        } catch (e: Throwable) {
            // not available
        }
        try {
            for (d in getApplication<Application>().getExternalFilesDirs(null)) {
                if (d == null) continue
                val path = d.absolutePath
                val cut = path.indexOf("/Android/")
                if (cut > 0) out.add(File(path.substring(0, cut)))
            }
        } catch (e: Throwable) {
            // ignore
        }
        return out.filter { it.isDirectory }
    }

    fun autoDetect() {
        if (_detect.value.running) return
        _detect.value = DetectState(running = true)
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                GameLocator.discover(storageRoots, maxDepth = 4, timeLimitMs = 12_000)
            }
            _detect.value = DetectState(
                running = false,
                done = true,
                gameDirs = found.gameDirs.map { it.absolutePath },
                configFiles = found.configFiles.map { it.absolutePath },
            )
        }
    }

    // ---- loading --------------------------------------------------------------------------------

    fun reload() {
        loadJob?.cancel()
        saveJob?.cancel()
        val cfg = _config.value
        if (cfg.gameDirFile == null && cfg.modsDirFile == null) {
            _library.update { LibraryState(loaded = true, ignoredKeys = it.ignoredKeys, held = it.held) }
            history.clear()
            return
        }
        loadJob = viewModelScope.launch {
            _library.update { it.copy(loading = true, message = tr("Reading mods…"), error = null) }
            try {
                val res = withContext(Dispatchers.IO) {
                    keepOutOfGallery(cfg)
                    Library.load(cfg, rules) { done, total ->
                        _library.update { s -> if (s.loading) s.copy(message = tr("Reading mods… {0} / {1}", done, total)) else s }
                    }
                }
                configStamp = withContext(Dispatchers.IO) { cfg.configFile?.takeIf { it.isFile }?.lastModified() ?: 0L }
                _library.update { s ->
                    val keptUpdates = LinkedHashMap<String, UpdateInfo>()
                    for (m in res.mods) {
                        val old = s.updates[m.key] ?: continue
                        keptUpdates[m.key] = UpdateInfo(UpdateChecker.stateFor(m, old.item), old.item)
                    }
                    withMods(s, res.mods).copy(
                        loading = false,
                        loaded = true,
                        message = "",
                        error = null,
                        game = res.game,
                        ignoredFolders = res.ignoredFolders,
                        configRead = res.configRead,
                        active = res.active,
                        savedActive = res.active,
                        baseline = res.active,
                        updates = keptUpdates,
                        updateSummary = ModelOps.summarize(keptUpdates, s.held.keys),
                        sortNotes = emptyList(),
                    )
                }
                history.clear()
                publishHistory()
                // a DLC choice made before this load finished (or before the list was read) joins the load order now
                val pend = pendingDlc
                if (pend != null) {
                    pendingDlc = null
                    val next = OfficialDlc.applyChoice(res.active, pend.first, pend.second, OfficialDlc.loadsBeforeCore(res.mods))
                    if (next != res.active) setActive(next)
                }
                scheduleRecompute()
                AppLog.i("Library", "Loaded ${res.mods.size} mods, ${res.active.size} active, game ${res.game?.raw ?: "unknown"}")
                measureModSizes()
                if (cfg.autoCheckUpdates || pendingUpdateAll) checkUpdates(manual = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("Library", "Load failed", e)
                _library.update { it.copy(loading = false, loaded = true, error = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun syncConfigFromDisk() {
        val cfg = _config.value
        val file = cfg.configFile ?: return
        viewModelScope.launch {
            val stamp = withContext(Dispatchers.IO) { if (file.isFile) file.lastModified() else 0L }
            if (stamp == configStamp) return@launch
            val ids = withContext(Dispatchers.IO) { Library.readActive(cfg) } ?: return@launch
            configStamp = stamp
            val s = _library.value
            if (s.dirty || s.loading) return@launch
            if (ids != s.active) {
                history.clear()
                _library.update { it.copy(active = ids, savedActive = ids, baseline = ids, configRead = true, undoSteps = 0, redoSteps = 0) }
                scheduleRecompute()
                say(tr("ModsConfig.xml was changed outside the app, load order refreshed."))
            }
        }
    }

    /** Rebuilds the visible rows at once and the issue list a moment later (it is the slower part). */
    private fun scheduleRecompute() {
        val s = _library.value
        val quick = ModelOps.buildRows(s.mods, s.active, s.issues, s.updates, s.held.keys)
        _library.update { it.copy(rows = quick) }
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            delay(250)
            val snap = _library.value
            val currentRules = rules
            val checkOfficial = !_config.value.ignoresOfficial
            val found = withContext(Dispatchers.Default) {
                Analyzer.analyze(snap.mods, snap.active, currentRules, snap.game, checkOfficial)
            }
            val split = IgnoredProblems.split(found, snap.ignoredKeys)
            val rows = withContext(Dispatchers.Default) { ModelOps.buildRows(snap.mods, snap.active, split.shown, snap.updates, snap.held.keys) }
            _library.update { it.copy(rawIssues = found, issues = split.shown, hiddenIssues = split.ignored, rows = rows) }
        }
    }

    // ---- load order -----------------------------------------------------------------------------

    private fun setActive(list: List<String>, message: String? = null, undoable: Boolean = false) {
        val s = _library.value
        if (list == s.active) {
            if (message != null) say(message)
            return
        }
        history.record(s.active, list)
        _library.update { it.copy(active = list, undoSteps = history.undoCount, redoSteps = history.redoCount) }
        scheduleRecompute()
        scheduleSave()
        if (message != null) {
            if (undoable) say(UiMessage(message, tr("Undo")) { undo() }) else say(message)
        }
    }

    private fun publishHistory() {
        _library.update { it.copy(undoSteps = history.undoCount, redoSteps = history.redoCount) }
    }

    /** Puts the load order back as it was before the last change (several times in a row goes further back). */
    fun undo() {
        val s = _library.value
        // what the step changes is looked at before it is taken, so that the message can name the mod
        val note = stepNote(s, history.peekUndo(s.active), tr("Undo"))
        val prev = history.undo(s.active) ?: return
        applyStep(prev, note ?: tr("Previous load order restored"))
    }

    /** The change from the enabled mods of [s] to [target], worked out (nothing is changed); the names are the mods' own. */
    private fun describeStep(s: LibraryState, target: List<String>): HistoryPreview {
        val byId = HashMap<String, ModEntry>()
        for (m in s.mods) if (m.id.isNotEmpty()) byId.putIfAbsent(m.id, m)
        return HistoryPreviews.describe(s.active, target) { id -> byId[id.trim().lowercase()]?.name ?: id }
    }

    /** The sentence that names the mod (or the mods) that a step of the history changes, e.g. "Undo: Map Preview enabled"; null when none can be named. */
    private fun stepNote(s: LibraryState, target: List<String>?, action: String): String? =
        target?.let { describeStep(s, it).toStepNote()?.text(action) }

    private val _historyPreview = MutableStateFlow<HistoryPreviewState?>(null)

    /** The preview of the next undo or redo while it is shown; null otherwise. */
    val historyPreview: StateFlow<HistoryPreviewState?> = _historyPreview.asStateFlow()

    /**
     * Shows what the next [undo] or [redo] would change, without doing it: the load order and the history stay as they
     * are (the history is only looked at, see [LoadOrderHistory.peekUndo]).
     */
    fun previewHistory(kind: HistoryKind) {
        viewModelScope.launch {
            val s = _library.value
            val state = withContext(Dispatchers.Default) {
                val target = (if (kind == HistoryKind.UNDO) history.peekUndo(s.active) else history.peekRedo(s.active)) ?: return@withContext null
                HistoryPreviewState(kind, describeStep(s, target), history.undoCount, history.redoCount)
            }
            _historyPreview.value = state
        }
    }

    fun closeHistoryPreview() {
        _historyPreview.value = null
    }

    /** "Undo" / "Redo" in the preview: the step that was shown is done. */
    fun applyHistoryPreview() {
        val state = _historyPreview.value ?: return
        _historyPreview.value = null
        if (state.kind == HistoryKind.UNDO) undo() else redo()
    }

    /** Puts back what [undo] took away. */
    fun redo() {
        val s = _library.value
        val note = stepNote(s, history.peekRedo(s.active), tr("Redo"))
        val next = history.redo(s.active) ?: return
        applyStep(next, note ?: tr("Change redone"))
    }

    private fun applyStep(list: List<String>, note: String) {
        _library.update { it.copy(active = list, undoSteps = history.undoCount, redoSteps = history.redoCount) }
        scheduleRecompute()
        scheduleSave()
        say(note)
    }

    /** "Go back to what is in ModsConfig.xml": the load order as the file had it when the app last read it. */
    fun restoreFromConfigFile() {
        val s = _library.value
        if (s.baseline.isEmpty() || s.baseline == s.active) {
            say(tr("The load order is the same as in ModsConfig.xml already."))
            return
        }
        if (_config.value.appliedCollection != 0L) updateConfig { it.copy(appliedCollection = 0L) }
        setActive(s.baseline, tr("Load order set back to what ModsConfig.xml had"), undoable = true)
    }

    fun toggle(row: ModRow) {
        if (!row.canToggle) return
        if (row.active) {
            requestDisable(listOf(row.id))
        } else {
            activate(row.id)
        }
    }

    fun activate(id: String) {
        val s = _library.value
        val r = ActiveListOps.activateWithDependencies(s.active, id, ModIndex(s.mods))
        val extra = r.added.size - 1
        setActive(r.list, if (extra > 0) (if (extra == 1) tr("Also enabled 1 required mod") else tr("Also enabled {0} required mods", extra)) else null)
    }

    fun deactivate(id: String) = requestDisable(listOf(id))

    // ---- disabling and deleting mods that others need -----------------------------------------------

    private val _dependentsAsk = MutableStateFlow<DependentsAsk?>(null)

    /** Set while the person is asked what to do with the enabled mods that need the mods that are about to go. */
    val dependentsAsk: StateFlow<DependentsAsk?> = _dependentsAsk.asStateFlow()

    /** Disables the mods [ids]. When enabled mods need them, the person is asked first (see [dependentsAsk]). */
    fun requestDisable(ids: Collection<String>) {
        val s = _library.value
        val wanted = ActiveListOps.normalize(ids.toList()).filter { it in s.active }
        if (wanted.isEmpty()) return
        val broken = RequiredBy.brokenBy(wanted, s.mods, s.active)
        if (broken.isEmpty()) {
            val note = if (wanted.size > 1) tr("Disabled {0} mods", wanted.size) else null
            setActive(ActiveListOps.deactivateAll(s.active, wanted), note, undoable = note != null)
            return
        }
        val index = ModIndex(s.mods)
        _dependentsAsk.value = DependentsAsk(DependentsKind.DISABLE, wanted.mapNotNull { index[it] }, broken)
    }

    /** The answer to [dependentsAsk]: go on, and with [alsoDisable] the mods that need them are disabled too. */
    fun confirmDependents(alsoDisable: Boolean) {
        val ask = _dependentsAsk.value ?: return
        _dependentsAsk.value = null
        val brokenIds = if (alsoDisable) ask.broken.map { it.id } else emptyList()
        when (ask.kind) {
            DependentsKind.DISABLE -> {
                val ids = ask.targets.map { it.id } + brokenIds
                val note = if (ids.size > 1) tr("Disabled {0} mods", ids.size) else null
                setActive(ActiveListOps.deactivateAll(_library.value.active, ids), note, undoable = note != null)
            }
            DependentsKind.DELETE -> deleteModsNow(ask.targets, ask.permanent, brokenIds)
        }
    }

    fun cancelDependents() {
        _dependentsAsk.value = null
    }

    fun move(id: String, kind: MoveKind) {
        val active = _library.value.active
        val list = when (kind) {
            MoveKind.TOP -> ActiveListOps.moveTo(active, id, 0)
            MoveKind.UP -> ActiveListOps.moveBy(active, id, -1)
            MoveKind.DOWN -> ActiveListOps.moveBy(active, id, 1)
            MoveKind.BOTTOM -> ActiveListOps.moveTo(active, id, active.size)
        }
        setActive(list)
    }

    fun moveAfter(id: String, anchor: String) {
        setActive(ActiveListOps.moveAfter(_library.value.active, id, anchor))
    }

    fun moveBefore(id: String, anchor: String) {
        setActive(ActiveListOps.moveBefore(_library.value.active, id, anchor))
    }

    fun sortNow() {
        viewModelScope.launch {
            val s = _library.value
            val keep = _config.value.keepOrder
            val currentRules = rules
            val out = withContext(Dispatchers.Default) { ModelOps.sortActive(s.mods, s.active, currentRules, keep) }
            if (_library.value.active != s.active) {
                // the user edited the list while it was being sorted; do not overwrite that edit with an older result
                say(tr("The list changed while sorting. Tap Sort again."))
                return@launch
            }
            _library.update { it.copy(sortNotes = out.warnings) }
            if (!out.changed) {
                say(tr("The load order is already sorted."))
                return@launch
            }
            val sorted = when (out.warnings.size) {
                0 -> tr("Load order sorted")
                1 -> tr("Load order sorted (1 conflicting rule skipped)")
                else -> tr("Load order sorted ({0} conflicting rules skipped)", out.warnings.size)
            }
            setActive(out.order, sorted, undoable = true)
        }
    }

    fun resetToOfficial() {
        val s = _library.value
        if (_config.value.appliedCollection != 0L) updateConfig { it.copy(appliedCollection = 0L) }
        if (_config.value.ignoresOfficial) {
            // The game is not in a folder this app can see: keep what already belongs to the game, drop the mods
            val keep = s.active.filter { ModelOps.isOfficialId(it) }
            setActive(keep, tr("Load order cleared"), undoable = true)
            return
        }
        setActive(ModelOps.initialActive(s.mods, rules), tr("List reset to Core and the installed DLC"), undoable = true)
    }

    fun applyFix(issue: Issue, deactivateId: String? = null) {
        val s = _library.value
        val r = ModelOps.applyFix(issue, s.active, s.mods, rules, _config.value.keepOrder, deactivateId)
        if (r == null) {
            if (issue.workshopIds.isNotEmpty()) downloadMissing(issue.workshopIds)
            return
        }
        setActive(r.active, r.note, undoable = true)
    }

    fun applySafeFixes() {
        val s = _library.value
        val r = ModelOps.applySafeFixes(s.issues, s.active, s.mods, rules, _config.value.keepOrder)
        setActive(r.active, r.note, undoable = true)
    }

    /** Deletes one mod: moved to the recycle bin, or gone for good ([permanent]). */
    fun deleteMod(mod: ModEntry, permanent: Boolean = true) = deleteMods(listOf(mod), permanent)

    private fun trashOrNull(): Trash? =
        _config.value.dataDirFile?.takeIf { _hasStorageAccess.value }?.let { Trash(StorageLayout.trashDir(it)) }

    /**
     * Deletes many mod folders at once (the Clean up tool, the Details page). Core and the DLCs are never touched, and
     * neither is a folder that is being downloaded into right now. Deleted mods also leave the load order. The person
     * chose between [permanent] deleting and the recycle bin: with the bin the folders are only moved there (a rename,
     * so it is instant) and "Undo" brings them back, enabled again as they were.
     */
    fun deleteMods(targets: List<ModEntry>, permanent: Boolean = true) {
        val wanted = targets.filter { !it.isOfficial }.distinctBy { it.key }
        if (wanted.isEmpty()) return
        // enabled mods that would be left without something they need: the person decides about them first
        val s = _library.value
        val goneKeys = wanted.map { it.key }.toSet()
        val remaining = s.mods.filter { it.key !in goneKeys }
        val removedIds = wanted.map { it.id }.filter { id -> id.isNotEmpty() && remaining.none { it.id == id } }
        val broken = RequiredBy.brokenBy(removedIds, remaining, s.active)
        if (broken.isNotEmpty()) {
            _dependentsAsk.value = DependentsAsk(DependentsKind.DELETE, wanted, broken, permanent)
            return
        }
        deleteModsNow(wanted, permanent, emptyList())
    }

    private fun deleteModsNow(wanted: List<ModEntry>, permanent: Boolean, alsoDisable: List<String>) {
        if (wanted.isEmpty()) return
        val trash = if (permanent) null else trashOrNull()
        if (!permanent && trash == null) {
            say(tr("The recycle bin needs the RimpyDroid folder and access to all files."))
            return
        }
        val activeBefore = _library.value.active
        viewModelScope.launch {
            val busy = HashSet<String>()
            for (t in DownloadQueue.tasks.value) {
                if (t.status == TaskStatus.QUEUED || t.status == TaskStatus.RUNNING) busy.add(t.installDir)
            }
            val gone = ArrayList<ModEntry>()
            val binned = ArrayList<TrashEntry>()
            var failed = 0
            var leftovers = 0
            var skipped = 0
            // why each mod that could not go to the recycle bin could not ("name": reason); the first one is told to the person
            val problems = ArrayList<String>()
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                // what an earlier move that was cut short left in the bin takes room for nothing
                if (trash != null) trash.sweepIncomplete(now)
                for (m in wanted) {
                    if (m.dir.absolutePath in busy) {
                        skipped++
                    } else if (trash != null) {
                        when (val res = trash.moveInDetailed(m.dir, m.name, m.workshopId, now)) {
                            is TrashMove.Moved -> {
                                gone.add(m)
                                binned.add(res.entry)
                                if (res.leftover) {
                                    leftovers++
                                    AppLog.w("Trash", "Part of ${m.dir.path} could not be removed after it was copied to the recycle bin")
                                }
                            }
                            is TrashMove.Failed -> {
                                failed++
                                problems.add("\"${m.name}\": ${res.message}")
                                AppLog.w("Trash", "${m.dir.path} could not be moved to the recycle bin (${res.why}): ${res.message}")
                            }
                        }
                    } else if (FileUtil.deleteRecursive(m.dir)) {
                        gone.add(m)
                    } else {
                        failed++
                    }
                }
            }
            if (gone.isNotEmpty()) {
                val goneKeys = HashSet<String>()
                for (m in gone) goneKeys.add(m.key)
                history.clear() // an old "Undo" must not bring back mods that no longer exist
                _library.update { s ->
                    val mods = s.mods.filter { it.key !in goneKeys }
                    var newActive = s.active
                    for (m in gone) {
                        // an id stays in the load order while another folder still provides it
                        if (m.id.isNotEmpty() && mods.none { it.id == m.id }) newActive = ActiveListOps.deactivate(newActive, m.id)
                    }
                    if (alsoDisable.isNotEmpty()) newActive = ActiveListOps.deactivateAll(newActive, alsoDisable)
                    val updates = s.updates.filterKeys { it !in goneKeys }
                    withMods(s, mods).copy(
                        active = newActive, updates = updates, updateSummary = ModelOps.summarize(updates, s.held.keys),
                        undoSteps = 0, redoSteps = 0,
                    )
                }
                _modSizes.update { sizes -> sizes - goneKeys }
                val open = _page.value
                if (open is Page.ModDetails && open.key in goneKeys) closePage()
                scheduleRecompute()
                scheduleSave()
            }
            val parts = ArrayList<String>()
            if (binned.isNotEmpty()) {
                parts.add(if (gone.size == 1) tr("Moved 1 mod to the recycle bin") else tr("Moved {0} mods to the recycle bin", gone.size))
            } else if (gone.isNotEmpty() || trash == null) {
                parts.add(if (gone.size == 1) tr("Deleted 1 mod") else tr("Deleted {0} mods", gone.size))
            }
            if (failed > 0) {
                // with the bin the message says what went wrong (the old "could not be deleted completely" said nothing)
                parts.add(if (trash != null) tr("{0} could not be moved to the recycle bin", failed) else tr("{0} could not be deleted completely", failed))
            }
            if (leftovers > 0) parts.add(tr("{0} could not be removed completely from the Mods folder", leftovers))
            if (skipped > 0) parts.add(tr("{0} skipped (being downloaded)", skipped))
            var text = parts.joinToString(", ")
            if (problems.isNotEmpty()) text += ". " + problems.first()
            if (binned.isNotEmpty()) {
                val activeAfter = _library.value.active
                say(UiMessage(text, tr("Undo")) { restoreDeleted(binned, activeBefore, activeAfter) })
            } else {
                say(text)
            }
            if (_page.value is Page.Storage) refreshStorage()
        }
    }

    /** "Undo" after a move to the recycle bin: the folders come back, and so does the load order when it was not changed meanwhile. */
    private fun restoreDeleted(entries: List<TrashEntry>, activeBefore: List<String>, activeAfter: List<String>) {
        val modsDir = _config.value.modsDirFile
        val trash = trashOrNull()
        if (modsDir == null || trash == null) return
        viewModelScope.launch {
            val problems = ArrayList<String>()
            val dirs = withContext(Dispatchers.IO) { restoreEntries(trash, entries, modsDir, problems) }
            val loaded = mergeRestoredNow(dirs)
            if (_library.value.active == activeAfter) setActive(activeBefore)
            var text = if (loaded.size == 1) tr("1 mod restored.") else tr("{0} mods restored.", loaded.size)
            if (problems.isNotEmpty()) text += " " + tr("{0} could not be restored.", problems.size) + " " + problems.first()
            say(text)
            if (_page.value is Page.Storage) refreshStorage()
        }
    }

    /** Brings [entries] out of the bin into [modsDir]. The folders that came back are returned; why the others did not is added to [problems] ("name": reason). */
    private fun restoreEntries(trash: Trash, entries: List<TrashEntry>, modsDir: File, problems: MutableList<String>): List<File> {
        val dirs = ArrayList<File>()
        for (e in entries) {
            when (val res = trash.restoreDetailed(e, modsDir)) {
                is TrashRestore.Restored -> {
                    dirs.add(res.folder)
                    if (res.leftover) AppLog.w("Trash", "Part of ${e.dir.path} could not be deleted after the mod was restored")
                }
                is TrashRestore.Failed -> {
                    problems.add("\"${e.name}\": ${res.message}")
                    AppLog.w("Trash", "${e.dir.path} could not be restored (${res.why}): ${res.message}")
                }
            }
        }
        return dirs
    }

    /** Takes every enabled mod that does not fit the game version out of the load order. The files stay; Undo is offered. */
    fun disableIncompatible() {
        val s = _library.value
        val ids = com.rimpydroid.manager.core.Cleanup.incompatibleActiveIds(s.mods, s.active, s.game)
        if (ids.isEmpty()) {
            say(tr("None of the enabled mods is incompatible with this game version."))
            return
        }
        val note = if (ids.size == 1) tr("Disabled 1 incompatible mod") else tr("Disabled {0} incompatible mods", ids.size)
        setActive(ActiveListOps.deactivateAll(s.active, ids), note, undoable = true)
    }

    // ---- saving ---------------------------------------------------------------------------------

    private fun scheduleSave() {
        if (!_config.value.autoSave) return
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(700)
            saveNow(quiet = true)
        }
    }

    fun save() {
        viewModelScope.launch { saveNow(quiet = false) }
    }

    /** One save at a time: the file is written through a fixed temporary name, two writers would trip over each other. */
    private val saveLock = Mutex()

    private suspend fun saveNow(quiet: Boolean): Boolean = saveLock.withLock {
        val cfg = _config.value
        val s = _library.value // read after the lock is ours, so it is the newest list
        if (cfg.configFile == null) {
            if (!quiet) say(tr("Choose the ModsConfig.xml location in Settings first."))
            return@withLock false
        }
        if (quiet && !s.dirty) return@withLock true
        try {
            // Once started, the write is finished and recorded even if a newer edit cancels the job that started it.
            withContext(Dispatchers.IO + NonCancellable) {
                Library.save(cfg, s.game, s.mods, s.active)
                configStamp = cfg.configFile?.lastModified() ?: 0L
            }
            _library.update { it.copy(savedActive = s.active, configRead = true) }
            if (!quiet) say(tr("Saved {0} mods to ModsConfig.xml", s.active.size))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("Save", "Could not write ModsConfig.xml", e)
            say(tr("Could not save the load order: {0}", e.message))
            false
        }
    }

    // ---- backups ----------------------------------------------------------------------------------

    fun refreshBackups() {
        viewModelScope.launch {
            val cfg = _config.value
            _backups.value = withContext(Dispatchers.IO) { listBackups(cfg) }
        }
    }

    private fun listBackups(cfg: AppConfig): List<BackupInfo> {
        val file = cfg.configFile ?: return emptyList()
        val dir = file.absoluteFile.parentFile ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith(file.name + ".bak-") } ?: return emptyList()
        return files.sortedByDescending { it.name }.map { f ->
            BackupInfo(f, f.lastModified(), ModsConfigXml.read(f)?.activeMods?.size ?: 0)
        }
    }

    fun restoreBackup(b: BackupInfo) {
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) { ModsConfigXml.read(b.file) }
            if (data == null) {
                say(tr("That backup could not be read."))
                return@launch
            }
            if (_config.value.appliedCollection != 0L) updateConfig { it.copy(appliedCollection = 0L) }
            setActive(ActiveListOps.normalize(data.activeMods), tr("Backup loaded"), undoable = true)
            closePage()
        }
    }

    fun deleteBackup(b: BackupInfo) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { b.file.delete() }
            refreshBackups()
        }
    }

    // ---- updates ----------------------------------------------------------------------------------

    fun checkUpdates(manual: Boolean) {
        val s = _library.value
        val targets = s.mods.filter { !it.isOfficial && it.workshopId != null }
        if (targets.isEmpty()) {
            pendingUpdateAll = false
            if (manual) say(tr("No Workshop mods were found in the Mods folder."))
            return
        }
        if (s.checkingUpdates) return
        updatesJob = viewModelScope.launch {
            _library.update { it.copy(checkingUpdates = true) }
            try {
                val result = withContext(Dispatchers.IO) { UpdateChecker.check(targets) }
                for (info in result.values) {
                    val item = info.item
                    if (item != null) known[item.id] = item
                }
                val summary = ModelOps.summarize(result, _library.value.held.keys)
                _library.update { it.copy(updates = result, updateSummary = ModelOps.summarize(result, it.held.keys), checkingUpdates = false) }
                scheduleRecompute()
                if (pendingUpdateAll) {
                    pendingUpdateAll = false
                    updateAll(false)
                } else if (manual) {
                    say(describeUpdates(summary))
                }
            } catch (e: CancellationException) {
                pendingUpdateAll = false
                _library.update { it.copy(checkingUpdates = false) }
                throw e
            } catch (e: Exception) {
                pendingUpdateAll = false
                _library.update { it.copy(checkingUpdates = false) }
                AppLog.w("Updates", "Check failed", e)
                if (manual) say(tr("Could not check for updates: {0}", describe(e)))
            }
        }
    }

    private fun describeUpdates(s: UpdateSummary): String {
        val parts = ArrayList<String>()
        parts.add(if (s.available == 0) tr("All tracked mods are up to date") else if (s.available == 1) tr("1 update available") else tr("{0} updates available", s.available))
        if (s.held > 0) parts.add(tr("{0} held back", s.held))
        if (s.untracked > 0) parts.add(tr("{0} without a version record", s.untracked))
        if (s.unavailable > 0) parts.add(tr("{0} no longer on the Workshop", s.unavailable))
        return parts.joinToString(". ") + "."
    }

    fun updateAll(includeUntracked: Boolean) {
        val s = _library.value
        val dir = _config.value.modsDirFile
        if (dir == null) {
            say(tr("Choose the RimWorld folder first (Settings)."))
            return
        }
        val plans = ModelOps.updatePlans(s.mods, s.updates, dir, includeUntracked, s.held.keys, _config.value.workshopFolders)
        if (plans.isEmpty()) {
            say(if (s.updateSummary.held > 0) tr("Nothing to update: the updates that are left are held back.") else tr("Nothing to update."))
            return
        }
        enqueuePlans(plans)
    }

    /**
     * "Update all" of the notification: the app was opened for it, so the mods are read and checked first (when that has
     * not happened yet), and everything that has an update (and is not held back) is downloaded.
     */
    fun updateAllWhenReady() {
        pendingUpdateAll = true
        val s = _library.value
        if (s.loaded && !s.loading) checkUpdates(manual = false)
    }

    // ---- holding back updates, change notes -------------------------------------------------------------

    /** The mod stays at the version it has now: "Update all" and the daily notice leave it out. */
    fun holdUpdates(mod: ModEntry) {
        val id = mod.workshopId ?: return
        setHeld(_library.value.held + (id to HeldMod(id, mod.name, System.currentTimeMillis())))
        say(tr("Updates of \"{0}\" are held back.", mod.name))
    }

    fun releaseHold(workshopId: Long) {
        val name = _library.value.held[workshopId]?.name.orEmpty()
        setHeld(_library.value.held - workshopId)
        say(tr("Updates of \"{0}\" are no longer held back.", name.ifBlank { workshopId.toString() }))
    }

    private fun setHeld(map: Map<Long, HeldMod>) {
        _library.update { it.copy(held = map, updateSummary = ModelOps.summarize(it.updates, map.keys)) }
        scheduleRecompute()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                heldStore.save(map)
            } catch (e: Exception) {
                AppLog.w("Updates", "The held mods could not be saved", e)
            }
        }
    }

    private val noteCache = ConcurrentHashMap<Long, List<ChangeNote>>()

    /** What Steam's change notes of a Workshop item say (newest first); empty when there are none, null when the page could not be read. */
    suspend fun changeNotes(workshopId: Long): List<ChangeNote>? {
        noteCache[workshopId]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val html = Http.getString(ChangeNotes.url(workshopId), 30_000, 2 * 1024 * 1024)
                ChangeNotes.parse(html).also { noteCache[workshopId] = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Updates", "The change notes could not be read", e)
                null
            }
        }
    }

    /** Updates a mod, or fetches it again when its version is unknown (only changed files are transferred). */
    fun downloadForMod(mod: ModEntry) {
        val id = mod.workshopId ?: return
        val item = known[id]
        if (item != null && item.isAvailable) {
            enqueueItems(listOf(item))
        } else {
            fetchAndEnqueue(listOf(id))
        }
    }

    // ---- downloads --------------------------------------------------------------------------------

    private val _sizeAsk = MutableStateFlow<SizeAsk?>(null)

    /** Set while the person is asked whether a big batch of downloads is to start (see [SizeChecks]). */
    val sizeAsk: StateFlow<SizeAsk?> = _sizeAsk.asStateFlow()

    /** The free room where the mods go, 0 when it cannot be read. */
    private fun freeSpace(): Long {
        var probe: File? = _config.value.modsDirFile
        while (probe != null && !probe.exists()) probe = probe.parentFile
        return try {
            probe?.usableSpace ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    fun confirmSizeAsk() {
        val ask = _sizeAsk.value ?: return
        _sizeAsk.value = null
        enqueueNow(ask.plans)
    }

    fun cancelSizeAsk() {
        _sizeAsk.value = null
        pendingList = null
        say(tr("Download cancelled."))
    }

    /** Starts [plans], after asking when they are big: "about 2.3 GB, you have 1.1 GB free". */
    private fun enqueuePlans(plans: List<DownloadPlan>) {
        if (plans.isEmpty()) return
        val all = (_sizeAsk.value?.plans.orEmpty() + plans).distinctBy { it.workshopId }
        val check = SizeChecks.check(all, freeSpace())
        if (check.worthAsking) {
            _sizeAsk.value = SizeAsk(all, check)
            return
        }
        enqueueNow(plans)
    }

    private fun enqueueNow(plans: List<DownloadPlan>) {
        if (plans.isEmpty()) return
        DownloadQueue.maxDownloads = _config.value.maxDownloads
        val added = DownloadQueue.enqueue(
            plans.map {
                QueueRequest(it.workshopId, it.title, it.installDir, it.isUpdate, it.expectedManifest, it.timeUpdated, it.sizeHint)
            },
        )
        if (added == 0) {
            say(tr("Already in the download queue."))
        } else {
            say(if (added == 1) tr("1 download queued.") else tr("{0} downloads queued.", added))
        }
    }

    private fun enqueueItems(items: List<WorkshopItem>) {
        val dir = _config.value.modsDirFile
        if (dir == null) {
            say(tr("Choose the RimWorld folder first (Settings)."))
            return
        }
        if (!_hasStorageAccess.value) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        val collections = items.filter { it.isCollection }
        if (collections.isNotEmpty()) {
            // A collection has no files of its own: it is downloaded as the mods it lists.
            viewModelScope.launch {
                try {
                    val res = withContext(Dispatchers.IO) { WorkshopApi.resolveIds(collections.map { it.id }) }
                    for (i in res.items) known[i.id] = i
                    // a collection that is downloaded is kept as one unit in the Collections tab
                    rememberCollections(collections, res.items)
                    enqueueItems(items.filter { !it.isCollection } + res.items)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("Download", "Lookup failed", e)
                    say(tr("Could not reach Steam: {0}", describe(e)))
                }
            }
            return
        }
        val plans = ModelOps.plans(items, _library.value.mods, dir, _config.value.workshopFolders)
        if (plans.isEmpty()) {
            say(tr("Nothing can be downloaded from that."))
            return
        }
        enqueuePlans(plans)
    }

    private fun fetchAndEnqueue(ids: List<Long>, onLookupFailed: (() -> Unit)? = null) {
        viewModelScope.launch {
            try {
                // collections among the ids become the mods they list
                val res = withContext(Dispatchers.IO) { WorkshopApi.resolveIds(ids) }
                for (i in res.items) known[i.id] = i
                val skipped = res.notes.count { !it.startsWith("Collection ") }
                if (res.items.isEmpty()) {
                    say(if (skipped > 0) tr("{0} item(s) are no longer available on the Workshop.", skipped) else tr("Nothing can be downloaded from that."))
                    return@launch
                }
                if (skipped > 0) say(tr("{0} item(s) are no longer available on the Workshop.", skipped))
                enqueueItems(res.items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Download", "Lookup failed", e)
                say(tr("Could not reach Steam: {0}", describe(e)))
                onLookupFailed?.invoke()
            }
        }
    }

    private val _workshopQueue = MutableStateFlow<List<Long>>(emptyList())

    /**
     * The Workshop mods marked with the "+" in the Steam browser, in the order they were marked (see [DownloadList]). They
     * are downloaded together by [downloadWorkshopQueue]. It is kept while the browser is closed and opened again, and is
     * gone when the app is closed: it is a shopping list for this visit, not something to keep.
     */
    val workshopQueue: StateFlow<List<Long>> = _workshopQueue.asStateFlow()

    /** The "+" of the mod [id] was switched on or off. A full list says so and does not take another mod. */
    fun queueWorkshop(id: Long, on: Boolean) {
        var refused = false
        _workshopQueue.update { list ->
            refused = false
            if (on) {
                val next = DownloadList.add(list, id)
                if (next === list && DownloadList.valid(id) && id !in list) refused = true
                next
            } else {
                DownloadList.remove(list, id)
            }
        }
        if (refused) say(tr("The download list is full ({0} mods). Download these first.", DownloadList.MAX))
    }

    /** Takes every mod off the download list. */
    fun clearWorkshopQueue() {
        _workshopQueue.value = emptyList()
    }

    /**
     * Download in the Steam browser: the mods of the download list, and [open], the mod whose page is open (null when none is).
     * The list is emptied at once, so that a second tap cannot download the same mods again; when Steam cannot be reached the
     * mods are put back, so nothing the person marked is lost.
     */
    fun downloadWorkshopQueue(open: Long?) {
        val marked = _workshopQueue.value
        val ids = DownloadList.toDownload(marked, open)
        if (ids.isEmpty()) return
        _workshopQueue.value = emptyList()
        // only what the person marked comes back: the mod of the open page is one tap away anyway
        fetchAndEnqueue(ids) { _workshopQueue.update { DownloadList.restore(it, marked) } }
    }

    /** Downloads Workshop items by id (missing dependencies, missing mods of a list). */
    fun downloadMissing(ids: List<Long>) {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) {
            say(tr("None of the missing mods has a Workshop link."))
            return
        }
        fetchAndEnqueue(distinct)
    }

    fun downloadAllMissing() {
        downloadMissing(ModelOps.downloadableIds(_library.value.issues))
    }

    fun downloadItem(item: WorkshopItem) = enqueueItems(listOf(item))

    fun downloadItems(items: List<WorkshopItem>) = enqueueItems(items)

    fun cancelDownload(id: Long) = DownloadQueue.cancel(id)

    fun cancelAllDownloads() = DownloadQueue.cancelAll()

    fun retryFailedDownloads() {
        val n = DownloadQueue.retryFailed()
        if (n == 0) say(tr("No failed downloads."))
    }

    fun clearFinishedDownloads() = DownloadQueue.clearFinished()

    private fun onInstalled(workshopId: Long) {
        installedSinceIdle.add(workshopId)
        val task = DownloadQueue.tasks.value.firstOrNull { it.workshopId == workshopId } ?: return
        pendingMerges.incrementAndGet()
        viewModelScope.launch {
            try {
                val game = _library.value.game
                val entry = withContext(Dispatchers.IO) { ModScanner.loadOne(File(task.installDir), ModSource.LOCAL, game) }
                if (entry == null) {
                    AppLog.w("Library", "Installed ${task.installDir} but it has no readable About.xml")
                    return@launch
                }
                _library.update { mergeEntry(it, entry) }
                if (!task.isUpdate) _newMods.update { it + workshopId }
                scheduleRecompute()
                measureOne(entry)
            } finally {
                pendingMerges.decrementAndGet()
            }
            // not part of the merge above: a big copy must not hold back the message that the downloads are done
            copyToCollectionFolders(workshopId)
        }
    }

    private fun mergeEntry(s: LibraryState, entry: ModEntry): LibraryState {
        val mods = s.mods.filter { it.key != entry.key } + entry
        val item = entry.workshopId?.let { known[it] }
        val updates = if (item != null) {
            s.updates + (entry.key to UpdateInfo(UpdateChecker.stateFor(entry, item), item))
        } else {
            s.updates - entry.key
        }
        return withMods(s, mods).copy(updates = updates, updateSummary = ModelOps.summarize(updates, s.held.keys))
    }

    private suspend fun watchQueue() {
        var wasBusy = false
        DownloadQueue.tasks.collect { list ->
            val busy = list.any { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }
            if (wasBusy && !busy) {
                wasBusy = false
                // the last "installed" event and the reading of the new folder arrive a moment later
                delay(500)
                while (pendingMerges.get() > 0) delay(100)
                if (!DownloadQueue.isBusy) onQueueIdle(DownloadQueue.tasks.value)
            } else {
                wasBusy = busy
            }
        }
    }

    private fun onQueueIdle(tasks: List<DownloadTask>) {
        val ok = installedSinceIdle.size
        installedSinceIdle.clear()
        val failed = tasks.count { it.status == TaskStatus.FAILED }
        if (ok > 0 || failed > 0) {
            val installed = if (ok == 1) tr("1 mod installed") else tr("{0} mods installed", ok)
            val text = when {
                failed == 0 -> installed
                ok == 0 -> tr("{0} failed", failed)
                else -> tr("{0}, {1} failed", installed, failed)
            }
            if (failed > 0) say(UiMessage(text, tr("Retry")) { retryFailedDownloads() }) else say(text)
        }
        val list = pendingList
        if (list != null) {
            pendingList = null
            applyList(list)
        }
    }

    // ---- collections --------------------------------------------------------------------------------

    fun refreshCollections() {
        viewModelScope.launch {
            _collections.value = withContext(Dispatchers.IO) {
                try {
                    collectionStore.all()
                } catch (e: Exception) {
                    emptyList()
                }
            }
        }
    }

    /** Writes collection [id] down, or brings its record up to date, with [items] as its mods. */
    private suspend fun saveCollection(id: Long, title: String, items: List<WorkshopItem>): CollectionRecord {
        val now = System.currentTimeMillis()
        val record = withContext(Dispatchers.IO) {
            val old = collectionStore.get(id)
            val made = CollectionRecord(
                id = id,
                title = title.ifBlank { old?.title ?: id.toString() },
                members = items.map { CollectionMember(it.id, it.title) }.distinctBy { it.id },
                addedAt = old?.addedAt ?: now,
                updatedAt = now,
                order = old?.order.orEmpty(),
            ).let { r -> r.copy(order = r.order.filter { it in r.memberIds }) }
            collectionStore.save(made)
            made
        }
        _collections.value = withContext(Dispatchers.IO) { collectionStore.all() }
        // the mods that are installed already get their copies in the folder of the collection; the ones that are
        // downloaded next are copied when they arrive (see onInstalled). Apart, so that downloads do not wait for it
        if (_config.value.autoCopyCollections) requestCopy(record, null, quiet = true)
        return record
    }

    /**
     * Keeps [collections] that are being downloaded as units in the Collections tab. [members] are the mods of the
     * collection when there is one collection and they are known already; otherwise each collection is read again.
     */
    private fun rememberCollections(collections: List<WorkshopItem>, members: List<WorkshopItem>?) {
        if (collections.isEmpty()) return
        viewModelScope.launch {
            try {
                for (c in collections) {
                    val items = if (collections.size == 1 && members != null) {
                        members
                    } else {
                        withContext(Dispatchers.IO) { WorkshopApi.resolveIds(listOf(c.id)).items }
                    }
                    if (items.isNotEmpty()) saveCollection(c.id, c.title, items)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Collections", "A downloaded collection could not be kept", e)
            }
        }
    }

    /** The "Download N mods" button of pasted links or a collection: downloads [items] and keeps the collections that were pasted. */
    fun downloadResolved(res: ResolvedInput, items: List<WorkshopItem>) {
        enqueueItems(items)
        val asked = _workshop.value.asked
        val pasted = res.collections.filter { it.id in asked }
        // when other things were pasted too, the mods of the result are not all this collection's: read it on its own
        rememberCollections(pasted, if (pasted.size == asked.size) res.items else null)
    }

    /** What of [items] still has to be downloaded: not installed yet, or installed with a newer version on the Workshop. */
    private fun membersToGet(items: List<WorkshopItem>): List<WorkshopItem> {
        val s = _library.value
        return items.filter { item ->
            val installed = s.workshopInstalled[item.id]
            installed == null || s.updates[installed.key]?.state == UpdateState.UPDATE_AVAILABLE
        }
    }

    /** Adds the collections of the links or ids in [text] to the Collections tab; with [download] their missing mods are downloaded. */
    fun addCollections(text: String, download: Boolean) {
        val ids = WorkshopUtil.extractIds(text).distinct()
        if (ids.isEmpty()) {
            say(tr("No Workshop link or id found in that text."))
            return
        }
        viewModelScope.launch {
            try {
                var added = 0
                var lastTitle = ""
                val toGet = ArrayList<WorkshopItem>()
                for (id in ids) {
                    val res = withContext(Dispatchers.IO) { WorkshopApi.resolveIds(listOf(id)) }
                    val collection = res.collections.firstOrNull { it.id == id } ?: continue
                    for (i in res.items) known[i.id] = i
                    saveCollection(id, collection.title, res.items)
                    added++
                    lastTitle = collection.title
                    toGet.addAll(membersToGet(res.items))
                }
                when (added) {
                    0 -> say(tr("That is not a Workshop collection."))
                    1 -> say(tr("Collection \"{0}\" added.", lastTitle))
                    else -> say(tr("{0} collections added.", added))
                }
                if (download && toGet.isNotEmpty()) enqueueItems(toGet.distinctBy { it.id })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Collections", "A collection could not be added", e)
                say(tr("Could not reach Steam: {0}", describe(e)))
            }
        }
    }

    /**
     * Reads collection [id] from Steam again and keeps its record up to date. Returns what has to be downloaded
     * (nothing when the collection is gone), or null when Steam could not be asked.
     */
    private suspend fun refreshCollection(id: Long, announce: Boolean): List<WorkshopItem>? {
        val old = _collections.value.firstOrNull { it.id == id } ?: return emptyList()
        try {
            val res = withContext(Dispatchers.IO) { WorkshopApi.resolveIds(listOf(id)) }
            val fresh = res.collections.firstOrNull { it.id == id }
            if (fresh == null || res.items.isEmpty()) {
                say(tr("Collection \"{0}\" is empty or no longer on the Workshop.", old.title))
                return emptyList()
            }
            for (i in res.items) known[i.id] = i
            val record = saveCollection(id, fresh.title, res.items)
            val diff = CollectionOps.diff(old, record.members)
            val toGet = membersToGet(res.items)
            if (announce) {
                if (!diff.isEmpty) {
                    say(tr("\"{0}\": {1} added, {2} removed on the Workshop.", record.title, diff.added.size, diff.removed.size))
                } else if (toGet.isEmpty()) {
                    say(tr("\"{0}\" is up to date.", record.title))
                }
            }
            return toGet
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("Collections", "A collection could not be read", e)
            say(tr("Could not reach Steam: {0}", describe(e)))
            return null
        }
    }

    /**
     * Reads the collection again and gets what is new in it or has a newer version. An own collection has no page on
     * Steam to read: its missing mods are got.
     */
    fun updateCollection(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            if (record.own) {
                val installed = _library.value.workshopInstalled
                val missing = record.memberIds.filter { it !in installed }
                if (missing.isEmpty()) say(tr("Every mod of \"{0}\" is installed.", record.title)) else fetchOrRestore(id, record.title, emptyList(), missing)
                return@launch
            }
            val toGet = refreshCollection(id, announce = true) ?: return@launch
            if (toGet.isNotEmpty()) fetchOrRestore(id, record.title, toGet)
        }
    }

    /** [updateCollection] for every collection, one after the other (Steam limits how fast it answers). */
    fun updateAllCollections() {
        val records = _collections.value
        if (records.isEmpty()) return
        viewModelScope.launch {
            val toGet = LinkedHashMap<Long, WorkshopItem>()
            val installed = _library.value.workshopInstalled
            val ownMissing = LinkedHashSet<Long>()
            for (r in records) {
                if (r.own) {
                    ownMissing.addAll(r.memberIds.filter { it !in installed })
                    continue
                }
                val items = refreshCollection(r.id, announce = false) ?: break
                for (i in items) toGet.putIfAbsent(i.id, i)
            }
            if (toGet.isEmpty() && ownMissing.isEmpty()) {
                say(tr("All collections are up to date."))
            } else {
                fetchOrRestore(0L, tr("Collections"), toGet.values.toList(), ownMissing)
            }
        }
    }

    /**
     * Gets what [items] (to be downloaded) and [ids] (mods known only by their Workshop id) stand for. A mod that is
     * not installed but has a copy in the folder of some collection is brought back from there, which is quicker than a
     * download and needs no connection; everything else is downloaded.
     */
    private suspend fun fetchOrRestore(collectionId: Long, title: String, items: List<WorkshopItem>, ids: Collection<Long> = emptyList()) {
        val installed = _library.value.workshopInstalled
        val missing = (items.map { it.id } + ids).filter { it !in installed }.distinct()
        val dir = collectionsDirOrNull()
        val inFolders: Set<Long> = if (dir != null && missing.isNotEmpty() && _hasStorageAccess.value && _config.value.modsDirFile != null) {
            withContext(Dispatchers.IO) {
                try {
                    CollectionFolders.available(dir, missing)
                } catch (e: Exception) {
                    emptySet()
                }
            }
        } else {
            emptySet()
        }
        if (inFolders.isNotEmpty()) submitRestore(collectionId, title, inFolders)
        val rest = items.filter { it.id !in inFolders }
        if (rest.isNotEmpty()) enqueueItems(rest)
        val wanted = ids.filter { it !in inFolders && it !in installed && rest.none { r -> r.id == it } }.distinct()
        // a mod from outside the Workshop (its id is not positive) has nothing to download: only a copy in a folder brings it back
        val lost = wanted.count { it <= 0 }
        if (lost > 0) say(tr("{0} mod(s) from outside the Workshop are missing and have no copy in a collection folder, so they cannot be downloaded.", lost))
        val restIds = wanted.filter { it > 0 }
        if (restIds.isNotEmpty()) fetchAndEnqueue(restIds)
    }

    /**
     * Makes the installed mods of a collection the load order ([replace]), or adds them to it, with the installed mods
     * they need, and sorts the result. The Core and the DLC that are listed already stay. When an order was saved for
     * the collection (see [saveCollectionOrder]) the mods are put in that order and the sort keeps it as far as the
     * rules of the mods allow.
     */
    fun applyCollection(id: Long, replace: Boolean) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        val s = _library.value
        val resolved = ListApplier.resolve(CollectionOps.asList(record), s.mods, skipOfficial = _config.value.ignoresOfficial)
        if (resolved.activeIds.isEmpty()) {
            say(tr("None of the mods of \"{0}\" is installed yet.", record.title))
            return
        }
        val saved = CollectionOps.hasSavedOrder(record)
        val index = ModIndex(s.mods)
        var list: List<String> = if (replace) s.active.filter { ModelOps.isOfficialId(it) } else s.active
        for (modId in resolved.activeIds) list = ActiveListOps.activateWithDependencies(list, modId, index).list
        val sorted = ModelOps.sortActive(s.mods, list, rules, _config.value.keepOrder || saved).order
        updateConfig { it.copy(appliedCollection = id) }
        if (!replace && sorted == s.active) {
            say(tr("All installed mods of \"{0}\" are enabled already.", record.title))
        } else {
            val note = when {
                saved && replace -> tr("Applied \"{0}\" in the order you saved", record.title)
                saved -> tr("Enabled \"{0}\" in the order you saved", record.title)
                replace -> tr("Applied \"{0}\" and sorted", record.title)
                else -> tr("Enabled \"{0}\" and sorted", record.title)
            }
            setActive(sorted, note, undoable = true)
        }
        if (resolved.missing.isNotEmpty()) {
            say(tr("{0} mods of \"{1}\" are not installed yet. Update downloads them.", resolved.missing.size, record.title))
        }
    }

    /** Remembers the order that the mods of collection [id] have in the load order now, for the next time it is applied. */
    fun saveCollectionOrder(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        val s = _library.value
        val updated = CollectionOps.rememberOrder(record, s.active, s.workshopInstalled, System.currentTimeMillis())
        if (updated === record) {
            say(tr("None of the mods of \"{0}\" is enabled, so there is no order to save.", record.title))
            return
        }
        viewModelScope.launch {
            saveRecord(updated)
            say(tr("Order saved for \"{0}\".", record.title))
        }
    }

    /** The banner of the Mods tab is closed: the collection that was applied is no longer asked about. */
    fun dismissAppliedCollection() = updateConfig { it.copy(appliedCollection = 0L) }

    private suspend fun saveRecord(record: CollectionRecord) {
        withContext(Dispatchers.IO) { collectionStore.save(record) }
        _collections.value = withContext(Dispatchers.IO) { collectionStore.all() }
        folderTick.update { it + 1 }
    }

    // ---- the person's own collections ----------------------------------------------------------------------

    /**
     * Makes a collection of your own called [title]: empty, or with the mods of the load order ([fromLoadOrder], in
     * that order, which is remembered as the order of the collection). Opens it.
     */
    fun createCollection(title: String, fromLoadOrder: Boolean, extraIds: List<Long> = emptyList(), open: Boolean = true) {
        val s = _library.value
        val members = ArrayList<CollectionMember>()
        if (fromLoadOrder) {
            val index = ModIndex(s.mods)
            for (pid in s.active) {
                val mod = index[pid] ?: continue
                // a mod from outside the Workshop is a member too: its folder name is what it is known by
                members.add(CollectionOps.memberOf(mod) ?: continue)
            }
        }
        for (id in extraIds) members.add(memberFor(id))
        val now = System.currentTimeMillis()
        val made = CollectionOps.createOwn(title, members, _collections.value, now)
        val record = if (fromLoadOrder) made.copy(order = made.memberIds.filter { id -> members.take(members.size - extraIds.size).any { it.id == id } }) else made
        viewModelScope.launch {
            saveRecord(record)
            if (record.members.isNotEmpty() && _config.value.autoCopyCollections) requestCopy(record, null, quiet = true)
            say(tr("Collection \"{0}\" made.", record.title))
            if (open) openPage(Page.Collection(record.id))
        }
    }

    /** An own collection with the mods of Workshop collection [id]: yours to change, and Steam does not reset it. */
    fun copyCollectionAsOwn(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        val made = CollectionOps.copyAsOwn(record, _collections.value, System.currentTimeMillis())
        viewModelScope.launch {
            saveRecord(made)
            requestCopy(made, null, quiet = true)
            say(tr("Collection \"{0}\" made.", made.title))
            openPage(Page.Collection(made.id))
        }
    }

    /**
     * The member of a collection that [id] stands for: an installed mod (a Workshop mod, or a local one with the id
     * made from its folder name), or a Workshop mod that is not installed (its title is what was seen of it).
     */
    private fun memberFor(id: Long): CollectionMember {
        _library.value.workshopInstalled[id]?.let { mod -> CollectionOps.memberOf(mod)?.let { return it } }
        return CollectionMember(id, known[id]?.title.orEmpty())
    }

    /** Adds the installed mods with the ids [ids] (Workshop ids, or the ids of local mods) to your own collection [id]; each gets its copy in the folder. */
    fun addToCollection(id: Long, ids: List<Long>) {
        val record = _collections.value.firstOrNull { it.id == id && it.own } ?: return
        val members = ids.distinct().map { memberFor(it) }
        val updated = CollectionOps.withMembers(record, members, System.currentTimeMillis())
        if (updated === record) {
            say(tr("Already in \"{0}\".", record.title))
            return
        }
        val added = updated.members.size - record.members.size
        viewModelScope.launch {
            saveRecord(updated)
            if (_config.value.autoCopyCollections) requestCopy(updated, members.map { it.id }.toSet(), quiet = true)
            say(if (added == 1) tr("1 mod added to \"{0}\".", record.title) else tr("{0} mods added to \"{1}\".", added, record.title))
        }
    }

    /**
     * Takes the mods [ids] out of your own collection [id]. A mod's copy in the folder of the collection goes too when
     * the mod is in the Mods folder as well; when the copy in the folder is the only one, it stays.
     */
    fun removeFromCollection(id: Long, ids: Collection<Long>) {
        val record = _collections.value.firstOrNull { it.id == id && it.own } ?: return
        val set = ids.toSet()
        val updated = CollectionOps.withoutMembers(record, set, System.currentTimeMillis())
        if (updated === record) return
        viewModelScope.launch {
            saveRecord(updated)
            val dir = collectionsDirOrNull()
            val installed = _library.value.workshopInstalled
            if (dir != null && _hasStorageAccess.value) {
                withContext(Dispatchers.IO) {
                    synchronized(FileJobs.diskLock) {
                        for (w in set) {
                            if (w in installed) {
                                try {
                                    CollectionFolders.removeCopy(dir, record, w)
                                } catch (e: Exception) {
                                    AppLog.w("Collections", "A copy could not be removed from the folder", e)
                                }
                            }
                        }
                    }
                }
                folderTick.update { it + 1 }
            }
            say(if (set.size == 1) tr("1 mod removed from \"{0}\".", record.title) else tr("{0} mods removed from \"{1}\".", set.size, record.title))
        }
    }

    /** Gives your own collection [id] another name (its folder is renamed too when it can be). */
    fun renameCollection(id: Long, title: String) {
        val record = _collections.value.firstOrNull { it.id == id && it.own } ?: return
        val others = _collections.value.filter { it.id != id }.map { it.title }
        val name = CollectionOps.uniqueTitle(title, others)
        val updated = CollectionOps.renamed(record, name, System.currentTimeMillis())
        if (updated === record) return
        viewModelScope.launch {
            saveRecord(updated)
            val dir = collectionsDirOrNull()
            if (dir != null && _hasStorageAccess.value) {
                withContext(Dispatchers.IO) {
                    synchronized(FileJobs.diskLock) {
                        try {
                            CollectionFolders.renameFolder(dir, updated)
                        } catch (e: Exception) {
                            AppLog.w("Collections", "The folder of a collection could not be renamed", e)
                        }
                    }
                }
                folderTick.update { it + 1 }
            }
        }
    }

    /**
     * Takes a collection out of the tab. With [withFolder] its folder in Collections, with the collection's own copies
     * of the mods, is deleted too. The Mods folder is never touched, so nothing has to be downloaded again.
     */
    fun deleteCollection(id: Long, withFolder: Boolean) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        FileJobs.cancelFor(id)
        if (_config.value.appliedCollection == id) updateConfig { it.copy(appliedCollection = 0L) }
        val open = _page.value
        if (open is Page.Collection && open.id == id) closePage()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { collectionStore.delete(id) }
            _collections.value = withContext(Dispatchers.IO) { collectionStore.all() }
            if (withFolder) {
                val dir = collectionsDirOrNull()
                val gone = dir == null || withContext(Dispatchers.IO) { deleteFolderOf(dir, id) }
                say(
                    if (gone) {
                        tr("Collection \"{0}\" and its folder deleted.", record.title)
                    } else {
                        tr("Collection \"{0}\" removed, but its folder could not be deleted completely.", record.title)
                    },
                )
            } else {
                say(tr("Collection \"{0}\" removed. Its folder and your mods are kept.", record.title))
            }
            folderTick.update { it + 1 }
        }
    }

    private fun deleteFolderOf(dir: File, id: Long): Boolean = synchronized(FileJobs.diskLock) {
        try {
            CollectionFolders.deleteFolder(dir, id)
        } catch (e: Exception) {
            AppLog.w("Collections", "The folder of a collection could not be deleted", e)
            false
        }
    }

    /** Deletes the folder of collection [id] with its copies (the Storage screen); the collection stays, and so do your mods. */
    fun deleteCollectionFolder(id: Long) {
        val dir = collectionsDirOrNull() ?: return
        val title = _collections.value.firstOrNull { it.id == id }?.title ?: ""
        FileJobs.cancelFor(id)
        viewModelScope.launch {
            val gone = withContext(Dispatchers.IO) { deleteFolderOf(dir, id) }
            folderTick.update { it + 1 }
            say(if (gone) tr("The folder of \"{0}\" was deleted.", title) else tr("The folder of \"{0}\" could not be deleted completely.", title))
            refreshStorage()
        }
    }

    // ---- storage ------------------------------------------------------------------------------------------

    /** Measures what the app keeps on the phone: the Mods folder, the folder of each collection, the ZIP files and the recycle bin. */
    fun refreshStorage() {
        val cfg = _config.value
        val records = _collections.value
        val mods = _library.value.mods.count { !it.isOfficial }
        _storage.update { it.copy(loading = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    measureStorage(cfg, records, mods)
                } catch (e: Exception) {
                    AppLog.w("Storage", "The storage could not be measured", e)
                    StorageState(loaded = true)
                }
            }
            _storage.value = result
        }
    }

    private fun measureStorage(cfg: AppConfig, records: List<CollectionRecord>, modsCount: Int): StorageState {
        val root = cfg.dataDirFile
        val modsDir = cfg.modsDirFile
        var probe: File? = root ?: modsDir
        while (probe != null && !probe.exists()) probe = probe.parentFile
        val folders = ArrayList<FolderUse>()
        val collDir = root?.let { StorageLayout.collectionsDir(it) }
        if (collDir != null) {
            for (r in records) {
                val f = CollectionFolders.findFolder(collDir, r.id) ?: continue
                folders.add(FolderUse(r.id, r.title, f.name, FileUtil.dirSize(f)))
            }
        }
        val exports = root?.let { StorageLayout.exportsDir(it) }?.listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }
            ?.map { ExportFile(it, it.length(), it.lastModified()) }?.sortedByDescending { it.time }.orEmpty()
        val trashEntries = root?.let { Trash(StorageLayout.trashDir(it)) }?.list().orEmpty()
        val sizes = LinkedHashMap<String, Long>()
        for (e in trashEntries) sizes[e.id] = FileUtil.dirSize(e.dir)
        return StorageState(
            loaded = true,
            rootPath = root?.absolutePath,
            freeBytes = probe?.usableSpace ?: 0L,
            totalBytes = probe?.totalSpace ?: 0L,
            modsBytes = modsDir?.let { FileUtil.dirSize(it) } ?: 0L,
            modsCount = modsCount,
            folders = folders.sortedByDescending { it.bytes },
            exports = exports,
            trash = trashEntries,
            trashSizes = sizes,
        )
    }

    /** Brings mods back from the recycle bin into the Mods folder (they are not enabled). */
    fun restoreFromTrash(entries: List<TrashEntry>) {
        val modsDir = _config.value.modsDirFile
        val trash = trashOrNull()
        if (modsDir == null || trash == null || entries.isEmpty()) return
        viewModelScope.launch {
            val problems = ArrayList<String>()
            val dirs = withContext(Dispatchers.IO) { restoreEntries(trash, entries, modsDir, problems) }
            val loaded = mergeRestoredNow(dirs)
            val text = if (loaded.size == 1) tr("1 mod restored.") else tr("{0} mods restored.", loaded.size)
            say(if (problems.isNotEmpty()) text + " " + tr("{0} could not be restored.", problems.size) + " " + problems.first() else text)
            refreshStorage()
        }
    }

    /** Deletes mods in the recycle bin for good. */
    fun deleteFromTrash(entries: List<TrashEntry>) {
        val trash = trashOrNull() ?: return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) { entries.count { !trash.delete(it) } }
            say(if (failed == 0) tr("Deleted for good.") else tr("{0} could not be deleted completely", failed))
            refreshStorage()
        }
    }

    fun emptyTrash() {
        val trash = trashOrNull() ?: return
        viewModelScope.launch {
            val left = withContext(Dispatchers.IO) { trash.empty() }
            say(if (left == 0) tr("The recycle bin is empty.") else tr("{0} could not be deleted completely", left))
            refreshStorage()
        }
    }

    /** Deletes ZIP files from the Exports folder. */
    fun deleteExports(files: List<File>) {
        val root = _config.value.dataDirFile ?: return
        val exports = StorageLayout.exportsDir(root).absoluteFile
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) {
                files.count { it.absoluteFile.parentFile != exports || !it.delete() }
            }
            say(if (failed == 0) tr("Deleted.") else tr("{0} could not be deleted completely", failed))
            refreshStorage()
        }
    }

    fun setAutoCopy(on: Boolean) = updateConfig { it.copy(autoCopyCollections = on) }

    // ---- the folders of the collections -----------------------------------------------------------------

    /** The Collections folder of the RimpyDroid folder, where every collection has a folder of its own. */
    private fun collectionsDirOrNull(): File? = _config.value.dataDirFile?.let { StorageLayout.collectionsDir(it) }

    fun cancelFileJob(id: Long) = FileJobs.cancel(id)

    /** Removes what a copy that was cut short (the app was closed in the middle of it) left behind. */
    private fun sweepLeftovers() {
        val dir = collectionsDirOrNull()
        val mods = _config.value.modsDirFile
        viewModelScope.launch(Dispatchers.IO) {
            try {
                synchronized(FileJobs.diskLock) {
                    if (dir != null && dir.isDirectory) CollectionFolders.sweepAll(dir)
                    trashOrNull()?.sweepIncomplete(System.currentTimeMillis())
                    if (mods != null && mods.isDirectory) {
                        CollectionFolders.sweepLeftovers(mods)
                        ZipInstaller.sweepLeftovers(mods)
                    }
                }
            } catch (e: Exception) {
                AppLog.w("Collections", "Leftovers of a copy could not be cleaned up", e)
            }
        }
    }

    /**
     * Has the mods of [record] (or only those of [only]) copied into its folder. The copy is a job in the queue of the
     * file jobs: it runs in the background, one at a time, and is merged with a copy of the same collection that waits.
     * With [quiet] nobody asked for it (a mod was installed, a collection was added): it speaks up only when something went wrong.
     */
    private fun requestCopy(record: CollectionRecord, only: Set<Long>?, quiet: Boolean) {
        val dir = collectionsDirOrNull() ?: return
        if (!_hasStorageAccess.value) return
        val id = record.id
        FileJobs.submit(JobKind.COPY, id, record.title, only, quiet) { ids, control ->
            // read when the job runs, not when it was asked for: the collection and the mods may have changed since
            val rec = collectionStore.get(id) ?: record
            val sync = CollectionFolders.sync(dir, rec, _library.value.workshopInstalled, ids, control)
            FileJobResult(JobKind.COPY, id, rec.title, sync = sync)
        }
    }

    private fun submitRestore(collectionId: Long, title: String, ids: Collection<Long>) {
        val dir = collectionsDirOrNull() ?: return
        val modsDir = _config.value.modsDirFile ?: return
        if (!_hasStorageAccess.value) return
        val wanted = ids.toList()
        FileJobs.submit(JobKind.RESTORE, collectionId, title) { _, control ->
            val installed = _library.value.workshopInstalled.keys
            val res = CollectionFolders.restoreMissing(dir, modsDir, wanted, installed, collectionId.takeIf { it != 0L }, control)
            FileJobResult(JobKind.RESTORE, collectionId, title, restore = res)
        }
    }

    /** A job on files has ended: the cards are refreshed, mods that came back are read, and the person is told what happened. */
    private fun onJobResult(r: FileJobResult) {
        folderTick.update { it + 1 }
        val install = r.install
        val batch = r.batch
        if (r.kind == JobKind.INSTALL && batch != null) {
            // a batch is reported even when it was cancelled: the ZIP files before the cancel stay installed
            handleBatchInstalled(r, batch)
            return
        }
        if (r.kind == JobKind.INSTALL && install != null && !r.cancelled && r.error == null) {
            handleInstalled(r, install)
            return
        }
        if (r.kind == JobKind.EXPORT && r.collectionId == ModsZip.JOB_ID && r.zip != null && !r.cancelled && r.error == null) {
            // a ZIP of the Mods tab: its own window ("ZIP ready", with Share) tells the person, so no second message
            if (_page.value is Page.Storage) refreshStorage()
            return
        }
        val dirs = r.restore?.restoredDirs.orEmpty()
        if (dirs.isNotEmpty()) mergeRestored(dirs)
        r.message()?.let { say(it) }
        if (_page.value is Page.Storage) refreshStorage()
    }

    /** Reads the mod folders [dirs] that were brought back into the Mods folder and adds them to the library. */
    private fun mergeRestored(dirs: List<File>) {
        viewModelScope.launch { mergeRestoredNow(dirs) }
    }

    private suspend fun mergeRestoredNow(dirs: List<File>): List<ModEntry> {
        val game = _library.value.game
        val entries = withContext(Dispatchers.IO) { dirs.mapNotNull { ModScanner.loadOne(it, ModSource.LOCAL, game) } }
        if (entries.isNotEmpty()) {
            _library.update { s -> entries.fold(s) { acc, e -> mergeEntry(acc, e) } }
            scheduleRecompute()
        }
        return entries
    }

    /** A mod was installed or updated in the Mods folder: every collection that has it gets its own copy. */
    private fun copyToCollectionFolders(workshopId: Long) {
        if (!_config.value.autoCopyCollections) return
        for (record in _collections.value.filter { r -> r.members.any { it.id == workshopId } }) {
            requestCopy(record, setOf(workshopId), quiet = true)
        }
    }

    /** "Copy mods to its folder": brings the folder of a collection up to date with what is installed. */
    fun copyCollectionToFolder(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        if (!_hasStorageAccess.value) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        requestCopy(record, null, quiet = false)
    }

    /** "Bring missing mods back": mods of the collection that are gone from the Mods folder are copied back from the folders of the collections. */
    fun restoreCollectionFromFolders(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        if (!_hasStorageAccess.value || _config.value.dataDirFile == null) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        submitRestore(id, record.title, record.memberIds)
    }

    /**
     * Makes the ZIP file of a collection in RimpyDroid/Exports: the folders of its mods, and nothing else (ModsConfig.xml
     * is in another place), ready to be unpacked into the Mods folder of RimDroid or another launcher. The folder of the
     * collection is brought up to date first, so the ZIP has the mods as they are installed now.
     */
    fun exportCollectionZip(id: Long) {
        val record = _collections.value.firstOrNull { it.id == id } ?: return
        val dir = collectionsDirOrNull()
        val root = _config.value.dataDirFile
        if (dir == null || root == null || !_hasStorageAccess.value) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        val out = StorageLayout.exportsDir(root)
        if (FileJobs.isBusy(JobKind.EXPORT, id)) {
            say(tr("The ZIP of \"{0}\" is being made already.", record.title))
            return
        }
        FileJobs.submit(JobKind.EXPORT, id, record.title) { _, control ->
            val rec = collectionStore.get(id) ?: record
            CollectionFolders.sync(dir, rec, _library.value.workshopInstalled, null, control.stage(0f, 0.5f))
            val folder = CollectionFolders.findFolder(dir, id)
            val copies = if (folder == null) emptyMap() else CollectionFolders.copiesIn(CollectionFolders.modsDirOf(folder))
            val mods = CollectionOps.orderedMembers(rec).mapNotNull { copies[it.id] }
            if (mods.isEmpty()) {
                FileJobResult(JobKind.EXPORT, id, rec.title, error = tr("None of its mods is installed yet."))
            } else {
                val zip = ZipExport.export(mods, out, rec.title, control.stage(0.5f, 1f))
                indexZips(zip.files)
                FileJobResult(JobKind.EXPORT, id, rec.title, zip = zip, notIncluded = rec.members.size - mods.size)
            }
        }
    }

    // ---- a ZIP of mods, made in the Mods tab ---------------------------------------------------------

    private val _zipAsk = MutableStateFlow<ZipAsk?>(null)

    /** Set while the person is asked which mods go into a ZIP and what it is called. */
    val zipAsk: StateFlow<ZipAsk?> = _zipAsk.asStateFlow()

    private val _zipReady = MutableStateFlow<ZipReady?>(null)

    /**
     * The last ZIP made from the Mods tab, until the person closes the window about it. It is kept here (not sent as an
     * event) so that a ZIP that finishes while the app is in the background is still offered when the person comes back.
     */
    val zipReady: StateFlow<ZipReady?> = _zipReady.asStateFlow()

    /** The mods of the library that [scope] stands for, minus those that cannot go into a ZIP. */
    private fun modsForZip(scope: ZipScope): ModsZip.Pick {
        val rows = _library.value.rows
        val chosen = when (scope) {
            ZipScope.TICKED -> selectedRows()
            ZipScope.ENABLED -> rows.active
            ZipScope.ALL -> rows.active + rows.inactive
        }
        return ModsZip.pick(chosen.mapNotNull { it.mod })
    }

    /** "Make ZIP": asks which mods and what name. [preferred] is the choice that is on when the window opens. */
    fun askZip(preferred: ZipScope) {
        if (!_hasStorageAccess.value || _config.value.dataDirFile == null) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        if (FileJobs.isBusy(JobKind.EXPORT, ModsZip.JOB_ID)) {
            say(tr("A ZIP of mods is being made already."))
            return
        }
        val counts = ZipScope.values().associateWith { modsForZip(it).mods.size }
        val scope = if ((counts[preferred] ?: 0) > 0) preferred else ZipScope.values().firstOrNull { (counts[it] ?: 0) > 0 }
        if (scope == null) {
            say(tr("There are no mods to put in a ZIP. Core and the DLC are not included."))
            return
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
        _zipAsk.value = ZipAsk(scope, counts, stamp)
    }

    fun cancelZipAsk() {
        _zipAsk.value = null
    }

    /**
     * Makes the ZIP of the mods of [scope] in RimpyDroid/Exports (a job like the others: one at a time, with progress
     * and a notification). The mods are read where they are; nothing in the Mods folder or in the load order changes.
     * [typedName] is what the person typed, empty for the suggested name.
     */
    fun confirmZip(scope: ZipScope, typedName: String) {
        val ask = _zipAsk.value ?: return
        _zipAsk.value = null
        val root = _config.value.dataDirFile
        if (root == null || !_hasStorageAccess.value) {
            say(tr("Allow access to all files first (Settings)."))
            return
        }
        if (FileJobs.isBusy(JobKind.EXPORT, ModsZip.JOB_ID)) {
            say(tr("A ZIP of mods is being made already."))
            return
        }
        val pick = modsForZip(scope)
        if (pick.mods.isEmpty()) {
            say(tr("There are no mods to put in a ZIP. Core and the DLC are not included."))
            return
        }
        val name = ModsZip.baseName(typedName, ModsZip.defaultName(pick.mods.size, ask.stamp))
        val out = StorageLayout.exportsDir(root)
        val notes = ArrayList<String>()
        // Core and the DLC are always among "all" and "enabled", so only a hand-made choice is told about them
        if (scope == ZipScope.TICKED && pick.officialSkipped > 0) notes.add(tr("Core and the DLC are not in it: every RimWorld has them."))
        if (pick.missingSkipped > 0) notes.add(tr("{0} mods are not in it: their folder is gone.", pick.missingSkipped))
        if (pick.sameNameSkipped > 0) notes.add(tr("{0} mods are not in it: another mod has a folder of the same name.", pick.sameNameSkipped))
        if (scope == ZipScope.TICKED) clearSelection()
        val dirs = pick.dirs
        FileJobs.submit(JobKind.EXPORT, ModsZip.JOB_ID, name) { _, control ->
            val zip = ZipExport.export(dirs, out, name, control)
            indexZips(zip.files)
            _zipReady.value = ZipReady(name, zip.files, zip.bytes, zip.mods, notes)
            FileJobResult(JobKind.EXPORT, ModsZip.JOB_ID, name, zip = zip)
        }
    }

    fun dismissZipReady() {
        _zipReady.value = null
    }

    /** The share sheet could not be opened (no app takes a ZIP, or the file is gone). */
    fun zipShareFailed() {
        say(tr("The ZIP could not be shared. It is in RimpyDroid/Exports."))
    }

    /** RimDroid is installed (the button was shown) but would not open. */
    fun rimDroidOpenFailed() {
        say(tr("RimDroid could not be opened."))
    }

    /** Keeps [collectionFolders] (what the cards say about the folders) up to date with the disk. */
    private suspend fun watchCollectionFolders() {
        combine(
            _collections,
            _library.map { it.workshopInstalled }.distinctUntilChanged(),
            _config.map { it.dataDir }.distinctUntilChanged(),
            folderTick,
        ) { _, _, _, _ -> }.collectLatest {
            delay(300)
            val dir = collectionsDirOrNull()
            val records = _collections.value
            val installed = _library.value.workshopInstalled
            _collectionFolders.value = if (dir == null || records.isEmpty()) {
                emptyMap()
            } else {
                withContext(Dispatchers.IO) {
                    val found = HashMap<Long, FolderInfo>()
                    for (r in records) {
                        try {
                            CollectionFolders.info(dir, r, installed)?.let { found[r.id] = it }
                        } catch (e: Exception) {
                            // a folder that cannot be read is shown as not made yet
                        }
                    }
                    found
                }
            }
        }
    }

    // ---- new mods banner ----------------------------------------------------------------------------

    fun enableNewMods(sortAfter: Boolean) {
        val s = _library.value
        val ids = _newMods.value
        val index = ModIndex(s.mods)
        var list = s.active
        var enabled = 0
        for (row in s.rows.inactive) {
            val wid = row.mod?.workshopId ?: continue
            if (wid !in ids || !row.canToggle) continue
            val r = ActiveListOps.activateWithDependencies(list, row.id, index)
            enabled += r.added.size
            list = r.list
        }
        _newMods.value = emptySet()
        if (sortAfter) list = ModelOps.sortActive(s.mods, list, rules, _config.value.keepOrder).order
        if (enabled == 0 && list == s.active) {
            say(tr("Nothing to enable."))
            return
        }
        val enabledNote = if (sortAfter) {
            if (enabled == 1) tr("Enabled 1 new mod and sorted") else tr("Enabled {0} new mods and sorted", enabled)
        } else {
            if (enabled == 1) tr("Enabled 1 new mod") else tr("Enabled {0} new mods", enabled)
        }
        setActive(list, enabledNote, undoable = true)
    }

    fun dismissNewMods() {
        _newMods.value = emptySet()
    }

    // ---- Workshop ---------------------------------------------------------------------------------

    fun setQuery(q: String) = _workshop.update { it.copy(query = q) }

    fun setSort(sort: SearchSort) {
        _workshop.update { it.copy(sort = sort) }
        submitSearch()
    }

    fun setCollections(on: Boolean) {
        _workshop.update { it.copy(collections = on) }
        submitSearch()
    }

    fun setVersionTag(tag: String) {
        _workshop.update { it.copy(versionTag = tag) }
        updateConfig { it.copy(versionTag = tag) }
        submitSearch()
    }

    /** The "Show all versions" button of an empty filtered result. */
    fun showAllVersions() = setVersionTag("")

    fun ensureWorkshopLoaded() {
        val w = _workshop.value
        if (!w.searched && !w.loading) submitSearch()
    }

    private fun looksLikeLinks(text: String): Boolean {
        if (WorkshopUtil.extractIds(text).isEmpty()) return false
        return text.contains("steamcommunity.com", ignoreCase = true) ||
            text.contains("steam://", ignoreCase = true) ||
            text.matches(Regex("""[\d\s,;]+"""))
    }

    fun submitSearch() {
        val st = _workshop.value
        val q = st.query.trim()
        if (q.isNotEmpty() && !looksLikeLinks(q)) rememberSearch(q)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            // What stood there before is cleared, so that the list on the screen is always the answer to the last question
            _workshop.update {
                it.copy(
                    loading = true, error = null, items = emptyList(), resolved = null,
                    hasMore = false, total = null, submitted = q, asked = emptySet(),
                )
            }
            try {
                if (looksLikeLinks(q)) {
                    val res = withContext(Dispatchers.IO) { WorkshopApi.resolveInput(q) }
                    for (i in res.items) known[i.id] = i
                    val asked = WorkshopUtil.extractIds(q).toSet()
                    _workshop.update {
                        it.copy(loading = false, resolved = res, items = emptyList(), page = 1, hasMore = false, searched = true, notes = res.notes, asked = asked)
                    }
                } else {
                    val tag = st.versionTag.ifBlank { null }
                    // Only mods tagged for the chosen version come back (WorkshopApi.search checks every item's own tags).
                    // Nothing is ever shown for another version: when none fit, the screen says so and offers
                    // "Show all versions" instead of quietly listing mods for versions that were not asked for.
                    val shown = withContext(Dispatchers.IO) { WorkshopApi.search(q, st.sort, 1, st.collections, tag) }
                    for (i in shown.items) known[i.id] = i
                    _workshop.update {
                        it.copy(
                            loading = false, resolved = null, items = shown.items, page = shown.page, hasMore = shown.hasMore,
                            total = shown.total, searched = true, notes = emptyList(),
                        )
                    }
                    if (shown.items.isEmpty() && q.isNotEmpty()) AppLog.w("Workshop", "The Workshop search for \"$q\" found nothing (Steam answered with a page of ${shown.htmlLength} characters)")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Workshop", "Search failed", e)
                _workshop.update { it.copy(loading = false, error = describe(e), searched = true) }
            }
        }
    }

    fun loadMore() {
        val st = _workshop.value
        if (st.loading || !st.hasMore || st.resolved != null) return
        searchJob = viewModelScope.launch {
            _workshop.update { it.copy(loading = true, error = null) }
            try {
                val next = st.page + 1
                // the text of the search that is shown, not what has been typed since
                val tag = st.versionTag.ifBlank { null }
                val page = withContext(Dispatchers.IO) {
                    WorkshopApi.search(st.submitted, st.sort, next, st.collections, tag)
                }
                for (i in page.items) known[i.id] = i
                _workshop.update { cur ->
                    val seen = cur.items.map { it.id }.toHashSet()
                    // a filtered search may have read several pages: continue after the last one it read
                    cur.copy(loading = false, items = cur.items + page.items.filter { it.id !in seen }, page = page.page, hasMore = page.hasMore)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _workshop.update { it.copy(loading = false, error = describe(e)) }
            }
        }
    }

    /** Shows the mods of a collection (the collection page link is resolved like a pasted link). */
    fun openCollection(item: WorkshopItem) {
        _workshop.update { it.copy(query = item.url) }
        submitSearch()
    }

    // ---- lists --------------------------------------------------------------------------------------

    fun refreshLists() {
        viewModelScope.launch {
            _lists.value = withContext(Dispatchers.IO) {
                try {
                    profiles.all()
                } catch (e: Exception) {
                    emptyList()
                }
            }
        }
    }

    fun listExists(name: String): Boolean = profiles.exists(name)

    private fun currentAsList(name: String): ModList {
        val s = _library.value
        val index = ModIndex(s.mods)
        val entries = s.active.map { id ->
            val m = index[id]
            ListEntry(id, m?.name, m?.workshopId)
        }
        return ModList(name.trim(), entries, s.game?.short, System.currentTimeMillis())
    }

    fun saveList(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        return try {
            profiles.save(currentAsList(clean))
            refreshLists()
            say(tr("List \"{0}\" saved.", clean))
            true
        } catch (e: Exception) {
            say(tr("Could not save the list: {0}", e.message))
            false
        }
    }

    fun deleteList(name: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { profiles.delete(name) }
            refreshLists()
        }
    }

    fun renameList(old: String, new: String): Boolean {
        val clean = new.trim()
        if (clean.isEmpty()) return false
        val ok = try {
            profiles.rename(old, clean)
        } catch (e: Exception) {
            false
        }
        if (!ok) say(tr("A list with that name already exists."))
        refreshLists()
        return ok
    }

    fun resolveList(list: ModList): ApplyResult =
        ListApplier.resolve(list, _library.value.mods, skipOfficial = _config.value.ignoresOfficial)

    fun applyList(list: ModList) {
        val r = resolveList(list)
        val missing = r.missing.size
        val note = when (missing) {
            0 -> tr("List \"{0}\" applied", list.name)
            1 -> tr("List \"{0}\" applied, 1 mod not installed", list.name)
            else -> tr("List \"{0}\" applied, {1} mods not installed", list.name, missing)
        }
        if (_config.value.appliedCollection != 0L) updateConfig { it.copy(appliedCollection = 0L) }
        setActive(r.activeIds, note, undoable = true)
    }

    /**
     * Downloads what the list needs and applies it when the downloads are done. A mod that the list only knows by its
     * name (or its package id) is looked up on the Workshop first; the Workshop ids that are found are kept in the list.
     */
    fun downloadMissingAndApply(list: ModList) {
        val r = resolveList(list)
        // where in the list each missing entry stands (the result keeps the entries themselves, in the list's order)
        val missingAt = ArrayList<Int>()
        var next = 0
        for ((i, e) in list.entries.withIndex()) {
            if (next < r.missing.size && r.missing[next] === e) {
                missingAt.add(i)
                next++
            }
        }
        val direct = missingAt.mapNotNull { list.entries[it].workshopId }.distinct()
        val searches = ArrayList<Pair<Int, NameLookup>>()
        for (i in missingAt) {
            val q = ListApplier.lookupFor(list.entries[i]) ?: continue
            searches.add(i to q)
        }
        if (searches.isEmpty()) {
            if (direct.isEmpty()) {
                applyList(list)
                say(tr("Nothing in this list can be downloaded: it has no Workshop link and no name to look for."))
                return
            }
            pendingList = list
            applyList(list)
            fetchAndEnqueue(direct)
            return
        }
        listLookupJob?.cancel()
        listLookupJob = viewModelScope.launch {
            say(tr("Looking up {0} mods on the Steam Workshop…", searches.size))
            val version = _config.value.versionTag.ifBlank { null } ?: _library.value.game?.short
            val answers = try {
                withContext(Dispatchers.IO) { WorkshopApi.lookupNames(searches.map { it.second }, preferVersion = version) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Lists", "The mod names could not be looked up", e)
                null
            }
            val found = LinkedHashMap<Int, Long>()
            val notFound = ArrayList<String>()
            var failed = 0
            if (answers != null) {
                for ((k, pair) in searches.withIndex()) {
                    val answer = answers.getOrNull(k) ?: continue
                    val item = answer.item
                    if (item != null) {
                        found[pair.first] = item.id
                        known[item.id] = item
                    } else {
                        if (answer.failed) failed++
                        notFound.add(pair.second.query)
                    }
                }
            }
            val updated = list.withWorkshopIds(found)
            if (found.isNotEmpty()) {
                try {
                    withContext(Dispatchers.IO) { profiles.save(updated) }
                    refreshLists()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w("Lists", "The Workshop ids could not be kept in the list", e)
                }
            }
            if (answers == null || failed == searches.size) {
                say(tr("The Steam Workshop could not be searched. Check the connection and try again."))
            } else if (notFound.isNotEmpty()) {
                val shown = notFound.take(3).joinToString(", ")
                val more = notFound.size - 3
                val names = if (more > 0) tr("{0} and {1} more", shown, more) else shown
                say(tr("Found {0} of {1} on the Workshop. Not found: {2}", found.size, searches.size, names))
            }
            val ids = (direct + found.values).distinct()
            pendingList = if (ids.isEmpty()) null else updated
            applyList(updated)
            if (ids.isNotEmpty()) fetchAndEnqueue(ids)
        }
    }

    fun importText(text: String, fallbackName: String): ModList? {
        val parsed = ListImporter.parse(text, fallbackName)
        if (parsed == null || parsed.entries.isEmpty()) {
            say(tr("No mods were found in that text."))
            return null
        }
        var name = parsed.name.ifBlank { fallbackName }
        var n = 2
        val base = name
        while (profiles.exists(name)) {
            name = "$base ($n)"
            n++
        }
        val list = parsed.copy(name = name)
        return try {
            profiles.save(list)
            refreshLists()
            say(tr("Imported {0} mods as \"{1}\".", list.entries.size, name))
            list
        } catch (e: Exception) {
            say(tr("Could not save the imported list: {0}", e.message))
            null
        }
    }

    fun importUri(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { readListFile(uri) }
            if (text == null) {
                say(tr("That file could not be read."))
            } else {
                importText(text, displayName)
            }
        }
    }

    /** The text of a list file, or null when it cannot be read or is too big to be a list (over 8 MB). Never reads more than that. */
    private fun readListFile(uri: Uri): String? {
        val limit = 8 * 1024 * 1024
        return try {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { ins ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = ins.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) return@use null
                    out.write(buffer, 0, n)
                }
                XmlUtil.decode(out.toByteArray())
            }
        } catch (e: Exception) {
            null
        }
    }

    fun exportJson(list: ModList): String = ListCodec.toJson(list)

    fun exportText(list: ModList): String = ListCodec.toText(list)


    // ---- several mods at once ---------------------------------------------------------------------------

    private val _selection = MutableStateFlow<Set<String>>(emptySet())

    /** The keys of the rows that are ticked in the Mods tab (a long press starts it). */
    val selection: StateFlow<Set<String>> = _selection.asStateFlow()

    fun startSelection(key: String) {
        _selection.value = setOf(key)
    }

    fun toggleSelected(key: String) {
        _selection.update { if (key in it) it - key else it + key }
    }

    fun selectKeys(keys: Collection<String>) {
        _selection.value = keys.toSet()
    }

    fun clearSelection() {
        _selection.value = emptySet()
    }

    private fun selectedRows(): List<ModRow> {
        val keys = _selection.value
        if (keys.isEmpty()) return emptyList()
        val rows = _library.value.rows
        return (rows.active + rows.inactive).filter { it.key in keys && it.mod != null }
    }

    /** Enables the ticked mods that are off, with the mods they need. */
    fun enableSelected() {
        val ids = selectedRows().filter { !it.active && it.canToggle }.map { it.id }
        clearSelection()
        if (ids.isEmpty()) {
            say(tr("Nothing to enable."))
            return
        }
        enableMods(ids)
    }

    /** Enables the mods [ids] and what they need; Undo is offered. */
    fun enableMods(ids: Collection<String>) {
        val s = _library.value
        val r = ActiveListOps.activateManyWithDependencies(s.active, ids.toList(), ModIndex(s.mods))
        if (r.list == s.active) {
            say(tr("Nothing to enable."))
            return
        }
        setActive(r.list, if (r.added.size == 1) tr("Enabled 1 mod") else tr("Enabled {0} mods", r.added.size), undoable = true)
    }

    /** Disables the ticked mods that are on (the person is asked first when others need them). */
    fun disableSelected() {
        val ids = selectedRows().filter { it.active && it.canToggle }.map { it.id }
        clearSelection()
        if (ids.isEmpty()) {
            say(tr("Nothing to disable."))
            return
        }
        requestDisable(ids)
    }

    fun deleteSelected(permanent: Boolean) {
        val mods = selectedRows().mapNotNull { it.mod }.filter { !it.isOfficial }
        clearSelection()
        deleteMods(mods, permanent)
    }

    /** Moves the ticked enabled mods together, to the top or the bottom of the load order, keeping their order. */
    fun moveSelected(top: Boolean) {
        val ids = selectedRows().filter { it.active }.map { it.id }
        if (ids.isEmpty()) {
            say(tr("Nothing to move: the ticked mods are not enabled."))
            return
        }
        val s = _library.value
        val moved = ActiveListOps.moveGroupToEdge(s.active, ids, top)
        clearSelection()
        val note = when {
            top && ids.size == 1 -> tr("Moved 1 mod to the top")
            top -> tr("Moved {0} mods to the top", ids.size)
            ids.size == 1 -> tr("Moved 1 mod to the bottom")
            else -> tr("Moved {0} mods to the bottom", ids.size)
        }
        setActive(moved, note, undoable = true)
    }

    /** The ids that the ticked mods have in a collection: the Workshop id, or for a local mod the id made from its folder name. Core and the DLC have none. */
    fun selectedMemberIds(): List<Long> = selectedRows().mapNotNull { r -> r.mod?.let { CollectionOps.memberIdOf(it) } }.distinct()

    fun addSelectedToCollection(collectionId: Long) {
        val ids = selectedMemberIds()
        clearSelection()
        if (ids.isEmpty()) {
            say(tr("The ticked mods cannot be added to a collection (Core and the DLC cannot)."))
            return
        }
        addToCollection(collectionId, ids)
    }

    /** A new collection of your own with the ticked mods. */
    fun newCollectionFromSelected(title: String) {
        val ids = selectedMemberIds()
        clearSelection()
        if (ids.isEmpty()) {
            say(tr("The ticked mods cannot be added to a collection (Core and the DLC cannot)."))
            return
        }
        createCollection(title, fromLoadOrder = false, extraIds = ids)
    }

    // ---- hiding a problem for one mod --------------------------------------------------------------------

    private val prefsLock = Mutex()

    /** Hides [issue] (this kind of problem for this mod); it can be shown again, and Undo is offered. */
    fun ignoreIssue(issue: Issue) {
        setIgnored(_library.value.ignoredKeys + IgnoredProblems.keyOf(issue))
        say(UiMessage(tr("Problem hidden."), tr("Undo")) { showIssueAgain(issue) })
    }

    fun showIssueAgain(issue: Issue) {
        setIgnored(_library.value.ignoredKeys - IgnoredProblems.keyOf(issue))
    }

    fun showAllIgnoredAgain() {
        setIgnored(emptySet())
    }

    private fun setIgnored(keys: Set<IgnoreKey>) {
        _library.update { s ->
            val sp = IgnoredProblems.split(s.rawIssues, keys)
            s.copy(ignoredKeys = keys, issues = sp.shown, hiddenIssues = sp.ignored)
        }
        scheduleRecompute()
        viewModelScope.launch(Dispatchers.IO) {
            prefsLock.withLock {
                try {
                    ignoreStore.save(keys)
                } catch (e: Exception) {
                    AppLog.w("Problems", "The hidden problems could not be saved", e)
                }
            }
        }
    }

    // ---- the size of the mods ----------------------------------------------------------------------------

    private val _modSizes = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** The size of each mod folder, by the key of the mod; filled in the background after the mods are read. */
    val modSizes: StateFlow<Map<String, Long>> = _modSizes.asStateFlow()

    private val _sizesMeasuring = MutableStateFlow(false)
    val sizesMeasuring: StateFlow<Boolean> = _sizesMeasuring.asStateFlow()
    private var sizesJob: Job? = null

    private val _modSort = MutableStateFlow(ModSort.ORDER)

    /** How the lists of the Mods tab are sorted (it is kept while the app is open). */
    val modSort: StateFlow<ModSort> = _modSort.asStateFlow()

    fun setModSort(sort: ModSort) {
        _modSort.value = sort
        if (sort == ModSort.SIZE && _modSizes.value.isEmpty()) measureModSizes()
    }

    // ---- search and filter of the Mods tab ---------------------------------------------------------------
    // These live here (not in the screen) because the buttons that open them are in the top bar of the app.

    private val _modQuery = MutableStateFlow("")

    /** The text typed in the search field of the Mods tab. */
    val modQuery: StateFlow<String> = _modQuery.asStateFlow()

    private val _modSearchOpen = MutableStateFlow(false)

    /** True while the top bar of the Mods tab is a search field. */
    val modSearchOpen: StateFlow<Boolean> = _modSearchOpen.asStateFlow()

    private val _modCollectionFilter = MutableStateFlow(0L)

    /** 0 = every mod, [Long.MIN_VALUE] = the mods that no collection has, anything else = the mods of that collection. */
    val modCollectionFilter: StateFlow<Long> = _modCollectionFilter.asStateFlow()

    private val _modFilterSheet = MutableStateFlow(false)

    /** True while the sheet with the collection filter and "Order by" is open. */
    val modFilterSheet: StateFlow<Boolean> = _modFilterSheet.asStateFlow()

    private val _modRegex = MutableStateFlow(false)

    /**
     * True while the search field takes its text as a regular expression (see [com.rimpydroid.manager.core.ModSearch]). The normal
     * search is the default. Turning this on or off keeps the text that was typed: only the way it is read changes.
     */
    val modRegex: StateFlow<Boolean> = _modRegex.asStateFlow()

    fun setModQuery(text: String) {
        _modQuery.value = text
    }

    fun setModRegex(on: Boolean) {
        _modRegex.value = on
    }

    fun openModSearch() {
        _modSearchOpen.value = true
    }

    /** Closes the search field and forgets what was typed in it, and goes back to the normal search. */
    fun closeModSearch() {
        _modSearchOpen.value = false
        _modQuery.value = ""
        _modRegex.value = false
    }

    fun setModCollectionFilter(id: Long) {
        _modCollectionFilter.value = id
    }

    fun showModFilterSheet(show: Boolean) {
        _modFilterSheet.value = show
    }

    /** Back to every mod in the order of the list. The search text is not touched. */
    fun resetModFilters() {
        _modCollectionFilter.value = 0L
        _modSort.value = ModSort.ORDER
    }

    /** Measures every mod folder (in the background, one after the other). */
    fun measureModSizes() {
        val mods = _library.value.mods.filter { !it.isOfficial && it.dir.isDirectory }
        sizesJob?.cancel()
        sizesJob = viewModelScope.launch {
            _sizesMeasuring.value = true
            try {
                val out = withContext(Dispatchers.IO) {
                    val found = HashMap<String, Long>()
                    for (m in mods) {
                        ensureActive()
                        found[m.key] = FileUtil.dirSize(m.dir)
                    }
                    found
                }
                _modSizes.value = out
            } finally {
                _sizesMeasuring.value = false
            }
        }
    }

    private fun measureOne(entry: ModEntry) {
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) { FileUtil.dirSize(entry.dir) }
            _modSizes.update { it + (entry.key to size) }
        }
    }

    // ---- links, save files and ZIP files that come into the app -------------------------------------------

    private val _requestedTab = MutableStateFlow<Int?>(null)

    /** A tab that something asked for (a link was opened: the Workshop tab); the tab bar takes it and calls [consumeRequestedTab]. */
    val requestedTab: StateFlow<Int?> = _requestedTab.asStateFlow()

    fun consumeRequestedTab() {
        _requestedTab.value = null
    }

    /** Opens tab [tab] of the tab bar (a shortcut of the app icon); a page that covers the tabs is closed. */
    fun requestTab(tab: Int) {
        _page.value = Page.None
        returnTo = null
        _requestedTab.value = tab
    }

    /**
     * True when the text that is on the clipboard (copied at [stamp]) has not been looked at yet and may be: the
     * clipboard is read at most once per copy, so Android does not announce "pasted from clipboard" at every start.
     */
    fun shouldReadClipboard(stamp: Long): Boolean {
        val cfg = _config.value
        if (!cfg.offerCopiedLinks || !cfg.onboarded) return false
        if (stamp != 0L && stamp == settings.lastClipStamp) return false
        settings.lastClipStamp = stamp
        return true
    }

    private val _linkOffer = MutableStateFlow<String?>(null)

    /** The search text of a Workshop link that is on the clipboard, offered when the app opens; null when there is none. */
    val linkOffer: StateFlow<String?> = _linkOffer.asStateFlow()

    /** Called with what is on the clipboard when the app comes to the front. A link that was offered already is not offered again. */
    fun offerCopiedText(text: String?) {
        val cfg = _config.value
        if (!cfg.offerCopiedLinks || !cfg.onboarded) return
        val search = IncomingLinks.searchText(text) ?: return
        if (search == settings.lastOfferedLink) return
        _linkOffer.value = search
    }

    fun acceptLinkOffer() {
        val text = _linkOffer.value ?: return
        _linkOffer.value = null
        settings.lastOfferedLink = text
        openSearchText(text)
    }

    fun dismissLinkOffer() {
        val text = _linkOffer.value ?: return
        _linkOffer.value = null
        settings.lastOfferedLink = text
    }

    /** A link was shared into the app, or opened with it: the Workshop tab shows it with the Download button. Returns false when [text] has no Workshop link. */
    fun openIncomingText(text: String?): Boolean {
        val search = IncomingLinks.searchText(text) ?: return false
        settings.lastOfferedLink = search
        _linkOffer.value = null
        openSearchText(search)
        return true
    }

    private fun openSearchText(search: String) {
        _page.value = Page.None
        returnTo = null
        _workshop.update { it.copy(query = search) }
        submitSearch()
        _requestedTab.value = TAB_WORKSHOP
    }

    private val _recentSearches = MutableStateFlow(settings.recentSearches)

    /** What was searched for lately in the Workshop tab, newest first. */
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private fun rememberSearch(q: String) {
        val next = RecentSearches.add(_recentSearches.value, q)
        if (next == _recentSearches.value) return
        _recentSearches.value = next
        settings.recentSearches = next
    }

    fun forgetSearch(q: String) {
        val next = RecentSearches.remove(_recentSearches.value, q)
        _recentSearches.value = next
        settings.recentSearches = next
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        settings.recentSearches = emptyList()
    }

    /** Searches for [q] (a recent search that was tapped). */
    fun runSearch(q: String) {
        setQuery(q)
        submitSearch()
    }

    // ---- a RimWorld save file --------------------------------------------------------------------------------

    private val _openedSave = MutableStateFlow<OpenedSave?>(null)

    /** The save file the page [Page.SaveCheck] is about. */
    val openedSave: StateFlow<OpenedSave?> = _openedSave.asStateFlow()

    /** Reads the list of mods from the head of a save file (.rws) and opens the page that compares it with what is installed. */
    fun openSaveFile(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val head = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { SaveGame.readHead(it) }
                } catch (e: Exception) {
                    null
                }
            }
            if (head == null) {
                say(tr("That file could not be read."))
                return@launch
            }
            val info = SaveGame.parse(head)
            if (info == null) {
                say(tr("That is not a RimWorld save file, or it has no list of mods."))
                return@launch
            }
            _openedSave.value = OpenedSave(displayName.ifBlank { "save.rws" }, info)
            openPage(Page.SaveCheck)
        }
    }

    private fun saveBaseName(o: OpenedSave): String = o.fileName.removeSuffix(".rws").removeSuffix(".RWS").trim().ifBlank { o.fileName }

    private fun uniqueListName(base: String): String {
        var name = base
        var n = 2
        while (profiles.exists(name)) {
            name = "$base ($n)"
            n++
        }
        return name
    }

    /** Saves the mods of the save file as a list (in the order of the save); with [download] the missing ones are downloaded too. */
    fun saveCheckMakeList(download: Boolean) {
        val o = _openedSave.value ?: return
        val name = uniqueListName(tr("Save: {0}", saveBaseName(o)))
        val list = SaveGame.toList(name, o.info, System.currentTimeMillis())
        try {
            profiles.save(list)
        } catch (e: Exception) {
            say(tr("Could not save the list: {0}", e.message))
            return
        }
        refreshLists()
        say(tr("List \"{0}\" saved.", name))
        if (download) saveCheckDownloadMissing()
    }

    /** Makes a collection of your own with the Workshop mods of the save (in its order); with [download] the missing ones are downloaded too. */
    fun saveCheckMakeCollection(download: Boolean) {
        val o = _openedSave.value ?: return
        val members = SaveGame.collectionMembers(o.info, _library.value.mods)
        if (members.isEmpty()) {
            say(tr("None of the mods in this save comes from the Workshop."))
            return
        }
        val made = CollectionOps.createOwn(tr("Save: {0}", saveBaseName(o)), members, _collections.value, System.currentTimeMillis())
        val record = made.copy(order = made.memberIds)
        viewModelScope.launch {
            saveRecord(record)
            if (_config.value.autoCopyCollections) requestCopy(record, null, quiet = true)
            say(tr("Collection \"{0}\" made.", record.title))
            if (download) {
                val installed = _library.value.workshopInstalled
                val missing = record.memberIds.filter { it !in installed }
                if (missing.isNotEmpty()) fetchOrRestore(record.id, record.title, emptyList(), missing)
            }
            openPage(Page.Collection(record.id))
        }
    }

    /** Downloads the mods of the save that are not installed and have a Workshop link. */
    fun saveCheckDownloadMissing() {
        val o = _openedSave.value ?: return
        val s = _library.value
        val c = SaveGame.compare(o.info, s.mods, s.active, _config.value.ignoresOfficial)
        if (c.notDownloadable.isNotEmpty()) say(tr("Mods without a Workshop link (add them by hand): {0}", c.notDownloadable.size))
        if (c.downloadableIds.isEmpty()) {
            if (c.notDownloadable.isEmpty()) say(tr("Every mod of this save is installed."))
            return
        }
        downloadMissing(c.downloadableIds)
    }

    /** Enables the installed mods of the save, in the order of the save (the missing ones are left out). */
    fun saveCheckEnable() {
        val o = _openedSave.value ?: return
        applyList(SaveGame.toList(saveBaseName(o), o.info, System.currentTimeMillis()))
    }

    // ---- mods from a ZIP file ------------------------------------------------------------------------------------

    private val _zipInstallAsk = MutableStateFlow<ZipInstallAsk?>(null)

    /** Several ZIP files were picked and wait for a yes. */
    val zipInstallAsk: StateFlow<ZipInstallAsk?> = _zipInstallAsk.asStateFlow()

    private val _zipReport = MutableStateFlow<ZipReport?>(null)

    /** What a batch of ZIP files came to, until the person closes it. */
    val zipReport: StateFlow<ZipReport?> = _zipReport.asStateFlow()

    /**
     * What ZIP installs put in the Mods folder (package id -> folder) that the library may not have read yet. A job that
     * starts right after another would not know these mods, and would put a second copy next to the first.
     */
    private val recentZipInstalls = java.util.concurrent.ConcurrentHashMap<String, File>()

    /** Persistable access that this app took to picked ZIP files, so that it can give it back. */
    private val zipGrants = java.util.concurrent.ConcurrentHashMap.newKeySet<Uri>()

    /**
     * The file picker returned [picks]: one ZIP is installed at once (as it always was), several are confirmed first.
     * The same file picked twice counts once.
     */
    fun pickedZips(picks: List<ZipPick>) {
        val unique = picks.distinctBy { it.uri.toString() }
        if (unique.isEmpty()) return
        keepZipAccess(unique)
        if (unique.size == 1) installZips(unique) else _zipInstallAsk.value = ZipInstallAsk(unique)
    }

    /** "Install" in the question that is asked for several ZIP files. */
    fun confirmInstallZips() {
        val ask = _zipInstallAsk.value ?: return
        _zipInstallAsk.value = null
        installZips(ask.picks)
    }

    fun cancelInstallZips() {
        val ask = _zipInstallAsk.value ?: return
        _zipInstallAsk.value = null
        releaseZipAccess(ask.picks)
    }

    fun dismissZipReport() {
        _zipReport.value = null
    }

    /** "Enable" in the report: the new mods of the batch that are not enabled yet are enabled. */
    fun enableZipReportMods() {
        val report = _zipReport.value ?: return
        _zipReport.value = null
        if (report.enableIds.isNotEmpty()) enableMods(report.enableIds)
    }

    /**
     * Asks Android to keep the access to the picked files until the job is done: the files are read later, when it is their turn
     * in the queue, and a temporary access can end with the screen that received it. Some providers (a mail attachment) do not
     * allow it; the temporary access is then all there is, and enough while the app runs.
     */
    private fun keepZipAccess(picks: List<ZipPick>) {
        val resolver = getApplication<Application>().contentResolver
        val held = try {
            resolver.persistedUriPermissions.map { it.uri }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        for (p in picks) {
            if (p.uri.scheme != "content" || p.uri in held) continue
            try {
                resolver.takePersistableUriPermission(p.uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                zipGrants.add(p.uri)
            } catch (e: Exception) {
                // a temporary access only
            }
        }
    }

    /** Gives back the access that [keepZipAccess] took (only that: access that was there before is left alone). */
    private fun releaseZipAccess(picks: List<ZipPick>) {
        val resolver = getApplication<Application>().contentResolver
        for (p in picks) {
            if (!zipGrants.remove(p.uri)) continue
            try {
                resolver.releasePersistableUriPermission(p.uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // already gone
            }
        }
    }

    /** One ZIP that was opened with or shared to the app. */
    fun installZip(uri: Uri, displayName: String) {
        installZips(listOf(ZipPick(uri, displayName.ifBlank { "mods.zip" })))
    }

    /**
     * Puts the mods of ZIP files (a friend's, or one from GitHub) into the Mods folder, as ONE job in the queue of the file
     * jobs, in the order they were picked ([ZipBatch]). A mod that is installed already (same package id) is replaced by the
     * one of the ZIP. A ZIP that cannot be installed does not stop the others.
     */
    fun installZips(picks: List<ZipPick>) {
        val unique = picks.distinctBy { it.uri.toString() }
        val modsDir = _config.value.modsDirFile
        if (modsDir == null) {
            say(tr("Choose the RimWorld folder first (Settings)."))
            releaseZipAccess(unique)
            return
        }
        if (!_hasStorageAccess.value) {
            say(tr("Allow access to all files first (Settings)."))
            releaseZipAccess(unique)
            return
        }
        if (unique.isEmpty()) return
        val resolver = getApplication<Application>().contentResolver
        val title = if (unique.size == 1) unique[0].name.ifBlank { "mods.zip" } else tr("{0} ZIP files", unique.size)
        FileJobs.submit(JobKind.INSTALL, 0L, title) { _, control ->
            try {
                val sources = unique.map { p ->
                    ZipSource(p.uri.toString(), p.name.ifBlank { "mods.zip" }) { resolver.openInputStream(p.uri) }
                }
                // the mods the library knows, and the ones that an install a moment ago put there
                val known = LinkedHashMap<String, File>()
                for (m in _library.value.mods) if (!m.isOfficial && m.id.isNotEmpty()) known.putIfAbsent(m.id, m.dir)
                ZipBatch.addRecent(known, recentZipInstalls)
                val res = ZipBatch.run(sources, modsDir, known, control)
                for (m in res.installedMods) if (m.packageId.isNotEmpty()) recentZipInstalls[m.packageId] = m.folder
                for (e in res.entries) e.cause?.let { AppLog.w("ZipInstall", "\"${e.name}\" could not be installed", it) }
                if (unique.size == 1) {
                    // one ZIP is told the way it always was
                    val e = res.entries[0]
                    FileJobResult(
                        JobKind.INSTALL, 0L, title,
                        install = e.install,
                        cancelled = e.outcome == ZipOutcome.CANCELLED || e.outcome == ZipOutcome.NOT_STARTED,
                        error = e.error,
                    )
                } else {
                    FileJobResult(JobKind.INSTALL, 0L, title, batch = res, cancelled = res.cancelled)
                }
            } finally {
                releaseZipAccess(unique)
            }
        }
    }

    /** Several ZIP files were installed: the new mods are read into the library, and the report says what became of each ZIP. */
    private fun handleBatchInstalled(r: FileJobResult, res: ZipBatchResult) {
        viewModelScope.launch {
            val entries = mergeRestoredNow(res.installedMods.map { it.folder })
            val active = _library.value.active.toSet()
            val ids = entries.map { it.id }.filter { it.isNotEmpty() && it !in active }.distinct()
            val rows = res.entries.map { ZipReportRow(it.message(), it.isWell) }
            _zipReport.value = ZipReport(r.title, res.summary(), rows, ids)
            if (_page.value is Page.Storage) refreshStorage()
        }
    }

    /** A ZIP was unpacked: the new mods are read into the library, and the person can enable them with one tap. */
    private fun handleInstalled(r: FileJobResult, res: ZipInstallResult) {
        viewModelScope.launch {
            val entries = mergeRestoredNow(res.installed.map { it.folder })
            val text = r.message() ?: return@launch
            val active = _library.value.active.toSet()
            val ids = entries.map { it.id }.filter { it.isNotEmpty() && it !in active }.distinct()
            if (ids.isNotEmpty()) say(UiMessage(text, tr("Enable")) { enableMods(ids) }) else say(text)
            if (_page.value is Page.Storage) refreshStorage()
        }
    }

    // ---- community rules -------------------------------------------------------------------------------

    private fun publishRulesInfo() {
        _rulesInfo.value = RulesInfo(ruleCount = rules.ruleCount, cachedAt = rulesStore.cachedAt())
    }

    private fun refreshRulesIfStale() {
        val age = System.currentTimeMillis() - rulesStore.cachedAt()
        if (rules.ruleCount == 0 || age > 14L * 24 * 60 * 60 * 1000) updateRules(silent = true)
    }

    fun updateRules(silent: Boolean = false) {
        if (_rulesInfo.value.updating) return
        viewModelScope.launch {
            _rulesInfo.update { it.copy(updating = true, error = null) }
            try {
                val r = withContext(Dispatchers.IO) { rulesStore.download() }
                rules = r
                publishRulesInfo()
                scheduleRecompute()
                if (!silent) say(tr("Community rules updated ({0} rules).", r.ruleCount))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("Rules", "Update failed", e)
                _rulesInfo.update { it.copy(updating = false, error = describe(e)) }
                if (!silent) say(tr("Could not update the rules: {0}", describe(e)))
            }
        }
    }

    // ---- diagnostics ---------------------------------------------------------------------------------

    fun crashText(): String? {
        val f = File(getApplication<Application>().filesDir, RimpyDroidApp.CRASH_FILE)
        return if (f.isFile) FileUtil.readTextOrNull(f, 256 * 1024) else null
    }

    fun clearCrash() {
        File(getApplication<Application>().filesDir, RimpyDroidApp.CRASH_FILE).delete()
    }
}
