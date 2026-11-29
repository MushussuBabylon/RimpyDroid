package com.rimpydroid.manager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.Cleanup
import com.rimpydroid.manager.core.CleanupKind
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.ModEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The "Clean up" tool of the Mods tab: delete or disable many mods at once, always after a preview. */
@Composable
fun CleanupDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val lib by vm.library.collectAsState()
    val cfg by vm.config.collectAsState()
    val hasStorage by vm.hasStorageAccess.collectAsState()
    var pending by remember { mutableStateOf<CleanupKind?>(null) }

    val incompatible = remember(lib.mods, lib.active, lib.game) {
        Cleanup.select(CleanupKind.INCOMPATIBLE, lib.mods, lib.active, lib.game)
    }
    val inactive = remember(lib.mods, lib.active, lib.game) {
        Cleanup.select(CleanupKind.INACTIVE, lib.mods, lib.active, lib.game)
    }
    val duplicates = remember(lib.mods, lib.active, lib.game) {
        Cleanup.select(CleanupKind.DUPLICATES, lib.mods, lib.active, lib.game)
    }
    val activeIncompatible = remember(lib.mods, lib.active, lib.game) {
        Cleanup.incompatibleActiveIds(lib.mods, lib.active, lib.game).size
    }

    val kind = pending
    if (kind != null) {
        val picked = when (kind) {
            CleanupKind.INCOMPATIBLE -> incompatible
            CleanupKind.INACTIVE -> inactive
            CleanupKind.DUPLICATES -> duplicates
        }
        ConfirmDelete(
            kind = kind,
            mods = picked,
            all = lib.mods,
            canRecycle = cfg.dataDirFile != null && hasStorage,
            onConfirm = { permanent ->
                vm.deleteMods(picked, permanent)
                onDismiss()
            },
            onBack = { pending = null },
        )
    } else {
        val game = lib.game
        AppDialog(
            onDismissRequest = onDismiss,
            title = { Text(tr("Clean up mods")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    CleanupRow(
                        title = if (game != null) tr("Incompatible with RimWorld {0}", game.short) else tr("Incompatible with your game version"),
                        hint = when {
                            game == null -> tr("The game version is not known. Set the RimWorld folder in Settings.")
                            incompatible.isEmpty() -> tr("None. Every mod fits your game version, or does not say.")
                            else -> counted(incompatible.size, "1 mod is made only for other game versions.", "{0} mods are made only for other game versions.")
                        },
                        action = tr("Delete"),
                        enabled = incompatible.isNotEmpty(),
                        danger = true,
                    ) { pending = CleanupKind.INCOMPATIBLE }
                    HorizontalDivider()
                    CleanupRow(
                        title = tr("Disable incompatible mods"),
                        hint = when {
                            game == null -> tr("The game version is not known.")
                            activeIncompatible == 0 -> tr("None of your enabled mods is incompatible.")
                            else -> counted(
                                activeIncompatible,
                                "Takes 1 enabled mod out of the load order. The files stay, and you can undo it.",
                                "Takes {0} enabled mods out of the load order. The files stay, and you can undo it.",
                            )
                        },
                        action = tr("Disable"),
                        enabled = activeIncompatible > 0,
                    ) {
                        vm.disableIncompatible()
                        onDismiss()
                    }
                    HorizontalDivider()
                    CleanupRow(
                        title = tr("Inactive mods"),
                        hint = if (inactive.isEmpty()) {
                            tr("None. Everything installed is in your load order.")
                        } else {
                            counted(inactive.size, "1 mod is not in your load order.", "{0} mods are not in your load order.")
                        },
                        action = tr("Delete"),
                        enabled = inactive.isNotEmpty(),
                        danger = true,
                    ) { pending = CleanupKind.INACTIVE }
                    HorizontalDivider()
                    CleanupRow(
                        title = tr("Duplicate copies"),
                        hint = if (duplicates.isEmpty()) {
                            tr("None. No mod is installed twice.")
                        } else {
                            counted(
                                duplicates.size,
                                "1 extra copy found (mods installed in more than one folder). The copy the app uses stays.",
                                "{0} extra copies found (mods installed in more than one folder). The copy the app uses stays.",
                            )
                        },
                        action = tr("Delete"),
                        enabled = duplicates.isNotEmpty(),
                        danger = true,
                    ) { pending = CleanupKind.DUPLICATES }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
        )
    }
}

@Composable
private fun CleanupRow(
    title: String,
    hint: String,
    action: String,
    enabled: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onClick, enabled = enabled) {
            Text(action, color = if (danger && enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
    }
}

/** The preview before anything is deleted: what goes, how much space it frees, and what it may break. */
@Composable
private fun ConfirmDelete(
    kind: CleanupKind,
    mods: List<ModEntry>,
    all: List<ModEntry>,
    canRecycle: Boolean,
    onConfirm: (permanent: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val bytes by produceState<Long?>(null, mods) {
        value = withContext(Dispatchers.IO) {
            var total = 0L
            for (m in mods) total += FileUtil.dirSize(m.dir)
            total
        }
    }
    val dependents = remember(mods, all) { Cleanup.brokenDependents(mods, all) }
    val title = when (kind) {
        CleanupKind.INCOMPATIBLE -> counted(mods.size, "Delete 1 incompatible mod?", "Delete {0} incompatible mods?")
        CleanupKind.INACTIVE -> counted(mods.size, "Delete 1 inactive mod?", "Delete {0} inactive mods?")
        CleanupKind.DUPLICATES -> counted(mods.size, "Delete 1 extra copy?", "Delete {0} extra copies?")
    }
    val why = when (kind) {
        CleanupKind.INCOMPATIBLE ->
            tr(
                "These mods name other RimWorld versions only, so they may not work with your game. " +
                    "Some old mods still work. If you are not sure, use Disable instead.",
            )
        CleanupKind.INACTIVE ->
            tr("These mods are not in your load order. Core and the DLCs are never deleted.")
        CleanupKind.DUPLICATES ->
            tr("These are extra copies of mods that are installed in more than one folder. The copy the app uses stays.")
    }
    DeleteChoiceDialog(
        title = title,
        canRecycle = canRecycle,
        enabled = mods.isNotEmpty(),
        dismissLabel = tr("Back"),
        onChoose = onConfirm,
        onDismiss = onBack,
    ) {
        Column {
            Text(why, style = MaterialTheme.typography.bodyMedium)
            val shown = mods.take(12)
            for (m in shown) {
                Text(
                    "• " + m.name + (if (kind == CleanupKind.DUPLICATES) "  " + tr("(folder {0})", m.dir.name) else ""),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (mods.size > shown.size) {
                Text(
                    tr("…and {0} more", mods.size - shown.size),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            val b = bytes
            Text(
                if (b != null) tr("Frees about {0}.", FileUtil.humanSize(b)) else tr("Working out how much space this frees…"),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 10.dp),
            )
            if (dependents.isNotEmpty()) {
                Text(
                    tr(
                        "Careful: these mods you keep need one of the mods above: {0}",
                        dependents.take(5).joinToString { it.name } + (if (dependents.size > 5) "…" else ""),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/**
 * Asked before mods are deleted: the recycle bin (they can be brought back) or deleted for good. What the person picks
 * is done as it is. Without the RimpyDroid folder there is no bin, and only "for good" is offered.
 */
@Composable
fun DeleteChoiceDialog(
    title: String,
    canRecycle: Boolean,
    onChoose: (permanent: Boolean) -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    dismissLabel: String = tr("Cancel"),
    content: @Composable () -> Unit,
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                content()
                Text(
                    if (canRecycle) {
                        tr(
                            "Recycle bin: the mods are only moved to RimpyDroid/Trash and can be brought back (Settings > Storage). " +
                                "Delete for good: they are gone and cannot be restored.",
                        )
                    } else {
                        tr("This cannot be undone. Mods from the Workshop can be downloaded again.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        },
        confirmButton = {
            if (canRecycle) {
                TextButton(onClick = { onChoose(false) }, enabled = enabled) { Text(tr("Recycle bin")) }
            } else {
                TextButton(onClick = { onChoose(true) }, enabled = enabled) {
                    Text(tr("Delete for good"), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(dismissLabel) }
                if (canRecycle) {
                    TextButton(onClick = { onChoose(true) }, enabled = enabled) {
                        Text(tr("Delete for good"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
    )
}

/** A whole sentence in its one form (for 1) or its many form ({0} is the number), each translated as it stands. */
private fun counted(n: Int, one: String, many: String): String = if (n == 1) tr(one) else tr(many, n)
