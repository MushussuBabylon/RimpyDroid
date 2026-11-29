package com.rimpydroid.manager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.ModIndex
import com.rimpydroid.manager.core.SaveEntry
import com.rimpydroid.manager.core.SaveGame
import com.rimpydroid.manager.core.SaveModState

/**
 * A RimWorld save file set against the installed mods: the mods the save was made with, which of them are missing,
 * and which mods are enabled now that the save does not know. One tap makes a list or a collection from it and
 * downloads what is missing.
 */
@Composable
fun SaveCheckPage(vm: AppViewModel) {
    val opened by vm.openedSave.collectAsState()
    val lib by vm.library.collectAsState()
    val cfg by vm.config.collectAsState()
    val save = opened
    if (save == null) {
        LaunchedEffect(Unit) { vm.closePage() }
        return
    }
    val comparison = remember(save, lib.mods, lib.active, cfg.ignoresOfficial) {
        SaveGame.compare(save.info, lib.mods, lib.active, cfg.ignoresOfficial)
    }
    val index = remember(lib.mods) { ModIndex(lib.mods) }
    val extra = remember(comparison, index) { comparison.extraActive.map { id -> id to (index[id]?.name ?: id) } }
    val missing = comparison.missing
    val disabled = comparison.disabled
    val fine = remember(comparison) { comparison.entries.filter { it.state == SaveModState.ACTIVE || it.state == SaveModState.GAME } }
    val canDownload = comparison.downloadableIds.isNotEmpty()
    val gameNow = lib.game?.short.orEmpty()
    val gameThen = save.info.shortVersion

    PageScaffold(title = tr("Save file"), onBack = { vm.closePage() }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "summary") {
                AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(save.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (save.info.gameVersion.isNotBlank()) {
                            Text(tr("Made with RimWorld {0}", save.info.gameVersion), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (gameThen.isNotEmpty() && gameNow.isNotEmpty() && gameThen != gameNow) {
                            Text(
                                tr("The game here is {0}: the save was made with another version.", gameNow),
                                style = MaterialTheme.typography.bodySmall,
                                color = warningColor(),
                            )
                        }
                        Text(
                            tr("In the save: {0} · enabled here: {1} · installed but disabled: {2} · missing: {3}", save.info.mods.size, fine.size, disabled.size, missing.size),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (extra.isNotEmpty()) {
                            Text(
                                tr("Enabled here, but not in the save: {0}", extra.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (comparison.sameOrder) {
                            Text(tr("Your load order is the same as the one of the save."), style = MaterialTheme.typography.bodyMedium, color = okColor())
                        }
                    }
                }
            }

            item(key = "actions") {
                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveCheckMakeList(canDownload) }) {
                            Text(if (canDownload) tr("Make a list and download the missing") else tr("Make a list"))
                        }
                        OutlinedButton(onClick = { vm.saveCheckMakeCollection(canDownload) }) {
                            Text(if (canDownload) tr("Make a collection and download the missing") else tr("Make a collection"))
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (canDownload) {
                            OutlinedButton(onClick = { vm.saveCheckDownloadMissing() }) { Text(tr("Download {0} missing", comparison.downloadableIds.size)) }
                        }
                        if (fine.isNotEmpty() || disabled.isNotEmpty()) {
                            OutlinedButton(onClick = { vm.saveCheckEnable() }) { Text(tr("Use this load order")) }
                        }
                    }
                    Text(
                        tr("A list keeps the mods in the order of the save. A collection also remembers where to get them (Workshop mods only)."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (missing.isNotEmpty()) {
                item(key = "head-missing") { SectionTitle(tr("Missing ({0})", missing.size)) }
                items(missing, key = { "m-" + it.mod.id }) { e -> SaveRow(vm, e) }
            }
            if (disabled.isNotEmpty()) {
                item(key = "head-disabled") { SectionTitle(tr("Installed but disabled ({0})", disabled.size)) }
                items(disabled, key = { "d-" + it.mod.id }) { e -> SaveRow(vm, e) }
            }
            if (extra.isNotEmpty()) {
                item(key = "head-extra") { SectionTitle(tr("Enabled here, not in the save ({0})", extra.size)) }
                items(extra, key = { "x-" + it.first }) { (_, name) ->
                    Column {
                        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        HorizontalDivider()
                    }
                }
            }
            if (fine.isNotEmpty()) {
                item(key = "head-fine") { SectionTitle(tr("Enabled here, as in the save ({0})", fine.size)) }
                items(fine, key = { "f-" + it.mod.id }) { e -> SaveRow(vm, e) }
            }
        }
    }
}

@Composable
private fun SaveRow(vm: AppViewModel, e: SaveEntry) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.mod.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(e.mod.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when (e.state) {
                SaveModState.MISSING -> {
                    val wid = e.mod.workshopId
                    if (wid != null) {
                        TextButton(onClick = { vm.downloadMissing(listOf(wid)) }) { Text(tr("Download")) }
                    } else {
                        Tag(tr("No Workshop link"), warningColor())
                    }
                }
                SaveModState.DISABLED -> {
                    val installed = e.installed
                    if (installed != null && installed.id.isNotEmpty()) {
                        TextButton(onClick = { vm.activate(installed.id) }) { Text(tr("Enable")) }
                    }
                }
                SaveModState.ACTIVE -> Tag(tr("Enabled"), okColor())
                SaveModState.GAME -> Tag(tr("Part of the game"), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()
    }
}
