package com.simoneluconi.revive360.link

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the phone's Bluetooth and Wi-Fi are on, kept up to date as the user switches them. The
 * link needs both: Bluetooth to wake the camera's Wi-Fi, Wi-Fi to join it.
 */
class Radios(context: Context) {
    private val app = context.applicationContext

    private val _bluetooth = MutableStateFlow(bluetoothNow())
    /** A phone without Bluetooth counts as on: there is nothing to switch on. */
    val bluetooth: StateFlow<Boolean> = _bluetooth.asStateFlow()

    private val _wifi = MutableStateFlow(wifiNow())
    val wifi: StateFlow<Boolean> = _wifi.asStateFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                _bluetooth.value = bluetoothNow()
                _wifi.value = wifiNow()
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        // System broadcasts: the receiver needs no export
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun bluetoothNow(): Boolean = app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled ?: true

    private fun wifiNow(): Boolean = app.getSystemService(WifiManager::class.java)?.isWifiEnabled ?: true
}
