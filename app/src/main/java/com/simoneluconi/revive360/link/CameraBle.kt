package com.simoneluconi.revive360.link

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import com.simoneluconi.revive360.EventLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * The camera's Bluetooth LE side (docs/firmware/11_bluetooth_control_design.md): it advertises the
 * G360R control service while it is on, so the phone can find it without its Wi-Fi.
 */
object CameraBle {
    val SERVICE: UUID = UUID.fromString("d9c70001-5a3b-4e21-9f6d-7c8e0a1b2c3d")

    /** One camera seen advertising. */
    data class Seen(val address: String, val name: String?, val rssi: Int)

    /** The runtime permissions a scan needs on this Android version. */
    fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    /** The cameras seen in [durationMs]; empty when Bluetooth is off or the scan failed. */
    suspend fun scan(context: Context, durationMs: Long): List<Seen> = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        val seen = ArrayList<Seen>()
        scan(context, durationMs, onSeen = { synchronized(seen) { seen += it } }) {
            if (cont.isActive) cont.resumeWith(Result.success(synchronized(seen) { seen.toList() }))
        }
    }

    /** Whether the app may connect to Bluetooth devices (asked at start on Android 12+). */
    fun allowed(context: Context): Boolean = permissions().all {
        context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** Scans [durationMs] for cameras, reporting each once; [onDone] when it stops (null on success). */
    @SuppressLint("MissingPermission")
    fun scan(context: Context, durationMs: Long, onSeen: (Seen) -> Unit, onDone: (String?) -> Unit) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            ?: return onDone("Bluetooth is off")
        val seen = HashSet<String>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!isCamera(result)) return
                val address = result.device.address
                if (seen.add(address)) {
                    val record = result.scanRecord
                    val name = record?.deviceName ?: rawName(record?.bytes)
                    EventLog.log("Bluetooth: camera $name ($address) at ${result.rssi} dBm")
                    if (record?.serviceUuids == null || record.deviceName == null) {
                        val raw = record?.bytes?.dropLastWhile { it.toInt() == 0 }
                            ?.joinToString("") { "%02x".format(it) }
                        EventLog.log("Bluetooth: Android could not parse all of its record: $raw")
                    }
                    onSeen(Seen(address, name, result.rssi))
                }
            }

            override fun onScanFailed(errorCode: Int) = onDone("scan failed ($errorCode)")
        }
        // No ScanFilter on the service: the SM-C200's stack sends a scan response that Android
        // cannot parse (our name without its AD header), and then it drops the whole record, the
        // service UUID in the advertising data too, so a filter never matches (issue #6)
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        EventLog.log("Bluetooth: looking for cameras")
        scanner.startScan(null, settings, callback)
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching { scanner.stopScan(callback) }
            EventLog.log("Bluetooth: scan over, ${seen.size} camera(s)")
            onDone(null)
        }, durationMs)
    }

    /** The service UUID as it appears on air: 16 bytes, little endian. */
    private val SERVICE_LE: ByteArray = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .putLong(SERVICE.leastSignificantBits).putLong(SERVICE.mostSignificantBits).array()

    private val NAME_PREFIX = "G360R-".toByteArray(Charsets.US_ASCII)
    private const val NAME_LENGTH = 12 // G360R- and 6 hex digits

    /** A camera: our service in the parsed record, our name, or the service's bytes in a record Android rejected. */
    internal fun isCamera(result: ScanResult): Boolean {
        val record = result.scanRecord ?: return false
        if (record.serviceUuids?.contains(ParcelUuid(SERVICE)) == true) return true
        if (record.deviceName?.startsWith("G360R") == true) return true
        return indexOf(record.bytes ?: return false, SERVICE_LE) >= 0
    }

    /** Our G360R-xxxxxx name from the raw record, where Android could not parse it; null if absent. */
    internal fun rawName(raw: ByteArray?): String? {
        raw ?: return null
        val at = indexOf(raw, NAME_PREFIX)
        if (at < 0 || at + NAME_LENGTH > raw.size) return null
        val name = String(raw, at, NAME_LENGTH, Charsets.US_ASCII)
        return name.takeIf { n -> n.substring(NAME_PREFIX.size).all { it.isLetterOrDigit() } }
    }

    internal fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
