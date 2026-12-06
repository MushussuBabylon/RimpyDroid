package com.rimpydroid.manager.ui

import android.net.Uri
import com.rimpydroid.manager.core.DownloadPlan
import com.rimpydroid.manager.core.GameVersion
import com.rimpydroid.manager.core.HeldMod
import com.rimpydroid.manager.core.HistoryPreview
import com.rimpydroid.manager.core.IgnoreKey
import com.rimpydroid.manager.core.Issue
import com.rimpydroid.manager.core.ModEntry
import com.rimpydroid.manager.core.ResolvedInput
import com.rimpydroid.manager.core.RowSet
import com.rimpydroid.manager.core.SaveInfo
import com.rimpydroid.manager.core.SizeCheck
import com.rimpydroid.manager.core.SearchSort
import com.rimpydroid.manager.core.TrashEntry
import com.rimpydroid.manager.core.Severity
import com.rimpydroid.manager.core.UpdateInfo
import com.rimpydroid.manager.core.UpdateSummary
import com.rimpydroid.manager.core.WorkshopItem
import java.io.File

/** Screens that cover the whole window (the four main tabs live below them). */
sealed class Page {
    object None : Page()
    data class ModDetails(val key: String) : Page()
    object Issues : Page()
    data class FolderPicker(val purpose: PickPurpose) : Page()
    object Backups : Page()
    object Log : Page()
    object Crash : Page()
    object Help : Page()
    object Browse : Page()

    /** One collection: its mods, and what can be done with it. */
    data class Collection(val id: Long) : Page()

    /** What the app keeps on the phone, and how much room it takes. */
    object Storage : Page()

    /** A RimWorld save file set against the installed mods (see [OpenedSave]). */
    object SaveCheck : Page()
}

/** RIMPY_PARENT: the folder in which a RimpyDroid folder is to be made. */
enum class PickPurpose { GAME_DIR, MODS_DIR, CONFIG, RIMPY_PARENT }

/** A short message for the snackbar, optionally with one action. */
class UiMessage(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

/** Everything about the mods on disk and the load order. */
data class LibraryState(
    val loading: Boolean = false,
    val message: String = "",
    /** A scan has finished at least once. */
    val loaded: Boolean = false,
    val error: String? = null,
    val game: GameVersion? = null,
    val mods: List<ModEntry> = emptyList(),
    val ignoredFolders: List<String> = emptyList(),
    /** ModsConfig.xml exists and was read. */
    val configRead: Boolean = false,
    /** The load order, lower-case package ids. */
    val active: List<String> = emptyList(),
    /** What ModsConfig.xml contains right now. */
    val savedActive: List<String> = emptyList(),
    val rows: RowSet = RowSet(emptyList(), emptyList()),
    /** The problems that are shown: everything the checker found, except what the person chose to hide. */
    val issues: List<Issue> = emptyList(),
    /** The problems that were hidden by the person ("Ignore"); they can be shown again. */
    val hiddenIssues: List<Issue> = emptyList(),
    /** Everything the checker found, hidden or not. */
    val rawIssues: List<Issue> = emptyList(),
    /** The problems the person chose to hide, kept on disk. */
    val ignoredKeys: Set<IgnoreKey> = emptySet(),
    /** The mods whose updates are held back, by Workshop id. */
    val held: Map<Long, HeldMod> = emptyMap(),
    /** The load order as ModsConfig.xml had it when the app last read the file (the start, or a change from outside). */
    val baseline: List<String> = emptyList(),
    /** How many steps of the load order can be undone and redone. */
    val undoSteps: Int = 0,
    val redoSteps: Int = 0,
    val updates: Map<String, UpdateInfo> = emptyMap(),
    val updateSummary: UpdateSummary = UpdateSummary(0, 0, 0, 0),
    val checkingUpdates: Boolean = false,
    /** Installed Workshop mods by Workshop id. */
    val workshopInstalled: Map<Long, ModEntry> = emptyMap(),
    /** Remarks from the last sort (rules that had to be ignored). */
    val sortNotes: List<String> = emptyList(),
) {
    val dirty: Boolean get() = active != savedActive
    val differsFromBaseline: Boolean get() = baseline.isNotEmpty() && active != baseline
    val errorCount: Int get() = issues.count { it.severity == Severity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == Severity.WARNING }
    val activeInstalled: Int get() = rows.active.count { !it.missing }
}

data class RulesInfo(
    val ruleCount: Int = 0,
    /** When the cached file was written (epoch millis), 0 = no cache. */
    val cachedAt: Long = 0L,
    val updating: Boolean = false,
    val error: String? = null,
)

data class WorkshopState(
    val query: String = "",
    // "Relevance" ranks what was typed; with nothing typed the list shows what is popular (see WorkshopApi.search)
    val sort: SearchSort = SearchSort.RELEVANCE,
    val collections: Boolean = false,
    val versionTag: String = "",
    val loading: Boolean = false,
    val items: List<WorkshopItem> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    /** A search or link lookup has been run. */
    val searched: Boolean = false,
    /** Set when the text was Workshop links / ids / a collection. */
    val resolved: ResolvedInput? = null,
    val notes: List<String> = emptyList(),
    val error: String? = null,
    /** The text the shown results are for (the box may have been edited since, and "Load more" must not use that). */
    val submitted: String = "",
    /** The Workshop ids that were pasted (when the text was links): the collections among them are the ones to keep. */
    val asked: Set<Long> = emptySet(),
    /** How many items Steam says match, when the page says so. */
    val total: Long? = null,
)

/** Candidates found by the automatic search in the folder picker. */
data class DetectState(
    val running: Boolean = false,
    val done: Boolean = false,
    val gameDirs: List<String> = emptyList(),
    val configFiles: List<String> = emptyList(),
)

/** Why [DependentsAsk] was raised: mods are about to be disabled, or deleted. */
enum class DependentsKind { DISABLE, DELETE }

/**
 * Mods that are about to be disabled or deleted ([targets]) while enabled mods ([broken]) need them: the person is asked
 * whether those are to be disabled as well.
 */
class DependentsAsk(
    val kind: DependentsKind,
    val targets: List<ModEntry>,
    val broken: List<ModEntry>,
    /** For a delete: for good, or into the recycle bin. */
    val permanent: Boolean = true,
)

/** A batch of downloads that is big (or does not fit): the person says whether to go on. */
class SizeAsk(val plans: List<DownloadPlan>, val check: SizeCheck)

/** Which mods of the Mods tab go into a ZIP. */
enum class ZipScope { TICKED, ENABLED, ALL }

/**
 * The question "make a ZIP of which mods, and what is it called?". [counts] is how many mods each scope would pack
 * (Core and the DLC are never in it); [stamp] is the time that goes into the name that is suggested.
 */
class ZipAsk(val scope: ZipScope, val counts: Map<ZipScope, Int>, val stamp: String)

/** A ZIP made from the Mods tab that is finished: the window that offers to share it. [notes] say what was left out. */
class ZipReady(val title: String, val files: List<File>, val bytes: Long, val mods: Int, val notes: List<String>)

/** Which step of the history a preview is about. */
enum class HistoryKind { UNDO, REDO }

/** The open preview of the next undo or redo: what it would change ([preview]), and how many steps each way there are. Only a description. */
class HistoryPreviewState(val kind: HistoryKind, val preview: HistoryPreview, val undoSteps: Int, val redoSteps: Int)

/** A ZIP file that the person picked to install: [name] is what the file is called (by the app that owns it). */
class ZipPick(val uri: Uri, val name: String)

/** Several ZIP files were picked: the person is asked once before they are installed. */
class ZipInstallAsk(val picks: List<ZipPick>)

/** What a batch of ZIP files came to: the totals, one [ZipReportRow] for each ZIP, and the new mods that are not enabled yet. */
class ZipReport(val title: String, val summary: String, val rows: List<ZipReportRow>, val enableIds: List<String>)

/** One line of the report of a batch of ZIP files: [ok] when everything of that ZIP was installed. */
class ZipReportRow(val text: String, val ok: Boolean)

/** The save file that is being looked at (the page [Page.SaveCheck]). */
class OpenedSave(val fileName: String, val info: SaveInfo)

/** Where an item moves in the load order. */
enum class MoveKind { TOP, UP, DOWN, BOTTOM }

/** A copy of ModsConfig.xml made before an older save. */
data class BackupInfo(val file: File, val time: Long, val modCount: Int)

/** A ZIP file in the Exports folder. */
data class ExportFile(val file: File, val bytes: Long, val time: Long)

/** The room that the folder of a collection takes. */
data class FolderUse(val id: Long, val title: String, val name: String, val bytes: Long)

/** What the Storage screen shows. */
data class StorageState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    /** The RimpyDroid folder, or null while there is none. */
    val rootPath: String? = null,
    val freeBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val modsBytes: Long = 0L,
    val modsCount: Int = 0,
    val folders: List<FolderUse> = emptyList(),
    val exports: List<ExportFile> = emptyList(),
    val trash: List<TrashEntry> = emptyList(),
    /** The size of each entry of the bin, by its id. */
    val trashSizes: Map<String, Long> = emptyMap(),
) {
    val foldersBytes: Long get() = folders.sumOf { it.bytes }
    val exportsBytes: Long get() = exports.sumOf { it.bytes }
    val trashBytes: Long get() = trashSizes.values.sum()
}
