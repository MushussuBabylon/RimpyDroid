package com.rimpydroid.manager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionOps
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.UpdateState
import com.rimpydroid.manager.service.FileJobInfo
import com.rimpydroid.manager.service.JobKind
import com.rimpydroid.manager.service.TaskStatus

/**
 * Progress cards of the file jobs (copying, making a ZIP, bringing mods back), each with Cancel. [collectionId] shows
 * only that collection's; [kind] shows only the jobs of that kind (the Mods and Lists tabs show the ZIP installs).
 */
@Composable
fun FileJobsBar(vm: AppViewModel, collectionId: Long? = null, kind: JobKind? = null) {
    val jobs by vm.fileJobs.collectAsState()
    val shown = jobs.filter { (collectionId == null || it.collectionId == collectionId) && (kind == null || it.kind == kind) }
    for (job in shown) {
        AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(jobTitle(job), style = MaterialTheme.typography.bodyMedium)
                        val line = if (!job.running) tr("Waiting…") else job.progress.label
                        if (line.isNotBlank()) {
                            Text(
                                line,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(onClick = { vm.cancelFileJob(job.id) }) { Text(tr("Cancel")) }
                }
                if (job.running) {
                    if (job.progress.total > 0) {
                        LinearProgressIndicator(progress = { job.progress.fraction }, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp))
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp))
                    }
                }
            }
        }
    }
}

private fun jobTitle(job: FileJobInfo): String = when (job.kind) {
    JobKind.COPY -> tr("Copying mods to the folder of \"{0}\"", job.title)
    JobKind.EXPORT -> tr("Making the ZIP of \"{0}\"", job.title)
    JobKind.RESTORE -> tr("Bringing back mods for \"{0}\"", job.title)
    JobKind.INSTALL -> tr("Installing mods from \"{0}\"", job.title)
}

/**
 * One collection: what is in it and in what order, how much of it is installed, enabled and copied to its folder, and
 * everything that can be done with it. Your own collections can be changed here (rename, add and remove mods).
 */
@Composable
fun CollectionPage(vm: AppViewModel, id: Long) {
    val collections by vm.collections.collectAsState()
    val folders by vm.collectionFolders.collectAsState()
    val lib by vm.library.collectAsState()
    val tasks by vm.downloads.collectAsState()
    val record = collections.firstOrNull { it.id == id }
    if (record == null) {
        LaunchedEffect(id) { vm.closePage() }
        return
    }
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }

    val activeSet = remember(lib.active) { lib.active.toHashSet() }
    val busy = remember(tasks) {
        tasks.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }.map { it.workshopId }.toHashSet()
    }
    val status = remember(record, lib.workshopInstalled, activeSet, lib.updates) {
        CollectionOps.status(record, lib.workshopInstalled, activeSet) { mod -> lib.updates[mod.key]?.state == UpdateState.UPDATE_AVAILABLE }
    }
    val members = remember(record) { CollectionOps.orderedMembers(record) }
    val remembered = remember(record, lib.active, lib.workshopInstalled) { CollectionOps.orderIsRemembered(record, lib.active, lib.workshopInstalled) }
    val hasSaved = remember(record) { CollectionOps.hasSavedOrder(record) }
    val folder = folders[record.id]

    PageScaffold(
        title = record.title,
        onBack = { vm.closePage() },
        actions = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = tr("More")) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (record.own) {
                        DropdownMenuItem(text = { Text(tr("Rename…")) }, onClick = { menu = false; renaming = true })
                    }
                    DropdownMenuItem(text = { Text(tr("Compare load orders…")) }, onClick = { menu = false; comparing = true })
                    if (!record.own) {
                        DropdownMenuItem(text = { Text(tr("Make my own copy")) }, onClick = { menu = false; vm.copyCollectionAsOwn(record.id) })
                        DropdownMenuItem(text = { Text(tr("Open on Steam")) }, onClick = { menu = false; uriHandler.openUri(record.url) })
                    }
                    DropdownMenuItem(text = { Text(tr("Delete…")) }, onClick = { menu = false; deleting = true })
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "jobs") { FileJobsBar(vm, record.id) }
            item(key = "summary") {
                AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Tag(
                            if (record.own) tr("Your collection") else tr("Workshop collection"),
                            MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            tr("{0} mods, {1} installed, {2} enabled", status.total, status.installed, status.active),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        val notes = ArrayList<String>()
                        if (status.updates == 1) notes.add(tr("1 update available")) else if (status.updates > 1) notes.add(tr("{0} updates available", status.updates))
                        if (status.missing > 0) notes.add(tr("{0} not installed", status.missing))
                        val downloading = record.members.count { it.id in busy }
                        if (downloading > 0) notes.add(tr("{0} downloading", downloading))
                        if (!record.own && record.updatedAt > 0L) notes.add(tr("updated {0}", relativeAge(record.updatedAt)))
                        if (notes.isNotEmpty()) {
                            Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            if (folder != null) {
                                tr("Folder: Collections/{0} ({1} of {2} installed mods copied)", folder.name, folder.copied, status.installed)
                            } else if (status.installed > 0) {
                                tr("No folder of its own yet: tap \"Copy to folder\".")
                            } else {
                                tr("Its folder is made when its first mod is installed.")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            when {
                                !hasSaved -> tr("Order: not saved. The mods are applied in the order of the collection.")
                                remembered -> tr("Order: saved. Apply puts the mods in it.")
                                else -> tr("Order: saved, but your load order differs from it now.")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "actions") {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Button(onClick = { applying = true }, enabled = status.installed > 0) { Text(tr("Apply")) }
                    OutlinedButton(onClick = { vm.applyCollection(record.id, false) }, enabled = status.installed > 0) { Text(tr("Enable")) }
                    if (status.active > 0 && !remembered) {
                        Button(onClick = { vm.saveCollectionOrder(record.id) }) { Text(tr("Save order")) }
                    }
                    OutlinedButton(onClick = { vm.updateCollection(record.id) }) {
                        Text(if (record.own) tr("Get missing mods") else tr("Update"))
                    }
                    if (status.missing > 0) {
                        OutlinedButton(onClick = { vm.restoreCollectionFromFolders(record.id) }) { Text(tr("Bring back from folders")) }
                    }
                    OutlinedButton(onClick = { vm.copyCollectionToFolder(record.id) }, enabled = status.installed > 0) { Text(tr("Copy to folder")) }
                    OutlinedButton(onClick = { vm.exportCollectionZip(record.id) }, enabled = status.installed > 0 || (folder?.copied ?: 0) > 0) {
                        Text(tr("Make ZIP"))
                    }
                    if (record.own) {
                        OutlinedButton(onClick = { adding = true }) { Text(tr("Add mods…")) }
                    }
                }
            }
            item(key = "title") { SectionTitle(tr("Mods ({0})", members.size)) }
            if (members.isEmpty()) {
                item(key = "empty") {
                    CenteredMessage(
                        tr("No mods yet"),
                        if (record.own) tr("Tap \"Add mods…\", or open a mod and choose \"Add to a collection…\".") else "",
                    )
                }
            }
            items(members, key = { it.id }) { m ->
                val mod = lib.workshopInstalled[m.id]
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = mod != null) { if (mod != null) vm.openPage(Page.ModDetails(mod.key)) }
                        .padding(start = 16.dp, end = if (record.own) 4.dp else 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        mod?.name ?: m.title.ifBlank { if (m.local) m.folder else tr("Workshop item {0}", m.id) },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    if (m.id in busy) {
                        Tag(tr("Downloading"), MaterialTheme.colorScheme.primary)
                    } else if (mod == null) {
                        Tag(tr("Missing"), MaterialTheme.colorScheme.error)
                    } else if (lib.updates[mod.key]?.state == UpdateState.UPDATE_AVAILABLE) {
                        Tag(tr("Update available"), MaterialTheme.colorScheme.primary)
                    } else if (mod.id in activeSet) {
                        Tag(tr("Enabled"), okColor())
                    } else {
                        Tag(tr("Installed"), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (record.own) {
                        IconButton(onClick = { vm.removeFromCollection(record.id, listOf(m.id)) }) {
                            Icon(Icons.Default.Close, contentDescription = tr("Remove from collection"))
                        }
                    }
                }
            }
        }
    }

    if (applying) {
        ConfirmDialog(
            title = tr("Apply \"{0}\"?", record.title),
            text = tr(
                "Your load order becomes the {0} installed mods of this collection, sorted, plus the Core and DLC that are " +
                    "listed now. You can undo it.",
                status.installed,
            ),
            confirmLabel = tr("Apply"),
            onConfirm = {
                applying = false
                vm.applyCollection(record.id, true)
            },
            onDismiss = { applying = false },
        )
    }
    if (deleting) {
        DeleteCollectionDialog(
            record = record,
            folder = folder,
            onDelete = { withFolder ->
                deleting = false
                vm.deleteCollection(record.id, withFolder)
            },
            onDismiss = { deleting = false },
        )
    }
    if (renaming) {
        TextInputDialog(
            title = tr("Rename collection"),
            label = tr("Name of the collection"),
            initial = record.title,
            confirmLabel = tr("Rename"),
            onConfirm = { name ->
                renaming = false
                vm.renameCollection(record.id, name)
            },
            onDismiss = { renaming = false },
        )
    }
    if (adding) {
        val have = remember(record) { record.memberIds.toHashSet() }
        val candidates = remember(lib.mods, have) {
            lib.mods.filter { m -> CollectionOps.memberIdOf(m).let { it != null && it !in have } }.sortedBy { it.name.lowercase() }
        }
        AddModsDialog(
            candidates = candidates,
            onAdd = { ids ->
                adding = false
                vm.addToCollection(record.id, ids)
            },
            onDismiss = { adding = false },
        )
    }
    if (comparing) {
        CompareDialog(vm = vm, first = CompareSource.collection(record), onDismiss = { comparing = false })
    }
}
