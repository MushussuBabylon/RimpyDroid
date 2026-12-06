package com.rimpydroid.manager

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.ViewModelProvider
import com.rimpydroid.manager.ui.AppRoot
import com.rimpydroid.manager.ui.tr
import com.rimpydroid.manager.ui.AppViewModel
import com.rimpydroid.manager.ui.Lang
import com.rimpydroid.manager.ui.RimpyDroidTheme
import com.rimpydroid.manager.ui.isDarkTheme

class MainActivity : ComponentActivity() {

    private lateinit var viewModel: AppViewModel

    private val legacyStorageLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.onResume(hasStorageAccess())
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this)[AppViewModel::class.java]
        setContent {
            val config by viewModel.config.collectAsState()
            val dark = isDarkTheme(config.themeMode)
            // The icons of the status and navigation bar must suit the app's own theme (white or black),
            // which is not necessarily the phone's.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(NAV_LIGHT_SCRIM, NAV_DARK_SCRIM) { dark },
                )
                // what shows behind the app while the keyboard moves or a screen is still being drawn
                window.setBackgroundDrawable(ColorDrawable(if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE))
                onDispose { }
            }
            // the shortcuts of the app icon (long press) have their text in the language of the app
            LaunchedEffect(config.language) { publishShortcuts() }
            RimpyDroidTheme(
                config.themeMode, config.accentColor,
                rtl = Lang.isRtl(Lang.resolve(config.language)), versionColor = config.versionColor,
            ) {
                AppRoot(viewModel, onGrantStorage = { requestStorage() })
            }
        }
        askForNotifications()
        // an intent that started the app is handled once; the system keeps handing the same one back after a rotation
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** A shared link, an opened Workshop link or ZIP file, "Update all" of the notification, or a shortcut of the app icon. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        try {
            when (intent.action) {
                ACTION_UPDATE_ALL -> viewModel.updateAllWhenReady()
                ACTION_OPEN_TAB -> viewModel.requestTab(intent.getIntExtra(EXTRA_TAB, 0))
                ACTION_CHECK_UPDATES -> {
                    viewModel.requestTab(0)
                    viewModel.checkUpdates(manual = true)
                }
                Intent.ACTION_SEND -> {
                    val type = intent.type.orEmpty()
                    if (type.contains("zip", ignoreCase = true)) {
                        // IntentCompat picks the type-safe API on Android 13+ and the old one below, without a deprecation
                        val uri: Uri? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        installZipFrom(uri)
                    } else if (!viewModel.openIncomingText(intent.getStringExtra(Intent.EXTRA_TEXT))) {
                        Toast.makeText(this, tr("No Workshop link found in that text."), Toast.LENGTH_LONG).show()
                    }
                }
                Intent.ACTION_VIEW -> {
                    val data = intent.data
                    val scheme = data?.scheme.orEmpty()
                    if (scheme == "content" || scheme == "file") {
                        installZipFrom(data)
                    } else if (!viewModel.openIncomingText(intent.dataString)) {
                        Toast.makeText(this, tr("No Workshop link found in that text."), Toast.LENGTH_LONG).show()
                    }
                }
            }
        } catch (e: Exception) {
            AppLog.w("Intent", "An incoming intent could not be handled", e)
        }
    }

    private fun installZipFrom(uri: Uri?) {
        if (uri == null) return
        viewModel.installZip(uri, displayNameOf(uri))
    }

    /** The name of the file behind [uri] (what the other app calls it), or the last part of its path. */
    private fun displayNameOf(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        } catch (e: Exception) {
            // not a content provider that tells names
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "mods.zip" }
    }

    // ---- a Workshop link on the clipboard -------------------------------------------------------------

    /** The clipboard may only be looked at while the app has the focus (Android 10 and up), so it is done here. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) offerCopiedLink()
    }

    private fun offerCopiedLink() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val description = cm.primaryClipDescription ?: return
            if (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)) return
            if (!viewModel.shouldReadClipboard(description.timestamp)) return
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            viewModel.offerCopiedText(text)
        } catch (e: Exception) {
            // the clipboard is not available right now
        }
    }

    // ---- the shortcuts of the app icon ----------------------------------------------------------------

    private fun publishShortcuts() {
        try {
            fun shortcut(id: String, label: String, intent: Intent): ShortcutInfoCompat =
                ShortcutInfoCompat.Builder(this, id)
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(IconCompat.createWithResource(this, R.mipmap.ic_launcher))
                    .setIntent(intent)
                    .build()

            fun tabIntent(tab: Int) = Intent(this, MainActivity::class.java).setAction(ACTION_OPEN_TAB).putExtra(EXTRA_TAB, tab)
            val list = listOf(
                shortcut("workshop", tr("Workshop"), tabIntent(1)),
                shortcut("updates", tr("Check for updates"), Intent(this, MainActivity::class.java).setAction(ACTION_CHECK_UPDATES)),
                shortcut("collections", tr("Collections"), tabIntent(2)),
                shortcut("lists", tr("Lists"), tabIntent(3)),
            )
            ShortcutManagerCompat.setDynamicShortcuts(this, list)
        } catch (e: Exception) {
            AppLog.w("Shortcuts", "The shortcuts of the app icon could not be set", e)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume(hasStorageAccess())
    }

    override fun onStop() {
        super.onStop()
        viewModel.flushSave()
    }

    private fun hasStorageAccess(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager()
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    Toast.makeText(this, tr("Open Android settings and allow \"All files access\" for RimpyDroid."), Toast.LENGTH_LONG).show()
                }
            }
        } else {
            legacyStorageLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
    }

    /** The download notification is only visible when this is allowed (Android 13+); asked once. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val settings = Settings(this)
        if (settings.askedNotifications) return
        settings.askedNotifications = true
        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        /** Set by the "Update all" button of the notification about updates. */
        const val ACTION_UPDATE_ALL = "com.rimpydroid.manager.UPDATE_ALL"

        /** A shortcut of the app icon: opens tab [EXTRA_TAB] of the tab bar. */
        const val ACTION_OPEN_TAB = "com.rimpydroid.manager.OPEN_TAB"
        const val ACTION_CHECK_UPDATES = "com.rimpydroid.manager.CHECK_UPDATES"
        const val EXTRA_TAB = "tab"

        // the scrims enableEdgeToEdge() uses behind a 3-button navigation bar
        val NAV_LIGHT_SCRIM = android.graphics.Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
        val NAV_DARK_SCRIM = android.graphics.Color.argb(0x80, 0x1B, 0x1B, 0x1B)
    }
}
