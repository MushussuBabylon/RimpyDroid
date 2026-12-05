package com.rimpydroid.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * What the next Undo or Redo would change in the load order, before it is done: the mods it would switch on, the mods it
 * would switch off and the mods that would move, with their places. It only describes: nothing is changed until the
 * person taps Undo or Redo, and looking at it uses no step of the history. The three lists open and close on their own
 * ("Show all" / "Show less"), as in the comparison of two load orders.
 */
@Composable
fun HistoryPreviewDialog(
    state: HistoryPreviewState,
    onSwitch: (HistoryKind) -> Unit,
    onApply: () -> Unit,
    onClose: () -> Unit,
) {
    // which lists are open; they begin closed again when the other kind of step is looked at
    var openEnabled by rememberSaveable(state.kind) { mutableStateOf(false) }
    var openDisabled by rememberSaveable(state.kind) { mutableStateOf(false) }
    var openMoved by rememberSaveable(state.kind) { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val p = state.preview
    val undo = state.kind == HistoryKind.UNDO

    val setOpen: (DiffKind, Boolean, Int) -> Unit = { kind, open, headerIndex ->
        when (kind) {
            DiffKind.ONLY_SECOND -> openEnabled = open
            DiffKind.ONLY_FIRST -> openDisabled = open
            DiffKind.MOVED -> openMoved = open
        }
        // closing a long list from its last line would leave the view somewhere below it: go back to its heading
        if (!open) scope.launch { listState.scrollToItem(headerIndex) }
    }

    AppDialog(
        onDismissRequest = onClose,
        title = { Text(if (undo) tr("Undo preview") else tr("Redo preview")) },
        text = {
            // a lazy list: a change can touch hundreds of mods, and only the lines on the screen are built
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp), state = listState) {
                item(key = "kinds") {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = undo,
                            onClick = { onSwitch(HistoryKind.UNDO) },
                            enabled = state.undoSteps > 0,
                            label = { Text(if (state.undoSteps > 1) tr("Undo ({0})", state.undoSteps) else tr("Undo")) },
                        )
                        FilterChip(
                            selected = !undo,
                            onClick = { onSwitch(HistoryKind.REDO) },
                            enabled = state.redoSteps > 0,
                            label = { Text(if (state.redoSteps > 1) tr("Redo ({0})", state.redoSteps) else tr("Redo")) },
                        )
                    }
                }
                item(key = "summary") {
                    Text(tr("Enabled mods: {0} now, {1} after.", p.countBefore, p.countAfter), style = MaterialTheme.typography.bodyMedium)
                }
                item(key = "note") {
                    Text(
                        tr("Nothing has changed yet."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (p.isEmpty) {
                    item(key = "nothing") {
                        Text(tr("The mods and their order would stay the same."), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                    }
                } else {
                    var next = 3 // the three items above
                    next += diffSection(DiffKind.ONLY_SECOND, tr("Will be enabled ({0})", p.enabled.size), p.enabled, openEnabled, next, setOpen) {
                        tr("{0}: place {1}", it.name, it.place)
                    }
                    next += diffSection(DiffKind.ONLY_FIRST, tr("Will be disabled ({0})", p.disabled.size), p.disabled, openDisabled, next, setOpen) {
                        tr("{0}: now place {1}", it.name, it.place)
                    }
                    diffSection(DiffKind.MOVED, tr("Will move ({0})", p.moved.size), p.moved, openMoved, next, setOpen) {
                        tr("{0}: from place {1} to place {2}", it.name, it.from, it.to)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onApply) { Text(if (undo) tr("Undo") else tr("Redo")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("Cancel")) } },
    )
}
