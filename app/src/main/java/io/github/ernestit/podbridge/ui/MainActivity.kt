package io.github.ernestit.podbridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ernestit.podbridge.model.Prefs
import io.github.ernestit.podbridge.service.PodsService

class MainActivity : ComponentActivity() {

    private val prefs by lazy { Prefs(this) }
    private var permissionsGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)

    private val permissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshPermissions() }

    private fun neededPermissions(): Array<String> {
        val list = ArrayList<String>()
        list.add(Manifest.permission.BLUETOOTH_CONNECT)
        list.add(Manifest.permission.BLUETOOTH_SCAN)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list.toTypedArray()
    }

    private fun refreshPermissions() {
        // Notifications are optional; the two Bluetooth permissions are not.
        permissionsGranted = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        overlayGranted = Settings.canDrawOverlays(this)
        if (permissionsGranted && !PodsService.running) {
            try {
                PodsService.start(this)
            } catch (_: Exception) {
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshPermissions()
        setContent {
            PodBridgeTheme {
                MainScreen(
                    prefs = prefs,
                    permissionsGranted = permissionsGranted,
                    overlayGranted = overlayGranted,
                    onRequestPermissions = { permissionRequest.launch(neededPermissions()) },
                    onRequestOverlay = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
                    },
                    onOpenBluetoothSettings = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }
}
