package com.rimpydroid.manager.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat

/**
 * The switch "check for mod updates every day", shared by the welcome guide and Settings. Turning it on needs
 * notifications to be allowed (Android 13+ asks the person); when they are not, the switch stays off and says why.
 * Returns the function to call with the wanted state.
 */
@Composable
fun rememberDailyCheckSetter(vm: AppViewModel): (Boolean) -> Unit {
    val context = LocalContext.current
    val blocked = tr("Notifications are off for RimpyDroid. Allow them in Android settings to get the daily check.")
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.updateConfig { it.copy(dailyUpdateCheck = granted) }
        if (!granted) Toast.makeText(context, blocked, Toast.LENGTH_LONG).show()
    }
    return remember(vm, launcher, blocked) {
        { on: Boolean ->
            if (!on) {
                vm.updateConfig { it.copy(dailyUpdateCheck = false) }
            } else if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                vm.updateConfig { it.copy(dailyUpdateCheck = true) }
            } else if (Build.VERSION.SDK_INT >= 33) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                Toast.makeText(context, blocked, Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** The row with the switch, for any [SettingsCard]. */
@Composable
fun DailyCheckRow(vm: AppViewModel, checked: Boolean) {
    val set = rememberDailyCheckSetter(vm)
    CardRow(
        title = tr("Check for mod updates every day"),
        summary = tr("Once a day RimpyDroid asks Steam about your Workshop mods and tells you in a notification when some have updates. It never downloads anything by itself."),
        onClick = { set(!checked) },
        trailing = { Switch(checked = checked, onCheckedChange = set) },
    )
}
