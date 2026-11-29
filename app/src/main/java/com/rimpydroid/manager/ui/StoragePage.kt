package com.rimpydroid.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.ModEntry
import com.rimpydroid.manager.core.ModSizes
import com.rimpydroid.manager.core.TrashEntry
import java.io.File

/**
 * What the app keeps on the phone and how much room each part takes: the Mods folder, the folder of each collection (with
 * its own copies of the mods), the ZIP files that were made, and the recycle bin. Everything can be cleared from here.
 */
@Composable
fun StoragePage(vm: AppViewModel) {
    val s by vm.storage.collectAsState()
    val cfg by vm.config.collectAsState()
    val lib by vm.library.collectAsState()
    val sizes by vm.modSizes.collectAsState()
    val measuring by vm.sizesMeasuring.collectAsState()
    val hasStorage by vm.hasStorageAccess.collectAsState()
    LaunchedEffect(Unit) {
        vm.refreshStorage()
        if (vm.modSizes.value.isEmpty()) vm.measureModSizes()
    }
    val biggest = remember(lib.mods, sizes) { ModSizes.biggest(lib.mods, sizes, 15) }
    var deletingMod by remember { mutableStateOf<ModEntry?>(null) }
    var deletingFolder by remember { mutableStateOf<FolderUse?>(null) }
    var deletingEntry by remember { mutableStateOf<TrashEntry?>(null) }
    var emptying by remember { mutableStateOf(false) }
    var deletingZip by remember { mutableStateOf<File?>(null) }
    var deletingAllZips by remember { mutableStateOf(false) }

    PageScaffold(
        title = tr("Storage"),
        onBack = { vm.closePage() },
        actions = { TextButton(onClick = { vm.refreshStorage() }) { Text(tr("Measure again")) } },
    ) { pad ->
        if (!s.loaded) {
            LoadingBlock(tr("Measuring what the app keeps…"), Modifier.padding(pad))
            return@PageScaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item(key = "jobs") { FileJobsBar(vm) }
            item(key = "space") {
                SettingsCard(tr("Room on the phone")) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (s.totalBytes > 0L) {
                            val used = (s.totalBytes - s.freeBytes).coerceAtLeast(0L)
                            Text(
                                tr("{0} free of {1}", FileUtil.humanSize(s.freeBytes), FileUtil.humanSize(s.totalBytes)),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            LinearProgressIndicator(
                                progress = { (used.toFloat() / s.totalBytes).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                        } else {
                            Text(tr("The free room could not be read."), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            tr(
                                "Every collection keeps its own copies of its mods, so the same mod can lie in several places. " +
                                    "This page shows where the room goes, and you can clear what you do not need.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        val root = s.rootPath
                        if (root != null) {
                            Text(
                                tr("The RimpyDroid folder: {0}", root),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            item(key = "mods") {
                SettingsCard(tr("Mods folder")) {
                    CardRow(
                        title = if (s.modsCount == 1) tr("1 mod") else tr("{0} mods", s.modsCount),
                        summary = FileUtil.humanSize(s.modsBytes),
                    )
                }
            }
            item(key = "biggest") {
                SettingsCard(tr("Biggest mods")) {
                    if (biggest.isEmpty()) {
                        CardRow(
                            title = if (measuring) tr("Measuring the mods…") else tr("No sizes yet."),
                            summary = tr("The mods that take the most room are listed here, with a button to delete them."),
                        )
                    }
                    for ((i, pair) in biggest.withIndex()) {
                        val (mod, bytes) = pair
                        if (i > 0) CardDivider()
                        CardRow(
                            title = mod.name,
                            summary = FileUtil.humanSize(bytes) + " · " + mod.dir.name,
                            trailing = { TextButton(onClick = { deletingMod = mod }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) } },
                        )
                    }
                    if (biggest.isNotEmpty() && measuring) {
                        CardDivider()
                        CardRow(title = tr("Measuring the mods…"))
                    }
                }
            }
            item(key = "folders") {
                SettingsCard(tr("Collection folders")) {
                    if (s.folders.isEmpty()) {
                        CardRow(title = tr("No collection has a folder yet."), summary = tr("A folder is made when a mod of the collection is installed."))
                    }
                    for ((i, f) in s.folders.withIndex()) {
                        if (i > 0) CardDivider()
                        CardRow(
                            title = f.title,
                            summary = "Collections/${f.name} · ${FileUtil.humanSize(f.bytes)}",
                            trailing = { TextButton(onClick = { deletingFolder = f }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) } },
                        )
                    }
                    if (s.folders.isNotEmpty()) {
                        CardDivider()
                        CardRow(title = tr("Together"), summary = FileUtil.humanSize(s.foldersBytes))
                    }
                    CardDivider()
                    CardRow(
                        title = tr("Copy to the folders automatically"),
                        summary = tr("A mod that is installed or added to a collection is copied into the folder of that collection at once. When this is off, only \"Copy to folder\" copies."),
                        trailing = { Switch(checked = cfg.autoCopyCollections, onCheckedChange = { vm.setAutoCopy(it) }) },
                    )
                }
            }
            item(key = "zips") {
                SettingsCard(tr("ZIP files")) {
                    if (s.exports.isEmpty()) {
                        CardRow(title = tr("No ZIP files."), summary = tr("\"Make ZIP\" on a collection puts its ZIP in RimpyDroid/Exports."))
                    }
                    for ((i, z) in s.exports.withIndex()) {
                        if (i > 0) CardDivider()
                        CardRow(
                            title = z.file.name,
                            summary = FileUtil.humanSize(z.bytes) + " · " + relativeAge(z.time),
                            trailing = { TextButton(onClick = { deletingZip = z.file }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) } },
                        )
                    }
                    if (s.exports.size > 1) {
                        CardDivider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { deletingAllZips = true }) { Text(tr("Delete all ZIP files"), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item(key = "trash") {
                SettingsCard(tr("Recycle bin")) {
                    if (s.trash.isEmpty()) {
                        CardRow(title = tr("The recycle bin is empty."), summary = tr("Mods that you delete into the recycle bin wait here until you restore them or empty it."))
                    }
                    for ((i, e) in s.trash.withIndex()) {
                        if (i > 0) CardDivider()
                        val size = s.trashSizes[e.id] ?: 0L
                        CardRow(
                            title = e.name,
                            summary = FileUtil.humanSize(size) + " · " + tr("deleted {0}", relativeAge(e.deletedAt)),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { vm.restoreFromTrash(listOf(e)) }) { Text(tr("Restore")) }
                                    TextButton(onClick = { deletingEntry = e }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }
                                }
                            },
                        )
                    }
                    if (s.trash.isNotEmpty()) {
                        CardDivider()
                        CardRow(title = tr("Together"), summary = FileUtil.humanSize(s.trashBytes))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { vm.restoreFromTrash(s.trash) }) { Text(tr("Restore all")) }
                            TextButton(onClick = { emptying = true }) { Text(tr("Empty the recycle bin"), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }

    deletingMod?.let { m ->
        DeleteChoiceDialog(
            title = tr("Delete {0}?", m.name),
            canRecycle = cfg.dataDirFile != null && hasStorage,
            onChoose = { permanent ->
                deletingMod = null
                vm.deleteMod(m, permanent)
            },
            onDismiss = { deletingMod = null },
        ) {
            Text(tr("The folder {0} and everything in it is taken out of the Mods folder.", m.dir.name), style = MaterialTheme.typography.bodyMedium)
        }
    }
    deletingFolder?.let { f ->
        ConfirmDialog(
            title = tr("Delete the folder of \"{0}\"?", f.title),
            text = tr(
                "Its own copies of the mods in Collections/{0} are deleted. The collection stays, and so does your Mods folder, " +
                    "so nothing has to be downloaded again. \"Copy to folder\" makes the copies again.",
                f.name,
            ),
            confirmLabel = tr("Delete"),
            danger = true,
            onConfirm = {
                deletingFolder = null
                vm.deleteCollectionFolder(f.id)
            },
            onDismiss = { deletingFolder = null },
        )
    }
    deletingEntry?.let { e ->
        ConfirmDialog(
            title = tr("Delete {0} for good?", e.name),
            text = tr("It is removed from the recycle bin and cannot be restored."),
            confirmLabel = tr("Delete for good"),
            danger = true,
            onConfirm = {
                deletingEntry = null
                vm.deleteFromTrash(listOf(e))
            },
            onDismiss = { deletingEntry = null },
        )
    }
    if (emptying) {
        ConfirmDialog(
            title = tr("Empty the recycle bin?"),
            text = tr("Everything in it is deleted for good and cannot be restored."),
            confirmLabel = tr("Empty the recycle bin"),
            danger = true,
            onConfirm = {
                emptying = false
                vm.emptyTrash()
            },
            onDismiss = { emptying = false },
        )
    }
    deletingZip?.let { z ->
        ConfirmDialog(
            title = tr("Delete {0}?", z.name),
            text = tr("The ZIP file is deleted. You can make it again from the collection."),
            confirmLabel = tr("Delete"),
            danger = true,
            onConfirm = {
                deletingZip = null
                vm.deleteExports(listOf(z))
            },
            onDismiss = { deletingZip = null },
        )
    }
    if (deletingAllZips) {
        ConfirmDialog(
            title = tr("Delete all ZIP files?"),
            text = tr("The ZIP files are deleted. You can make them again from the collections."),
            confirmLabel = tr("Delete"),
            danger = true,
            onConfirm = {
                deletingAllZips = false
                vm.deleteExports(s.exports.map { it.file })
            },
            onDismiss = { deletingAllZips = false },
        )
    }
}
