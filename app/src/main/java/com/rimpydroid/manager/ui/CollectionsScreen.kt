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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionOps
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.CollectionStatus
import com.rimpydroid.manager.core.FolderInfo
import com.rimpydroid.manager.core.UpdateState
import com.rimpydroid.manager.service.TaskStatus

/**
 * The "Collections" tab: the Workshop collections that were downloaded (or added by their link) and the collections of
 * your own, each one a unit that can be applied, enabled, updated, exported or deleted on its own, whatever else is
 * installed. A tap on a collection opens its page with the mods in it.
 */
@Composable
fun CollectionsScreen(vm: AppViewModel, padding: PaddingValues) {
    val collections by vm.collections.collectAsState()
    val folders by vm.collectionFolders.collectAsState()
    val lib by vm.library.collectAsState()
    val tasks by vm.downloads.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var making by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var applyingId by remember { mutableStateOf<Long?>(null) }
    var deletingId by remember { mutableStateOf<Long?>(null) }
    val activeSet = remember(lib.active) { lib.active.toHashSet() }
    val busy = remember(tasks) {
        tasks.filter { it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING }.map { it.workshopId }.toHashSet()
    }
    fun statusOf(record: CollectionRecord): CollectionStatus =
        CollectionOps.status(record, lib.workshopInstalled, activeSet) { mod -> lib.updates[mod.key]?.state == UpdateState.UPDATE_AVAILABLE }

    LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "actions") {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(onClick = { adding = true }) { Text(tr("Add collection")) }
                OutlinedButton(onClick = { making = true }) { Text(tr("New collection")) }
                OutlinedButton(onClick = { vm.updateAllCollections() }, enabled = collections.isNotEmpty()) { Text(tr("Update all")) }
                OutlinedButton(onClick = { comparing = true }) { Text(tr("Compare orders")) }
            }
        }
        item(key = "jobs") { FileJobsBar(vm) }
        if (collections.isEmpty()) {
            item(key = "empty") {
                CenteredMessage(
                    tr("No collections yet"),
                    tr(
                        "A collection that you download from the Workshop tab is kept here, so that you can update, apply or " +
                            "delete each one on its own. You can also add one by its link, or make one of your own.",
                    ),
                )
            }
        }
        items(collections, key = { it.id }) { record ->
            CollectionCard(
                record = record,
                status = statusOf(record),
                folder = folders[record.id],
                downloading = record.members.count { it.id in busy },
                onOpen = { vm.openPage(Page.Collection(record.id)) },
                onApply = { applyingId = record.id },
                onEnable = { vm.applyCollection(record.id, false) },
                onUpdate = { vm.updateCollection(record.id) },
                onCopy = { vm.copyCollectionToFolder(record.id) },
                onZip = { vm.exportCollectionZip(record.id) },
                onOwnCopy = { vm.copyCollectionAsOwn(record.id) },
                onDelete = { deletingId = record.id },
            )
        }
    }

    if (adding) {
        AddCollectionDialog(
            onAdd = { text, download ->
                adding = false
                vm.addCollections(text, download)
            },
            onDismiss = { adding = false },
        )
    }
    if (making) {
        NewCollectionDialog(
            onCreate = { title, fromLoadOrder ->
                making = false
                vm.createCollection(title, fromLoadOrder)
            },
            onDismiss = { making = false },
        )
    }
    if (comparing) {
        CompareDialog(vm = vm, first = CompareSource.current(), onDismiss = { comparing = false })
    }
    val applying = applyingId?.let { id -> collections.firstOrNull { it.id == id } }
    if (applying != null) {
        ConfirmDialog(
            title = tr("Apply \"{0}\"?", applying.title),
            text = tr(
                "Your load order becomes the {0} installed mods of this collection, sorted, plus the Core and DLC that are " +
                    "listed now. You can undo it.",
                statusOf(applying).installed,
            ),
            confirmLabel = tr("Apply"),
            onConfirm = {
                applyingId = null
                vm.applyCollection(applying.id, true)
            },
            onDismiss = { applyingId = null },
        )
    }
    val deleting = deletingId?.let { id -> collections.firstOrNull { it.id == id } }
    if (deleting != null) {
        DeleteCollectionDialog(
            record = deleting,
            folder = folders[deleting.id],
            onDelete = { withFolder ->
                deletingId = null
                vm.deleteCollection(deleting.id, withFolder)
            },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun CollectionCard(
    record: CollectionRecord,
    status: CollectionStatus,
    folder: FolderInfo?,
    downloading: Int,
    onOpen: () -> Unit,
    onApply: () -> Unit,
    onEnable: () -> Unit,
    onUpdate: () -> Unit,
    onCopy: () -> Unit,
    onZip: () -> Unit,
    onOwnCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var menu by remember { mutableStateOf(false) }
    AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(onClick = onOpen)) {
                    Text(record.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    if (record.own) Tag(tr("Your collection"), MaterialTheme.colorScheme.primary, Modifier.padding(top = 2.dp))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = tr("More")) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(tr("Open")) }, onClick = { menu = false; onOpen() })
                        DropdownMenuItem(text = { Text(tr("Copy mods to its folder")) }, onClick = { menu = false; onCopy() })
                        DropdownMenuItem(text = { Text(tr("Make ZIP")) }, onClick = { menu = false; onZip() })
                        if (!record.own) {
                            DropdownMenuItem(text = { Text(tr("Make my own copy")) }, onClick = { menu = false; onOwnCopy() })
                            DropdownMenuItem(text = { Text(tr("Open on Steam")) }, onClick = { menu = false; uriHandler.openUri(record.url) })
                        }
                        DropdownMenuItem(text = { Text(tr("Delete…")) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
            Column(Modifier.clickable(onClick = onOpen)) {
                Text(
                    tr("{0} mods, {1} installed, {2} enabled", status.total, status.installed, status.active),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val notes = ArrayList<String>()
                if (status.updates == 1) notes.add(tr("1 update available")) else if (status.updates > 1) notes.add(tr("{0} updates available", status.updates))
                if (status.missing > 0) notes.add(tr("{0} not installed", status.missing))
                if (downloading > 0) notes.add(tr("{0} downloading", downloading))
                if (!record.own && record.updatedAt > 0L) notes.add(tr("updated {0}", relativeAge(record.updatedAt)))
                if (notes.isNotEmpty()) {
                    Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (folder != null) {
                    Text(
                        tr("Folder: Collections/{0} ({1} of {2} installed mods copied)", folder.name, folder.copied, status.installed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (status.installed > 0) {
                    Text(
                        tr("No folder of its own yet: open the menu and tap \"Copy mods to its folder\"."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onApply,
                    enabled = status.installed > 0,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(tr("Apply")) }
                OutlinedButton(
                    onClick = onEnable,
                    enabled = status.installed > 0,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(tr("Enable")) }
                OutlinedButton(
                    onClick = onUpdate,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(if (record.own) tr("Get missing") else tr("Update")) }
            }
        }
    }
}

@Composable
private fun AddCollectionDialog(onAdd: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add a collection")) },
        text = {
            Column {
                Text(tr("Paste the link of a Workshop collection, or its id. You can paste several."), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(tr("Collection link or id")) },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(text, true) }, enabled = text.isNotBlank()) { Text(tr("Add and download")) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
                TextButton(onClick = { onAdd(text, false) }, enabled = text.isNotBlank()) { Text(tr("Add only")) }
            }
        },
    )
}
