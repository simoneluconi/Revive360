package com.simoneluconi.revive360.ui

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simoneluconi.revive360.EventLog
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.link.CameraBle
import com.simoneluconi.revive360.ui.theme.LocalAppColors

/**
 * The phone's Bluetooth or Wi-Fi off: what it stops, and a button to switch it on. Bluetooth goes on
 * through the system's own question; Wi-Fi only from its panel (Android lets no app switch it on).
 * The link starts over by itself once they are on. [bluetooth] false: a place where it is not needed.
 */
@Composable
internal fun RadioNotices(bluetooth: Boolean = true) {
    val radios = LocalActions.current.app.radios
    val context = LocalContext.current
    val bluetoothOn by radios.bluetooth.collectAsStateWithLifecycle()
    val wifiOn by radios.wifi.collectAsStateWithLifecycle()
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    // Without the Bluetooth permission the missing permissions are named instead, and the system's
    // question can't be asked
    if (bluetooth && !bluetoothOn && CameraBle.allowed(context)) {
        Notice(stringResource(R.string.bluetooth_off), stringResource(R.string.bluetooth_turn_on), AppIcons.Bluetooth) {
            try {
                enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (e: Exception) {
                EventLog.log("Bluetooth: no switch-on dialog (${e.javaClass.simpleName}), opening its settings")
                open(context, Settings.ACTION_BLUETOOTH_SETTINGS)
            }
        }
    }
    if (!wifiOn) {
        Notice(stringResource(R.string.wifi_off), stringResource(R.string.wifi_turn_on), AppIcons.Wifi) {
            if (!open(context, Settings.Panel.ACTION_WIFI)) open(context, Settings.ACTION_WIFI_SETTINGS)
        }
    }
}

@Composable
private fun Notice(text: String, action: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Spacer(Modifier.height(14.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.Warning, colors.warn, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        Label(text, Modifier.weight(1f), size = 14.sp)
    }
    Spacer(Modifier.height(10.dp))
    PillButton(action, icon = icon, onClick = onClick)
}

private fun open(context: Context, action: String): Boolean =
    runCatching { context.startActivity(Intent(action)) }.isSuccess
