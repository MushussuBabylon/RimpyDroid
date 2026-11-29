package com.rimpydroid.manager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionOps
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.FolderInfo
import com.rimpydroid.manager.core.ModEntry

// The small dialogs around collections: making one, adding a mod to one, picking mods for one, deleting one.

/** Asks for the name of a new collection of your own, and whether it starts empty or with the mods of the load order. */
@Composable
fun NewCollectionDialog(onCreate: (title: String, fromLoadOrder: Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var fromLoadOrder by rememberSaveable { mutableStateOf(false) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("New collection")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    tr("A collection of your own: you choose its mods. It gets a folder of its own in Collections, with its own copies of them."),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(tr("Name of the collection")) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
                Column(Modifier.padding(bottom = 6.dp)) {
                    OptionCard(
                        selected = !fromLoadOrder,
                        title = tr("Empty collection"),
                        body = tr("Add mods to it afterwards."),
                        onClick = { fromLoadOrder = false },
                    )
                }
                OptionCard(
                    selected = fromLoadOrder,
                    title = tr("From my load order"),
                    body = tr("The enabled mods, in their order. That order is remembered for the collection."),
                    onClick = { fromLoadOrder = true },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name.trim(), fromLoadOrder) }, enabled = name.isNotBlank()) { Text(tr("Create")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/** Picks one of your own collections for a mod, or makes a new one that starts with it. */
@Composable
fun AddToCollectionDialog(
    modName: String,
    memberId: Long,
    own: List<CollectionRecord>,
    onPick: (collectionId: Long) -> Unit,
    onNew: (title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add \"{0}\" to a collection", modName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (own.isEmpty()) {
                    Text(tr("You have no collection of your own yet. Make one with this mod in it:"), style = MaterialTheme.typography.bodyMedium)
                } else {
                    for (c in own) {
                        val already = c.members.any { it.id == memberId }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !already) { onPick(c.id) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                c.title,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (already) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (already) Tag(tr("Already in it"), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        tr("Or make a new one with this mod in it:"),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(tr("Name of the collection")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onNew(name.trim()) }, enabled = name.isNotBlank()) { Text(tr("Make new")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/** Picks installed mods (from the Workshop or not) to add to one of your own collections. */
@Composable
fun AddModsDialog(candidates: List<ModEntry>, onAdd: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<Long>()) }
    val shown = remember(candidates, query) {
        val q = query.trim()
        if (q.isEmpty()) candidates else candidates.filter { it.name.contains(q, true) || it.meta.authors.contains(q, true) }
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add mods")) },
        text = {
            Column {
                if (candidates.isEmpty()) {
                    Text(tr("Every installed mod is in this collection already."), style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(tr("Search name or author")) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(shown, key = { it.key }) { m ->
                            val ws = CollectionOps.memberIdOf(m)
                            if (ws != null) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { picked = if (ws in picked) picked - ws else picked + ws }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = ws in picked, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
                                    Text(m.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(picked.toList()) }, enabled = picked.isNotEmpty()) {
                Text(if (picked.isEmpty()) tr("Add") else tr("Add {0}", picked.size))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

/**
 * Asks how a collection is deleted: only from the tab, or with its folder. The Mods folder is never touched, in both ways.
 */
@Composable
fun DeleteCollectionDialog(
    record: CollectionRecord,
    folder: FolderInfo?,
    onDelete: (withFolder: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Delete \"{0}\"?", record.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("\"Remove only\" takes the collection out of this tab. Its folder and your Mods folder stay as they are."))
                Text(
                    if (folder != null) {
                        tr(
                            "\"Delete with folder\" also deletes its folder, Collections/{0}, with its own copies of the mods. " +
                                "Your Mods folder is not touched, so nothing has to be downloaded again.",
                            folder.name,
                        )
                    } else {
                        tr("It has no folder of its own yet, so only the collection is deleted. Your Mods folder is not touched.")
                    },
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (record.own) {
                    Text(
                        tr("This is a collection of your own: when it is deleted, its list of mods and its remembered order are gone."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDelete(true) }) { Text(tr("Delete with folder"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
                TextButton(onClick = { onDelete(false) }) { Text(tr("Remove only")) }
            }
        },
    )
}
