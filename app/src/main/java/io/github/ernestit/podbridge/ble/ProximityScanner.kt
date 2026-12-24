package io.github.ernestit.podbridge.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context

/** Listens for AirPods broadcasts. Needs the BLUETOOTH_SCAN permission. */
class ProximityScanner(
    private val context: Context,
    private val log: (String) -> Unit,
    private val onInfo: (ProximityInfo) -> Unit,
) {
    private var running = false
    private var lastRaw = ""
    private var lastRawAt = 0L
    private var seen = 0

    /** Records the raw broadcast when it changes, so a wrong reading can be diagnosed from the log. */
    private fun logRaw(data: ByteArray, rssi: Int) {
        if (rssi < -70) return
        val hex = data.take(11).joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }
        val now = System.currentTimeMillis()
        if (hex == lastRaw || now - lastRawAt < 3000) return
        lastRaw = hex
        lastRawAt = now
        log("Broadcast (signal " + rssi + "): " + hex)
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getManufacturerSpecificData(ProximityParser.APPLE_COMPANY_ID)
            val info = ProximityParser.parse(data, result.rssi) ?: return
            // The first one is always recorded: it proves that broadcasts reach this app at all.
            if (seen++ == 0) log("First AirPods broadcast received (signal " + result.rssi + ", " + info.modelName + ")")
            logRaw(data!!, result.rssi)
            onInfo(info)
        }

        override fun onScanFailed(errorCode: Int) {
            running = false
            log("Bluetooth LE scan failed, code " + errorCode)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            log("Bluetooth LE scanner unavailable (is Bluetooth off?)")
            return
        }
        val filter = ScanFilter.Builder()
            .setManufacturerData(
                ProximityParser.APPLE_COMPANY_ID,
                byteArrayOf(0x07, 0x19),
                byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
            )
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .setReportDelay(0)
            .build()
        try {
            scanner.startScan(listOf(filter), settings, callback)
            running = true
            log("Listening for the case being opened")
        } catch (e: SecurityException) {
            log("No permission to scan: " + e.message)
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!running) return
        running = false
        try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: Exception) {
        }
    }
}
