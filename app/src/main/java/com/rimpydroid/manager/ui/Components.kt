package com.rimpydroid.manager.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.rimpydroid.manager.core.Bidi
import com.rimpydroid.manager.core.Msg
import com.rimpydroid.manager.core.Severity
import com.rimpydroid.manager.core.SupportedVersions
import com.rimpydroid.manager.core.ThemeColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---- colours ---------------------------------------------------------------------------------------

// Amber and green keep their meaning whatever accent colour is chosen; both are dark enough to read on white.
@Composable
fun warningColor(): Color = if (LocalDarkTheme.current) Color(0xFFFFB74D) else Color(0xFF8F5400)

@Composable
fun okColor(): Color = if (LocalDarkTheme.current) Color(0xFF81C784) else Color(0xFF1B6E2B)

/**
 * The colour of the RimWorld versions a mod supports: green unless another colour was chosen in Settings, and not tied to
 * the accent colour (the accent can be black or white). It is made readable on the white and on the black scheme.
 */
@Composable
fun versionColor(): Color = Color(ThemeColors.versionColorFor(LocalVersionColor.current, LocalDarkTheme.current))

/**
 * The supported versions in colour: [template] is the sentence with "{0}" where the versions go ("For RimWorld {0}", or just
 * "{0}"), the versions have the chosen colour ([versionColor]), and the one that is the installed game's is bold. The words
 * of the sentence keep the colour of the Text that shows this. In a right-to-left language the versions are one island, as
 * [Msg.fill] makes them.
 */
@Composable
fun supportedVersionsText(template: String, list: SupportedVersions.VersionList): AnnotatedString {
    val colour = versionColor()
    val rtl = Msg.rtl
    return remember(template, list, colour, rtl) {
        buildAnnotatedString {
            val at = template.indexOf("{0}")
            if (at >= 0) {
                append(template.substring(0, at))
            } else {
                append(template)
                append(' ')
            }
            if (rtl) append(Bidi.FSI)
            for ((i, p) in list.parts.withIndex()) {
                if (i > 0) append(", ")
                if (p.isGame) withStyle(SpanStyle(color = colour, fontWeight = FontWeight.Bold)) { append(p.text) }
                else withStyle(SpanStyle(color = colour)) { append(p.text) }
            }
            if (list.hidden > 0) append(" +" + list.hidden)
            if (rtl) append(Bidi.PDI)
            if (at >= 0) append(template.substring(at + 3))
        }
    }
}

@Composable
fun severityColor(severity: Severity?): Color = when (severity) {
    Severity.ERROR -> MaterialTheme.colorScheme.error
    Severity.WARNING -> warningColor()
    Severity.INFO -> MaterialTheme.colorScheme.primary
    null -> MaterialTheme.colorScheme.onSurfaceVariant
}

// ---- text helpers ----------------------------------------------------------------------------------

fun formatDate(millis: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(millis))

fun relativeAge(millis: Long): String {
    if (millis <= 0L) return tr("never")
    val diff = System.currentTimeMillis() - millis
    val minutes = diff / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        diff < 0 -> tr("just now")
        minutes < 1 -> tr("just now")
        minutes < 60 -> tr("{0} min ago", minutes)
        hours < 24 -> tr("{0} h ago", hours)
        days < 60 -> if (days == 1L) tr("1 day ago") else tr("{0} days ago", days)
        days < 730 -> tr("{0} months ago", days / 30)
        else -> tr("{0} years ago", days / 365)
    }
}

fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}k"
    n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
    else -> n.toString()
}

// ---- Android helpers -----------------------------------------------------------------------------------

fun shareText(context: Context, title: String, text: String) {
    try {
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        send.putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, title))
    } catch (e: ActivityNotFoundException) {
        // no app can share text
    } catch (e: RuntimeException) {
        // the text is too big to be handed over (Android's limit is about 1 MB)
    }
}

/** The package name of RimDroid, the launcher that runs RimWorld on a phone. */
const val RIMDROID_PACKAGE = "com.rimdroid"

/**
 * The intent that opens RimDroid, or null when it is not installed. Android 11 and later hide the other apps of the phone
 * unless the manifest names them (see the "queries" of the manifest). RimDroid takes mods only through its own mod installer
 * (it has no entry in the share sheet), so opening it is as far as another app can help.
 */
fun rimDroidLaunchIntent(context: Context): Intent? = try {
    context.packageManager.getLaunchIntentForPackage(RIMDROID_PACKAGE)
} catch (e: RuntimeException) {
    null
}

/** Opens RimDroid. Returns false when it is not installed or would not open. */
fun openRimDroid(context: Context): Boolean {
    val intent = rimDroidLaunchIntent(context) ?: return false
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }
}

/**
 * Offers the ZIP files [files] to other apps through Android's share sheet (to send them to a friend or a cloud drive, or to
 * an app that takes a shared ZIP of mods; RimDroid is not one of them, see [openRimDroid]). The files are handed over as
 * "content://" links of the app's FileProvider with permission to read just these files. Returns false when nothing was
 * shared: the files are gone, or no app on the phone takes a ZIP.
 */
fun shareZipFiles(context: Context, files: List<File>, title: String): Boolean {
    val existing = files.filter { it.isFile }
    if (existing.isEmpty()) return false
    return try {
        val authority = context.packageName + ".fileprovider"
        val uris = ArrayList<Uri>(existing.size)
        for (f in existing) uris.add(FileProvider.getUriForFile(context, authority, f))
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.type = "application/zip"
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        // the grant has to be on the intent and on its clip, or the chooser does not pass it on to the app that is picked
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val clip = ClipData.newRawUri(title, uris[0])
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        send.clipData = clip
        context.startActivity(Intent.createChooser(send, title))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: IllegalArgumentException) {
        false // a file the provider has no rule for
    } catch (e: SecurityException) {
        false
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    } catch (e: Exception) {
        // ignore
    }
}

// ---- building blocks ---------------------------------------------------------------------------------------

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, color = color, fontSize = 11.sp, maxLines = 1)
    }
}

/** A card with a message and a row of buttons. */
@Composable
fun Banner(
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    content: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    buttons: @Composable RowScope.() -> Unit = {},
) {
    AppCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        containerColor = container,
        contentColor = content,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { buttons() }
        }
    }
}

@Composable
fun CenteredMessage(title: String, text: String = "", modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text.isNotEmpty()) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    supporting: String? = null,
) {
    var value by remember { mutableStateOf(initial) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (supporting != null) {
                    Text(
                        supporting,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("Back"))
    }
}

/** Frame of a full-window page: title bar with a back arrow. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = actions,
            )
        },
        content = content,
    )
}

/** Fills the remaining space with a loading indicator and a short text. */
@Composable
fun LoadingBlock(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.CircularProgressIndicator()
            Text(text, modifier = Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
