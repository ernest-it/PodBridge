package io.github.ernestit.podbridge.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.content.ComponentName
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import io.github.ernestit.podbridge.R
import io.github.ernestit.podbridge.aap.Aap
import io.github.ernestit.podbridge.aap.AapConnection
import io.github.ernestit.podbridge.aap.AapEvent
import io.github.ernestit.podbridge.aap.BatteryReading
import io.github.ernestit.podbridge.aap.ChargeState
import io.github.ernestit.podbridge.aap.ControlId
import io.github.ernestit.podbridge.aap.EarState
import io.github.ernestit.podbridge.ble.ProximityInfo
import io.github.ernestit.podbridge.ble.ProximityParser
import io.github.ernestit.podbridge.ble.ProximityScanner
import io.github.ernestit.podbridge.model.PodsRepo
import io.github.ernestit.podbridge.model.PodsState
import io.github.ernestit.podbridge.model.Prefs
import io.github.ernestit.podbridge.popup.BatteryPopup
import io.github.ernestit.podbridge.ui.MainActivity
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Stays running in the background: notices when AirPods connect, opens the control
 * channel, keeps the shared state up to date and acts on what the AirPods report.
 */
class PodsService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val sendQueue = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var audio: AudioManager
    private var scanner: ProximityScanner? = null
    private var popup: BatteryPopup? = null

    @Volatile private var target: BluetoothDevice? = null
    @Volatile private var connection: AapConnection? = null
    @Volatile private var session: Thread? = null

    private var pausedByUs = false
    private var volumeBeforeSpeaking: Int? = null
    private var lastConversationLevel = -1
    private var popupPending = false
    private var lastPopupAt = 0L
    private var lastLidOpen: Boolean? = null
    private var lastNotificationText: String? = null
    private var caseWasPresent = false
    private var lastBroadcastAt = 0L
    private var mediaWasPlaying = false
    private var lastResyncLogAt = 0L

    /**
     * AirPods keep their own copy of the volume. It can drift from the phone's when playback
     * stops and starts again, which sounds like a jump in loudness that the volume bar does
     * not show. Sending the phone's volume again whenever playback starts puts them back in step.
     */
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            val playing = configs.any {
                val usage = it.audioAttributes.usage
                usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME || usage == AudioAttributes.USAGE_UNKNOWN
            }
            if (playing && !mediaWasPlaying) scheduleVolumeResync("playback started")
            mediaWasPlaying = playing
        }
    }
    private var pendingResync: Runnable? = null
    private var nudgeRestore: Runnable? = null
    private val lastLogged = HashMap<String, String>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: BluetoothDevice? = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> if (device != null && isAirPods(device)) {
                    PodsRepo.log("AirPods connected: " + nameOf(device))
                    popupPending = true
                    main.postDelayed({ beginSession(device) }, 1500)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (device != null && device.address == target?.address) {
                    PodsRepo.log("AirPods disconnected")
                    endSession()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        audio = getSystemService(AudioManager::class.java)
        popup = BatteryPopup(this)

        createChannel()
        try {
            startForeground(NOTIFICATION_ID, buildNotification(PodsRepo.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            // Without the Bluetooth permission the system refuses this service type.
            PodsRepo.log("Could not start in the background: " + e.message)
            stopSelf()
            return
        }

        PodsRepo.sender = { packet -> enqueue(packet) }
        PodsRepo.onToggleSet = { id, on -> prefs.rememberSetting(id, on) }
        PodsRepo.showBatteryCard = { main.post { showPopup(force = true) } }
        PodsRepo.reconnect = { main.post { target?.let { d -> endSession(); beginSession(d) } ?: findConnectedAirPods() } }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(receiver, filter)
        audio.registerAudioPlaybackCallback(playbackCallback, main)

        if (has(Manifest.permission.BLUETOOTH_SCAN)) {
            scanner = ProximityScanner(this, { PodsRepo.log(it) }) { info -> main.post { onProximity(info) } }.also { it.start() }
        }
        findConnectedAirPods()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        PodsRepo.sender = null
        PodsRepo.onToggleSet = null
        PodsRepo.reconnect = null
        PodsRepo.showBatteryCard = null
        try {
            unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        try {
            audio.unregisterAudioPlaybackCallback(playbackCallback)
        } catch (_: Exception) {
        }
        pendingResync?.let { main.removeCallbacks(it) }
        nudgeRestore?.let { main.removeCallbacks(it); it.run() }
        scanner?.stop()
        endSession()
        popup?.dismiss()
        sendQueue.shutdownNow()
        super.onDestroy()
    }

    // ---- finding the AirPods ----

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun nameOf(device: BluetoothDevice): String = try {
        device.alias ?: device.name ?: device.address
    } catch (_: SecurityException) {
        device.address
    }

    @SuppressLint("MissingPermission")
    private fun isAirPods(device: BluetoothDevice): Boolean {
        return try {
            val uuids = device.uuids
            if (uuids != null && uuids.any { it == AapConnection.AAP_UUID }) return true
            val name = (device.name ?: "") + " " + (device.alias ?: "")
            name.contains("AirPods", ignoreCase = true)
        } catch (_: SecurityException) {
            false
        }
    }

    /** For when the service starts while the AirPods are already connected. */
    @SuppressLint("MissingPermission")
    private fun findConnectedAirPods() {
        if (!has(Manifest.permission.BLUETOOTH_CONNECT)) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        try {
            adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    val device = try {
                        proxy.connectedDevices.firstOrNull { isAirPods(it) }
                    } catch (_: SecurityException) {
                        null
                    }
                    adapter.closeProfileProxy(profile, proxy)
                    if (device != null) main.post { beginSession(device) }
                }

                override fun onServiceDisconnected(profile: Int) {}
            }, BluetoothProfile.A2DP)
        } catch (e: Exception) {
            PodsRepo.log("Could not look for connected AirPods: " + e.message)
        }
    }

    // ---- control channel ----

    private fun beginSession(device: BluetoothDevice) {
        if (session?.isAlive == true && target?.address == device.address) return
        target = device
        PodsRepo.update { it.copy(bluetoothConnected = true, deviceName = nameOf(device), controlError = null) }
        refreshNotification()
        session = thread(name = "aap-session") { runSession(device) }
    }

    private fun endSession() {
        target = null
        connection?.close()
        session?.interrupt()
        session = null
        pausedByUs = false
        caseWasPresent = false
        lastLogged.clear()
        restoreVolume()
        PodsRepo.update { PodsState() }
        refreshNotification()
    }

    private fun runSession(device: BluetoothDevice) {
        var failures = 0
        while (target?.address == device.address && failures < MAX_ATTEMPTS) {
            val c = AapConnection(device, getSystemService(BluetoothManager::class.java)?.adapter) { PodsRepo.log(it) }
            try {
                PodsRepo.log("Opening control channel… (" + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT + ")")
                c.open()
                connection = c
                failures = 0
                // Ear detection and Allow Off are never reported by the AirPods, so start from
                // what this app last set, or the factory default.
                PodsRepo.update {
                    it.copy(
                        controlConnected = true,
                        controlError = null,
                        earDetection = prefs.rememberedSetting(ControlId.EAR_DETECTION) ?: true,
                        allowOffMode = prefs.rememberedSetting(ControlId.ALLOW_OFF_MODE) ?: false,
                    )
                }
                PodsRepo.log("Control channel open")
                c.send(Aap.HANDSHAKE)
                Thread.sleep(150)
                c.send(Aap.SET_FEATURES)
                Thread.sleep(150)
                c.send(Aap.REQUEST_NOTIFICATIONS)
                c.readLoop { packet -> onPacket(packet) }
                PodsRepo.log("Control channel closed by the AirPods")
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                failures++
                val reason = e.message ?: e.javaClass.simpleName
                PodsRepo.log("Control channel failed (" + failures + "/" + MAX_ATTEMPTS + "): " + reason)
                PodsRepo.update { it.copy(controlError = reason) }
            } finally {
                c.close()
                if (connection === c) connection = null
                PodsRepo.update { it.copy(controlConnected = false) }
            }
            if (target?.address != device.address) return
            try {
                Thread.sleep(2000L * (failures + 1))
            } catch (_: InterruptedException) {
                return
            }
        }
        if (failures >= MAX_ATTEMPTS) {
            PodsRepo.log("Giving up on the control channel. Battery from the nearby broadcast still works.")
        }
    }

    private fun enqueue(packet: ByteArray): Boolean {
        val c = connection ?: return false
        sendQueue.execute {
            try {
                c.send(packet)
                PodsRepo.log("Sent " + Aap.hex(packet))
            } catch (e: Exception) {
                PodsRepo.log("Send failed: " + e.message)
            }
        }
        return true
    }

    private fun onPacket(packet: ByteArray) {
        val event = Aap.parse(packet) ?: return
        main.post { onEvent(event) }
    }

    private fun onEvent(event: AapEvent) {
        when (event) {
            is AapEvent.Battery -> {
                logOnce("Battery: left " + describe(event.left) + ", right " + describe(event.right) + ", case " + describe(event.case))
                // The case only reports while its lid is open with an AirPod inside, so the case
                // showing up means it was just opened.
                val caseAppeared = event.case != null && !caseWasPresent
                caseWasPresent = event.case != null
                PodsRepo.update {
                    it.copy(
                        left = event.left,
                        right = event.right,
                        // The case drops off the report when the lid closes; keep the last known level.
                        case = event.case ?: it.case,
                        batteryIsApproximate = false,
                    )
                }
                refreshNotification()
                if (popupPending || caseAppeared) {
                    popupPending = false
                    showPopup()
                } else if (popup?.isShowing == true) {
                    // Keep an open card current: the case level arrives a moment after the AirPods.
                    popup?.show(PodsRepo.state.value)
                }
            }
            is AapEvent.Ears -> onEars(event)
            is AapEvent.Control -> onControl(event)
            is AapEvent.ConversationLevel -> onConversationLevel(event.level)
            is AapEvent.DeviceInfo -> {
                val s = event.strings
                PodsRepo.log("Device info: " + s.take(6).joinToString(" | "))
                PodsRepo.update { it.copy(modelName = s.getOrNull(1) ?: it.modelName, firmware = s.getOrNull(4) ?: it.firmware) }
            }
            is AapEvent.Unknown -> {
                // The same few packets repeat all day; one line each is enough to study them.
                if (lastLogged.put("packet " + event.hex, "") == null) {
                    PodsRepo.log("Unhandled packet, opcode 0x" + String.format("%04X", event.opcode) + ", " + event.size + " bytes: " + event.hex)
                }
                // These arrive whenever sound stops or starts again, which is when the AirPods' volume drifts.
                if (event.opcode == 0x000E || event.opcode == 0x004C || event.opcode == 0x0055) scheduleVolumeResync("AirPods audio state changed")
            }
        }
    }

    private fun onControl(c: AapEvent.Control) {
        logOnce("AirPods report setting 0x" + String.format("%02X", c.id) + " = " + c.value + (if (c.value2 != 0) "," + c.value2 else ""))
        PodsRepo.applyControl(c.id, c.value)
        if (c.id == ControlId.LISTENING_MODE) {
            TileService.requestListeningState(this, ComponentName(this, NoiseTileService::class.java))
        }
    }

    // ---- ear detection: pause and resume ----

    private fun describe(r: BatteryReading?): String =
        if (r == null) "not present" else r.level.toString() + "%" + (if (r.charging) " charging" else "")

    private fun onEars(e: AapEvent.Ears) {
        logOnce("Ears: primary " + e.primary + ", secondary " + e.secondary)
        val before = PodsRepo.state.value.budsInEar
        PodsRepo.update { it.copy(primaryEar = e.primary, secondaryEar = e.secondary) }
        val after = PodsRepo.state.value.budsInEar
        if (before != after) scheduleVolumeResync("an AirPod was taken out or put in")
        if (!prefs.autoPause || before == after) return
        if (after < before && after < 2) {
            if (audio.isMusicActive) {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                pausedByUs = true
            }
        } else if (after == 2 && pausedByUs) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
            pausedByUs = false
        }
    }

    private fun mediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    // ---- conversation awareness: lower the volume while the wearer speaks ----

    private fun onConversationLevel(level: Int) {
        if (level != lastConversationLevel) {
            lastConversationLevel = level
            PodsRepo.log("Conversation awareness level " + level)
        }
        if (!prefs.lowerVolumeWhenSpeaking) return
        if (level == 1 || level == 2) {
            if (volumeBeforeSpeaking == null) {
                val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                val lowered = (current * 0.35f).toInt().coerceAtLeast(1)
                if (lowered < current) {
                    volumeBeforeSpeaking = current
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, lowered, 0)
                }
            }
        } else if (level == 3 || level >= 6) {
            restoreVolume()
        }
    }

    private fun restoreVolume() {
        val v = volumeBeforeSpeaking ?: return
        volumeBeforeSpeaking = null
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        } catch (_: Exception) {
        }
    }

    private fun scheduleVolumeResync(reason: String) {
        if (!prefs.keepVolumeInStep || target == null) return
        pendingResync?.let { main.removeCallbacks(it) }
        val run = Runnable { resyncVolume(reason) }
        pendingResync = run
        main.postDelayed(run, 250)
    }

    /** Sends the phone's current media volume to the AirPods again. The level itself does not change. */
    private fun resyncVolume(reason: String) {
        pendingResync = null
        if (target == null || volumeBeforeSpeaking != null) return
        try {
            val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (current <= 0 || nudgeRestore != null) return
            // Android does not pass a volume on to the AirPods when it equals the one it sent last,
            // so setting the same level again does nothing. Go one step down and straight back up:
            // two real changes, and the second one puts the AirPods on the phone's level.
            val stepDown = current - 1
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, stepDown, 0)
            val restore = Runnable {
                nudgeRestore = null
                try {
                    // Leave it alone if the volume was changed in the meantime.
                    if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == stepDown) {
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, current, 0)
                    }
                } catch (_: Exception) {
                }
            }
            nudgeRestore = restore
            main.postDelayed(restore, 150)
            val now = SystemClock.elapsedRealtime()
            if (now - lastResyncLogAt > 20_000) {
                lastResyncLogAt = now
                PodsRepo.log("Volume " + current + "/" + audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) + " sent again with a one-step nudge (" + reason + ")")
            }
        } catch (e: Exception) {
            PodsRepo.log("Could not re-send the volume: " + e.message)
        }
    }

    // ---- nearby broadcast: battery fallback and the lid ----

    private fun onProximity(info: ProximityInfo) {
        // Other people's AirPods broadcast too, and the address is random, so only
        // trust a broadcast that is clearly right next to the phone.
        if (info.rssi < NEAR_RSSI) return
        val state = PodsRepo.state.value
        // A closed case goes quiet, so the first broadcast after a silence with the lid up
        // also means the case was just opened.
        val now = SystemClock.elapsedRealtime()
        if (now - lastBroadcastAt > 20_000) lastLidOpen = null
        lastBroadcastAt = now
        // With the control channel open the AirPods' own battery levels are known, so a broadcast
        // that disagrees with them comes from someone else's AirPods.
        if (state.controlConnected && !agrees(info, state)) return
        val lidJustOpened = info.lidOpen == true && lastLidOpen != true
        lastLidOpen = info.lidOpen

        if (!state.controlConnected) {
            // Only use the broadcast for battery when it comes from a model whose layout is known;
            // other Apple and Beats products nearby use the same message with different fields.
            if (!ProximityParser.isKnownModel(info.model)) return
            PodsRepo.update {
                it.copy(
                    left = reading(info.left, info.leftCharging),
                    right = reading(info.right, info.rightCharging),
                    case = reading(info.case, info.caseCharging) ?: it.case,
                    batteryIsApproximate = true,
                    lidOpen = info.lidOpen,
                    modelName = it.modelName ?: info.modelName,
                )
            }
            refreshNotification()
        } else {
            PodsRepo.update { it.copy(lidOpen = info.lidOpen, case = it.case ?: reading(info.case, info.caseCharging)) }
        }
        if (lidJustOpened) {
            PodsRepo.log("Case lid opened (signal " + info.rssi + ")")
            showPopup()
        }
    }

    /** Broadcast levels are in steps of 10, so allow for rounding either way. */
    private fun agrees(info: ProximityInfo, state: PodsState): Boolean {
        fun differs(broadcast: Int?, known: BatteryReading?) =
            broadcast != null && known != null && kotlin.math.abs(broadcast - known.level) > 15
        return !differs(info.left, state.left) && !differs(info.right, state.right)
    }

    private fun reading(level: Int?, charging: Boolean): BatteryReading? =
        level?.let { BatteryReading(it, if (charging) ChargeState.CHARGING else ChargeState.DISCHARGING) }

    private fun showPopup(force: Boolean = false) {
        if (!prefs.popup && !force) {
            logOnce("Battery card: switched off in PodBridge")
            return
        }
        val state = PodsRepo.state.value
        if (!state.hasBattery && !force) {
            PodsRepo.log("Battery card: no battery level yet, so nothing to show")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPopupAt < 15_000) return
        if (popup?.show(state) == true) {
            lastPopupAt = now
            PodsRepo.log("Battery card shown")
        }
    }

    /** The AirPods repeat themselves a lot while sitting in the case; log a line only when it changes. */
    private fun logOnce(line: String) {
        val key = line.substringBefore(" = ").substringBefore(":")
        if (lastLogged[key] == line) return
        lastLogged[key] = line
        PodsRepo.log(line)
    }

    // ---- notification ----

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW)
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notificationText(state: PodsState): String = when {
        state.hasBattery -> state.batterySummary()
        state.bluetoothConnected -> getString(R.string.status_connected)
        else -> getString(R.string.status_waiting)
    }

    private fun buildNotification(state: PodsState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pods)
            .setContentTitle(state.deviceName ?: getString(R.string.app_name))
            .setContentText(notificationText(state))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun refreshNotification() {
        val state = PodsRepo.state.value
        val text = (state.deviceName ?: "") + "|" + notificationText(state)
        if (text == lastNotificationText) return
        lastNotificationText = text
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "status"
        private const val NOTIFICATION_ID = 1
        private const val MAX_ATTEMPTS = 4
        private const val NEAR_RSSI = -65

        @Volatile var running = false
            private set

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PodsService::class.java))
        }
    }
}
