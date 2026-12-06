package com.rimpydroid.manager.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.CompareEntry
import com.rimpydroid.manager.core.DiffPreview
import com.rimpydroid.manager.core.ModList
import com.rimpydroid.manager.core.ModsConfigXml
import com.rimpydroid.manager.core.OrderCompare
import com.rimpydroid.manager.core.OrderDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One of the load orders that can be compared: the current one, a saved list, a collection, or a backup of ModsConfig.xml. */
class CompareSource private constructor(val id: String, val label: String) {
    companion object {
        const val CURRENT = "current"

        fun current() = CompareSource(CURRENT, tr("Your load order now"))
        fun list(l: ModList) = CompareSource("list:" + l.name, tr("List: {0}", l.name))
        fun collection(r: CollectionRecord) = CompareSource("collection:" + r.id, tr("Collection: {0}", r.title))
        fun backup(b: BackupInfo) = CompareSource("backup:" + b.file.name, tr("Backup of {0}", formatDate(b.time)))
    }
}

/**
 * Compares two load orders and shows what differs: the mods only one of them has, and the mods that sit in another place
 * relative to the others. Either one can be the current load order, a saved list, a collection (in the order it would be
 * applied) or a backup of ModsConfig.xml.
 */
@Composable
fun CompareDialog(vm: AppViewModel, first: CompareSource, onDismiss: () -> Unit) {
    val lib by vm.library.collectAsState()
    val lists by vm.lists.collectAsState()
    val collections by vm.collections.collectAsState()
    val backups by vm.backups.collectAsState()
    LaunchedEffect(Unit) { vm.refreshBackups() }

    val sources = remember(lists, collections, backups, Lang.code) {
        buildList {
            add(CompareSource.current())
            for (c in collections) add(CompareSource.collection(c))
            for (l in lists) add(CompareSource.list(l))
            for (b in backups) add(CompareSource.backup(b))
        }
    }
    var firstId by rememberSaveable { mutableStateOf(first.id) }
    var secondId by rememberSaveable { mutableStateOf(if (first.id == CompareSource.CURRENT) "" else CompareSource.CURRENT) }
    var leaveOutOfficial by rememberSaveable { mutableStateOf(true) }

    val diff by produceState<CompareResult?>(null, firstId, secondId, leaveOutOfficial, lib.mods, lists, collections, backups) {
        value = null
        if (secondId.isEmpty()) return@produceState
        value = withContext(Dispatchers.Default) {
            val a = entriesOf(firstId, lib.active, lib.mods, lists, collections, backups)
            val b = entriesOf(secondId, lib.active, lib.mods, lists, collections, backups)
            if (a == null || b == null) {
                CompareResult(null, a == null || b == null)
            } else {
                val aa = if (leaveOutOfficial) OrderCompare.withoutOfficial(a) else a
                val bb = if (leaveOutOfficial) OrderCompare.withoutOfficial(b) else b
                CompareResult(OrderCompare.compare(aa, bb), false)
            }
        }
    }

    // which of the three lists are open ("Show all"); the lists begin closed and close again when another pair is compared
    var openFirst by rememberSaveable { mutableStateOf(false) }
    var openSecond by rememberSaveable { mutableStateOf(false) }
    var openMoved by rememberSaveable { mutableStateOf(false) }
    val closeAll = {
        openFirst = false
        openSecond = false
        openMoved = false
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Compare load orders")) },
        text = {
            // A lazy list: a diff can have thousands of lines, and only the lines that are on the screen are built.
            // heightIn keeps the maximum height finite wherever the dialog is laid out.
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp), state = listState) {
                item(key = "pickers") {
                    Column {
                        SourcePicker(tr("First"), sources, firstId, onPick = {
                            firstId = it
                            closeAll()
                        })
                        SourcePicker(tr("Second"), sources, secondId, onPick = {
                            secondId = it
                            closeAll()
                        })
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                leaveOutOfficial = !leaveOutOfficial
                                closeAll()
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = leaveOutOfficial, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
                            Text(tr("Leave out Core and the DLC"), style = MaterialTheme.typography.bodyMedium)
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    }
                }
                val r = diff
                val d = r?.diff
                when {
                    secondId.isEmpty() -> item(key = "choose") { Text(tr("Choose the second load order."), style = MaterialTheme.typography.bodyMedium) }
                    r == null -> item(key = "comparing") { Text(tr("Comparing…"), style = MaterialTheme.typography.bodyMedium) }
                    d == null -> item(key = "unreadable") { Text(tr("One of them could not be read."), style = MaterialTheme.typography.bodyMedium) }
                    else -> diffItems(
                        d,
                        isOpen = {
                            when (it) {
                                DiffKind.ONLY_FIRST -> openFirst
                                DiffKind.ONLY_SECOND -> openSecond
                                DiffKind.MOVED -> openMoved
                            }
                        },
                        setOpen = { kind, open, headerIndex ->
                            when (kind) {
                                DiffKind.ONLY_FIRST -> openFirst = open
                                DiffKind.ONLY_SECOND -> openSecond = open
                                DiffKind.MOVED -> openMoved = open
                            }
                            // closing a long list from its last line would leave the view somewhere below it: go back to its heading
                            if (!open) scope.launch { listState.scrollToItem(headerIndex) }
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
    )
}

private class CompareResult(val diff: OrderDiff?, val failed: Boolean)

private fun entriesOf(
    id: String,
    active: List<String>,
    mods: List<com.rimpydroid.manager.core.ModEntry>,
    lists: List<ModList>,
    collections: List<CollectionRecord>,
    backups: List<BackupInfo>,
): List<CompareEntry>? = when {
    id == CompareSource.CURRENT -> OrderCompare.fromActive(active, mods)
    id.startsWith("collection:") -> collections.firstOrNull { "collection:" + it.id == id }?.let { OrderCompare.fromCollection(it) }
    id.startsWith("list:") -> lists.firstOrNull { "list:" + it.name == id }?.let { OrderCompare.fromList(it, mods) }
    id.startsWith("backup:") -> backups.firstOrNull { "backup:" + it.file.name == id }
        ?.let { b -> ModsConfigXml.read(b.file)?.activeMods?.let { OrderCompare.fromActive(it, mods) } }
    else -> null
}

@Composable
private fun SourcePicker(label: String, sources: List<CompareSource>, selectedId: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selected = sources.firstOrNull { it.id == selectedId }
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            Row(
                Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    selected?.label ?: tr("Choose…"),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                for (s in sources) {
                    DropdownMenuItem(
                        text = { Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            open = false
                            onPick(s.id)
                        },
                    )
                }
            }
        }
    }
}

/** The three lists of a comparison (also those of the preview of an undo or redo, see HistoryPreviewDialog). */
internal enum class DiffKind { ONLY_FIRST, ONLY_SECOND, MOVED }

/**
 * The lines of a comparison, as items of the dialog's lazy list. Item 0 of that list holds the pickers, so the items
 * counted here begin at 1; [setOpen] is told which item is the heading of the list that is opened or closed.
 */
private fun LazyListScope.diffItems(d: OrderDiff, isOpen: (DiffKind) -> Boolean, setOpen: (DiffKind, Boolean, Int) -> Unit) {
    if (d.identical) {
        item(key = "same") {
            Text(tr("They are the same: the same mods in the same order."), style = MaterialTheme.typography.bodyMedium, color = okColor())
        }
        return
    }
    item(key = "summary") {
        Text(tr("{0} mods are in both and in the same order.", d.sameCount), style = MaterialTheme.typography.bodyMedium)
    }
    var next = 2 // the index of the next item: the pickers and the summary come first
    next += diffSection(DiffKind.ONLY_FIRST, tr("Only in the first ({0})", d.onlyFirst.size), d.onlyFirst, isOpen(DiffKind.ONLY_FIRST), next, setOpen) { it.name }
    next += diffSection(DiffKind.ONLY_SECOND, tr("Only in the second ({0})", d.onlySecond.size), d.onlySecond, isOpen(DiffKind.ONLY_SECOND), next, setOpen) { it.name }
    diffSection(DiffKind.MOVED, tr("In another place ({0})", d.moved.size), d.moved, isOpen(DiffKind.MOVED), next, setOpen) {
        tr("{0}: place {1} in the first, place {2} in the second", it.entry.name, it.from, it.to)
    }
}

/**
 * One list of differences: its heading with the real count, the lines (a preview while it is closed, every line when it
 * is open) and the button that opens or closes it. A line is only worded when it is built, so a list of thousands is
 * cheap until it is looked at. Returns how many items it added, for the index of the next list.
 */
internal fun <T> LazyListScope.diffSection(
    kind: DiffKind,
    title: String,
    entries: List<T>,
    open: Boolean,
    firstIndex: Int,
    setOpen: (DiffKind, Boolean, Int) -> Unit,
    line: (T) -> String,
): Int {
    if (entries.isEmpty()) return 0
    val total = entries.size
    val shown = DiffPreview.visibleCount(total, open)
    val canToggle = DiffPreview.needsToggle(total)
    item(key = "head-$kind") {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            if (canToggle && open) TextButton(onClick = { setOpen(kind, false, firstIndex) }) { Text(tr("Show less")) }
        }
    }
    items(shown, key = { "$kind-$it" }) { i ->
        Text("• " + line(entries[i]), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 1.dp))
    }
    if (canToggle) {
        item(key = "more-$kind") {
            TextButton(onClick = { setOpen(kind, !open, firstIndex) }) { Text(if (open) tr("Show less") else tr("Show all {0}", total)) }
        }
    }
    return DiffPreview.itemCount(total, open)
}
