package com.rimpydroid.manager.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.FileUtil
import com.rimpydroid.manager.core.ModsZip

// Small pieces that several screens share: the size of the text, the questions the app asks from anywhere, and the
// pickers for files that come into the app (a save file, a ZIP).

/** Makes the text [percent] % of its normal size for everything inside (the pictures and the spacing stay as they are). */
@Composable
fun ProvideTextScale(percent: Int, content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val factor = percent.coerceIn(50, 300) / 100f
    val density = remember(base.density, base.fontScale, factor) { Density(base.density, base.fontScale * factor) }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

/** The name of the file behind [uri] (what the other app calls it), or the last part of its path; [fallback] when there is none. */
fun uriDisplayName(context: Context, uri: Uri, fallback: String): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
    } catch (e: Exception) {
        // not a content provider that tells names
    }
    return uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { fallback }
}

/**
 * Returns a function that opens Android's file picker for a RimWorld save (.rws); the chosen file is read and the page
 * "Save file" opens. Android does not know the type of a .rws, so every file can be picked.
 */
@Composable
fun rememberSavePicker(vm: AppViewModel): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openSaveFile(uri, uriDisplayName(context, uri, "save.rws"))
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/**
 * The file picker for ZIP files: several can be picked at once, and the picked files are offered with a grant that can be
 * kept ([Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION]), because they are read later, when it is their turn in the queue.
 */
private class PickZips : ActivityResultContract<Array<String>, List<Uri>>() {
    // written out here (the same intent as Android's own "open several documents") so that it does not depend on that class being open for extension
    override fun createIntent(context: Context, input: Array<String>): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, input)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        // one file comes as data, several as a clip; the same file is not listed twice
        val uris = LinkedHashSet<Uri>()
        intent.data?.let { uris.add(it) }
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
        }
        return uris.toList()
    }
}

/**
 * Returns a function that opens Android's file picker for ZIP files with mods (one or several); one file is unpacked into the
 * Mods folder at once, several are asked about first and installed one after the other as one job.
 */
@Composable
fun rememberZipPicker(vm: AppViewModel): () -> Unit {
    val context = LocalContext.current
    val contract = remember { PickZips() }
    val launcher = rememberLauncherForActivityResult(contract) { uris ->
        vm.pickedZips(uris.map { ZipPick(it, uriDisplayName(context, it, "mods.zip")) })
    }
    return {
        launcher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
    }
}

// ---- questions the app asks from anywhere -------------------------------------------------------------------

/** The dialogs that the view model can raise at any time: mods that others need, a big download, a link on the clipboard. */
@Composable
fun GlobalDialogs(vm: AppViewModel) {
    val dependents by vm.dependentsAsk.collectAsState()
    val sizeAsk by vm.sizeAsk.collectAsState()
    val offer by vm.linkOffer.collectAsState()
    val zipAsk by vm.zipAsk.collectAsState()
    val zipReady by vm.zipReady.collectAsState()
    val zipInstallAsk by vm.zipInstallAsk.collectAsState()
    val zipReport by vm.zipReport.collectAsState()
    val historyPreview by vm.historyPreview.collectAsState()
    val context = LocalContext.current

    zipAsk?.let { ask -> ZipAskDialog(ask, onMake = { scope, name -> vm.confirmZip(scope, name) }, onCancel = { vm.cancelZipAsk() }) }
    zipReady?.let { ready ->
        val rimDroidInstalled = remember(ready) { rimDroidLaunchIntent(context) != null }
        ZipReadyDialog(
            ready,
            rimDroidInstalled = rimDroidInstalled,
            onOpenRimDroid = { if (!openRimDroid(context)) vm.rimDroidOpenFailed() },
            // the window stays open after the share sheet, so a person who backs out of it can share again
            onShare = { if (!shareZipFiles(context, ready.files, ready.title)) vm.zipShareFailed() },
            onClose = { vm.dismissZipReady() },
        )
    }
    historyPreview?.let { state ->
        HistoryPreviewDialog(
            state,
            onSwitch = { vm.previewHistory(it) },
            onApply = { vm.applyHistoryPreview() },
            onClose = { vm.closeHistoryPreview() },
        )
    }
    zipInstallAsk?.let { ask -> ZipInstallAskDialog(ask, onInstall = { vm.confirmInstallZips() }, onCancel = { vm.cancelInstallZips() }) }
    zipReport?.let { report -> ZipReportDialog(report, onEnable = { vm.enableZipReportMods() }, onClose = { vm.dismissZipReport() }) }
    dependents?.let { ask -> DependentsDialog(ask, onAlso = { vm.confirmDependents(true) }, onOnly = { vm.confirmDependents(false) }, onCancel = { vm.cancelDependents() }) }
    sizeAsk?.let { ask -> SizeAskDialog(ask, onGo = { vm.confirmSizeAsk() }, onCancel = { vm.cancelSizeAsk() }) }
    offer?.let { text ->
        AppDialog(
            onDismissRequest = { vm.dismissLinkOffer() },
            title = { Text(tr("Workshop link found")) },
            text = {
                Column {
                    Text(tr("A Workshop link is on your clipboard. Open it in the Workshop tab?"), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.acceptLinkOffer() }) { Text(tr("Open")) } },
            dismissButton = { TextButton(onClick = { vm.dismissLinkOffer() }) { Text(tr("Not now")) } },
        )
    }
}

/** "Make ZIP": which mods go in (the ticked ones, the enabled ones or all) and what the ZIP is called. */
@Composable
private fun ZipAskDialog(ask: ZipAsk, onMake: (ZipScope, String) -> Unit, onCancel: () -> Unit) {
    var scope by rememberSaveable { mutableStateOf(ask.scope) }
    var name by rememberSaveable { mutableStateOf("") }
    val count = ask.counts[scope] ?: 0
    val suggested = ModsZip.defaultName(count, ask.stamp)
    AppDialog(
        onDismissRequest = onCancel,
        title = { Text(tr("Make ZIP")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (option in ZipScope.values()) {
                    val n = ask.counts[option] ?: 0
                    if (n == 0) continue
                    val label = when (option) {
                        ZipScope.TICKED -> tr("Ticked mods ({0})", n)
                        ZipScope.ENABLED -> tr("Enabled mods ({0})", n)
                        ZipScope.ALL -> tr("All installed mods ({0})", n)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = scope == option, role = Role.RadioButton, onClick = { scope = option }),
                    ) {
                        RadioButton(selected = scope == option, onClick = null, modifier = Modifier.padding(end = 8.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(tr("Name")) },
                    placeholder = { Text(suggested, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    tr("The ZIP goes into the Exports folder of RimpyDroid; a ZIP with the same name is replaced. Core and the DLC are never in it."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onMake(scope, name) }, enabled = count > 0) { Text(tr("Make ZIP")) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr("Cancel")) } },
    )
}

/**
 * A ZIP of mods is done: where it is, what was left out, the button that opens RimDroid (its mod installer picks the ZIP
 * from this folder) and the one that shares the ZIP with any other app.
 */
@Composable
private fun ZipReadyDialog(ready: ZipReady, rimDroidInstalled: Boolean, onOpenRimDroid: () -> Unit, onShare: () -> Unit, onClose: () -> Unit) {
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(tr("ZIP ready")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("Mods in the ZIP: {0} ({1})", ready.mods, FileUtil.humanSize(ready.bytes)), style = MaterialTheme.typography.bodyMedium)
                for (f in ready.files) {
                    Text(f.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
                ready.files.firstOrNull()?.parentFile?.let { dir ->
                    Text(
                        tr("Saved in {0}", dir.path),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                for (note in ready.notes) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = warningColor(), modifier = Modifier.padding(top = 8.dp))
                }
                Text(
                    tr("RimDroid cannot receive shared files, so it is not in the Share list. Open RimDroid, go to its mod installer and pick this ZIP from the folder above."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (rimDroidInstalled) {
                    OutlinedButton(onClick = onOpenRimDroid, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(tr("Open RimDroid")) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onShare) { Text(tr("Share")) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr("Close")) } },
    )
}

/** Several ZIP files were picked: what is about to be installed, before anything is touched. */
@Composable
private fun ZipInstallAskDialog(ask: ZipInstallAsk, onInstall: () -> Unit, onCancel: () -> Unit) {
    AppDialog(
        onDismissRequest = onCancel,
        title = { Text(tr("Install from ZIP files")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    tr("Install the mods of these {0} ZIP files into the Mods folder? A mod that is installed already is replaced by the copy in the ZIP file.", ask.picks.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val shown = ask.picks.take(8)
                for (p in shown) {
                    Text("• ${p.name}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                }
                if (ask.picks.size > shown.size) {
                    Text(tr("…and {0} more", ask.picks.size - shown.size), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onInstall) { Text(tr("Install")) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr("Cancel")) } },
    )
}

/** What became of each ZIP file of a batch: the totals first, then one line for each file, the ones with a problem marked. */
@Composable
private fun ZipReportDialog(report: ZipReport, onEnable: () -> Unit, onClose: () -> Unit) {
    val closeButton: @Composable () -> Unit = { TextButton(onClick = onClose) { Text(tr("Close")) } }
    val enableButton: @Composable () -> Unit = { TextButton(onClick = onEnable) { Text(tr("Enable")) } }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Install from ZIP files")) },
        text = {
            // a lazy list: a report of many ZIP files builds only the lines that are on the screen
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item(key = "summary") {
                    Text(report.summary, style = MaterialTheme.typography.bodyMedium)
                }
                items(report.rows.size, key = { "row-$it" }) { i ->
                    val row = report.rows[i]
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                        // the sentence itself says what happened; the mark only helps the eye find the files with a problem
                        Icon(
                            if (row.ok) Icons.Default.Check else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (row.ok) okColor() else warningColor(),
                            modifier = Modifier.padding(top = 2.dp).size(16.dp),
                        )
                        Text(row.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        // with new mods to enable: "Enable" and "Close"; without: only "Close"
        confirmButton = if (report.enableIds.isNotEmpty()) enableButton else closeButton,
        dismissButton = if (report.enableIds.isNotEmpty()) closeButton else null,
    )
}

@Composable
private fun DependentsDialog(ask: DependentsAsk, onAlso: () -> Unit, onOnly: () -> Unit, onCancel: () -> Unit) {
    val title = if (ask.targets.size == 1) tr("Other mods need {0}", ask.targets[0].name) else tr("Other mods need these mods")
    AppDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("These enabled mods need what you are removing:"), style = MaterialTheme.typography.bodyMedium)
                val shown = ask.broken.take(12)
                for (m in shown) {
                    Text("• ${m.name}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                }
                if (ask.broken.size > shown.size) {
                    Text(
                        tr("…and {0} more", ask.broken.size - shown.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onAlso) { Text(tr("Disable them too")) } },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text(tr("Cancel")) }
                TextButton(onClick = onOnly) { Text(tr("Leave them enabled")) }
            }
        },
    )
}

@Composable
private fun SizeAskDialog(ask: SizeAsk, onGo: () -> Unit, onCancel: () -> Unit) {
    val check = ask.check
    val total = FileUtil.humanSize(check.totalBytes)
    val fits = check.fits
    AppDialog(
        onDismissRequest = onCancel,
        title = { Text(if (fits) tr("Big download") else tr("Not enough free space")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val body = when {
                    check.freeBytes <= 0L -> tr("These downloads are about {0}. Go on?", total)
                    fits -> tr("These downloads are about {0} and you have {1} free. Go on?", total, FileUtil.humanSize(check.freeBytes))
                    else -> tr(
                        "These downloads are about {0} and need about {1} of room, but only {2} is free. They may not fit.",
                        total,
                        FileUtil.humanSize(check.neededBytes),
                        FileUtil.humanSize(check.freeBytes),
                    )
                }
                Text(body, style = MaterialTheme.typography.bodyMedium)
                if (check.unknown > 0) {
                    Text(
                        tr("{0} of them have no known size (an update only fetches what changed).", check.unknown),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onGo) {
                Text(
                    if (fits) tr("Download") else tr("Download anyway"),
                    color = if (fits) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr("Cancel")) } },
    )
}

/** Picks one of your own collections for the ticked mods, or makes a new one that starts with them. */
@Composable
fun AddManyToCollectionDialog(
    count: Int,
    own: List<CollectionRecord>,
    onPick: (collectionId: Long) -> Unit,
    onNew: (title: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add the ticked mods to a collection")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (own.isEmpty()) {
                    Text(tr("You have no collection of your own yet. Make one with these mods in it:"), style = MaterialTheme.typography.bodyMedium)
                } else {
                    for (c in own) {
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(c.id) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Text(
                        tr("Or make a new one with these mods in it:"),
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
