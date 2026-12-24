package io.github.ernestit.podbridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ernestit.podbridge.BuildConfig
import io.github.ernestit.podbridge.aap.Aap
import io.github.ernestit.podbridge.aap.BatteryReading
import io.github.ernestit.podbridge.aap.ControlId
import io.github.ernestit.podbridge.aap.NoiseMode
import io.github.ernestit.podbridge.model.PodsRepo
import io.github.ernestit.podbridge.model.PodsState
import io.github.ernestit.podbridge.model.Prefs

@Composable
fun MainScreen(
    prefs: Prefs,
    permissionsGranted: Boolean,
    overlayGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
) {
    val state by PodsRepo.state.collectAsStateWithLifecycle()
    val log by PodsRepo.log.collectAsStateWithLifecycle()

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(state)

            if (!permissionsGranted) {
                Section("Bluetooth permission needed") {
                    Text("PodBridge needs the Nearby devices permission to find and talk to your AirPods.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRequestPermissions) { Text("Allow") }
                }
                return@Column
            }

            if (prefs.popup && !overlayGranted) {
                Section("Battery card needs a permission") {
                    Text("To show the battery card when you open the case, allow PodBridge to display over other apps.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRequestOverlay) { Text("Allow") }
                }
            }

            BatterySection(state)
            NoiseSection(state)
            AirPodsSettingsSection(state)
            PhoneSettingsSection(prefs, overlayGranted, onRequestOverlay)
            SpatialSection(onOpenBluetoothSettings)
            DiagnosticsSection(state, log)
        }
    }
}

@Composable
private fun Header(state: PodsState) {
    Column(modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
        Text(
            text = state.deviceName ?: "PodBridge",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        val status = when {
            state.controlConnected -> listOfNotNull(state.modelName, "Connected").joinToString(" · ")
            state.bluetoothConnected -> "Connected for audio. The control channel is not open, so settings are unavailable."
            state.hasBattery -> "Nearby, not connected"
            else -> "Waiting for AirPods"
        }
        Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun BatterySection(state: PodsState) {
    Section("Battery") {
        Row(modifier = Modifier.fillMaxWidth()) {
            BatteryColumn("Left", state.left, Modifier.weight(1f))
            BatteryColumn("Right", state.right, Modifier.weight(1f))
            BatteryColumn("Case", state.case, Modifier.weight(1f))
        }
        if (state.hasBattery && state.batteryIsApproximate) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Rounded to the nearest 10%.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.controlConnected) {
            Spacer(Modifier.height(8.dp))
            val ears = when (state.budsInEar) {
                2 -> "Both AirPods in your ears"
                1 -> "One AirPod in your ear"
                else -> "Not in your ears"
            }
            Text(ears, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BatteryColumn(label: String, reading: BatteryReading?, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = if (reading == null) "–" else reading.level.toString() + "%",
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = if (reading?.charging == true) "⚡ Charging" else " ",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NoiseSection(state: PodsState) {
    Section("Noise control") {
        val enabled = state.controlConnected
        val modes = buildList {
            if (state.allowOffMode == true || state.noiseMode == NoiseMode.OFF) add(NoiseMode.OFF)
            add(NoiseMode.TRANSPARENCY)
            add(NoiseMode.ADAPTIVE)
            add(NoiseMode.ANC)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (mode in modes) {
                val label = if (mode == NoiseMode.ANC) "Noise Cancellation" else mode.label
                if (state.noiseMode == mode) {
                    Button(onClick = {}, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
                } else {
                    FilledTonalButton(
                        onClick = { PodsRepo.send(Aap.setNoiseMode(mode)) },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(label) }
                }
            }
        }
        if (state.noiseMode == NoiseMode.ADAPTIVE) {
            Spacer(Modifier.height(12.dp))
            Text("Adaptive: how much noise to let in", style = MaterialTheme.typography.bodyMedium)
            var slider by remember(state.adaptiveStrength) { mutableFloatStateOf((state.adaptiveStrength ?: 50).toFloat()) }
            Slider(
                value = slider,
                onValueChange = { slider = it },
                onValueChangeFinished = { PodsRepo.send(Aap.setAdaptiveStrength(slider.toInt())) },
                valueRange = 0f..100f,
                enabled = enabled,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("More noise", style = MaterialTheme.typography.labelSmall)
                Text("Less noise", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (!enabled) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (state.bluetoothConnected) "Not available: the control channel to your AirPods is not open. See Connection details below."
                else "Connect your AirPods to change this.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AirPodsSettingsSection(state: PodsState) {
    Section("AirPods settings") {
        val enabled = state.controlConnected
        ToggleRow(
            "Conversation Awareness",
            "Lowers media and lets voices through when you start speaking.",
            state.conversationAwareness, enabled,
        ) { PodsRepo.setToggle(ControlId.CONVERSATION_AWARENESS, it) }
        ToggleRow(
            "Noise Cancellation with one AirPod",
            "Keeps noise cancellation on when only one AirPod is in your ear.",
            state.oneBudAnc, enabled,
        ) { PodsRepo.setToggle(ControlId.ONE_BUD_ANC, it) }
        ToggleRow(
            "Automatic ear detection",
            "Lets the AirPods tell the phone when they are in your ears.",
            state.earDetection, enabled,
        ) { PodsRepo.setToggle(ControlId.EAR_DETECTION, it) }
        ToggleRow(
            "Personalized Volume",
            "Adjusts media volume to your surroundings.",
            state.personalizedVolume, enabled,
        ) { PodsRepo.setToggle(ControlId.PERSONALIZED_VOLUME, it) }
        ToggleRow(
            "Volume swipe",
            "Swipe the stem to change the volume.",
            state.volumeSwipe, enabled,
        ) { PodsRepo.setToggle(ControlId.VOLUME_SWIPE, it) }
        ToggleRow(
            "Allow Off listening mode",
            "Adds Off to the noise control choices.",
            state.allowOffMode, enabled,
        ) { PodsRepo.setToggle(ControlId.ALLOW_OFF_MODE, it) }
    }
}

@Composable
private fun PhoneSettingsSection(prefs: Prefs, overlayGranted: Boolean, onRequestOverlay: () -> Unit) {
    Section("On this phone") {
        var autoPause by remember { mutableStateOf(prefs.autoPause) }
        var popup by remember { mutableStateOf(prefs.popup) }
        var lower by remember { mutableStateOf(prefs.lowerVolumeWhenSpeaking) }
        var inStep by remember { mutableStateOf(prefs.keepVolumeInStep) }

        ToggleRow("Pause when an AirPod is removed", "Resumes when you put it back in.", autoPause, true) {
            autoPause = it
            prefs.autoPause = it
        }
        ToggleRow("Lower volume when you speak", "Used with Conversation Awareness.", lower, true) {
            lower = it
            prefs.lowerVolumeWhenSpeaking = it
        }
        ToggleRow("Keep volume in step", "Sends the phone's volume to the AirPods again when playback starts, to stop sudden loudness jumps.", inStep, true) {
            inStep = it
            prefs.keepVolumeInStep = it
        }
        ToggleRow("Battery card", "Shows left, right and case battery when the AirPods connect or the case opens.", popup, true) {
            popup = it
            prefs.popup = it
        }
        if (popup && !overlayGranted) {
            Text(
                "The battery card needs permission to display over other apps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onRequestOverlay) { Text("Allow display over other apps") }
        } else if (popup) {
            TextButton(onClick = { PodsRepo.showBatteryCard?.invoke() }) { Text("Show the battery card now") }
        }
    }
}

@Composable
private fun SpatialSection(onOpenBluetoothSettings: () -> Unit) {
    val context = LocalContext.current
    val status = remember { spatialStatus(context) }
    Section("Spatial audio") {
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Spatial audio is done by the phone, not the AirPods. If your phone supports it for these headphones, the switch is in the Bluetooth device settings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onOpenBluetoothSettings) { Text("Open Bluetooth settings") }
    }
}

private fun spatialStatus(context: Context): String {
    if (Build.VERSION.SDK_INT < 32) return "This Android version has no spatial audio support."
    return try {
        val spatializer = context.getSystemService(AudioManager::class.java).spatializer
        when {
            spatializer.immersiveAudioLevel == android.media.Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE ->
                "This phone does not offer spatial audio."
            !spatializer.isAvailable -> "This phone has spatial audio, but not for the current audio output."
            spatializer.isEnabled -> "Spatial audio is on for the current audio output."
            else -> "Spatial audio is available for the current audio output, and off."
        }
    } catch (_: Exception) {
        "Could not read the phone's spatial audio status."
    }
}

@Composable
private fun DiagnosticsSection(state: PodsState, log: List<String>) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Section("Connection details") {
        val line = when {
            state.controlConnected -> "Control channel: open" + (state.firmware?.let { " · firmware " + it } ?: "")
            state.controlError != null -> "Control channel failed: " + state.controlError
            else -> "Control channel: not connected"
        }
        Text(line, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { PodsRepo.reconnect?.invoke() }) { Text("Reconnect") }
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide log" else "Show log") }
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("PodBridge log", deviceSummary() + "\n" + log.joinToString("\n")))
            }) { Text("Copy log") }
        }
        if (expanded) {
            Text(
                text = if (log.isEmpty()) "Nothing logged yet." else log.takeLast(60).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

private fun deviceSummary(): String =
    "PodBridge " + BuildConfig.VERSION_NAME + " · " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"

@Composable
private fun ToggleRow(title: String, description: String, checked: Boolean?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
        }
        Switch(checked = checked == true, onCheckedChange = onChange, enabled = enabled)
    }
}
