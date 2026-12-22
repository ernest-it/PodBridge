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

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getManufacturerSpecificData(ProximityParser.APPLE_COMPANY_ID)
            val info = ProximityParser.parse(data, result.rssi) ?: return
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
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0)
            .build()
        try {
            scanner.startScan(listOf(filter), settings, callback)
            running = true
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
