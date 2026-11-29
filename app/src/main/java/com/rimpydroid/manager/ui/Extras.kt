package com.rimpydroid.manager.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.rimpydroid.manager.core.CollectionRecord
import com.rimpydroid.manager.core.FileUtil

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

/** Returns a function that opens Android's file picker for a ZIP with mods; the chosen file is unpacked into the Mods folder. */
@Composable
fun rememberZipPicker(vm: AppViewModel): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.installZip(uri, uriDisplayName(context, uri, "mods.zip"))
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
