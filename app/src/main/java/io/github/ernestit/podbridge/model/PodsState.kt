package io.github.ernestit.podbridge.model

import io.github.ernestit.podbridge.aap.Aap
import io.github.ernestit.podbridge.aap.BatteryReading
import io.github.ernestit.podbridge.aap.ControlId
import io.github.ernestit.podbridge.aap.EarState
import io.github.ernestit.podbridge.aap.NoiseMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything the app knows about the AirPods right now. Null means "not reported yet". */
data class PodsState(
    /** Paired AirPods are connected to the phone for audio. */
    val bluetoothConnected: Boolean = false,
    /** The control channel is open, so settings can be read and changed. */
    val controlConnected: Boolean = false,
    val controlError: String? = null,
    val deviceName: String? = null,
    val modelName: String? = null,
    val firmware: String? = null,
    val left: BatteryReading? = null,
    val right: BatteryReading? = null,
    val case: BatteryReading? = null,
    /** True when the battery numbers came from the nearby broadcast (10 percent steps). */
    val batteryIsApproximate: Boolean = false,
    val primaryEar: EarState = EarState.UNKNOWN,
    val secondaryEar: EarState = EarState.UNKNOWN,
    val lidOpen: Boolean? = null,
    val noiseMode: NoiseMode? = null,
    val conversationAwareness: Boolean? = null,
    val oneBudAnc: Boolean? = null,
    val earDetection: Boolean? = null,
    val allowOffMode: Boolean? = null,
    val personalizedVolume: Boolean? = null,
    val volumeSwipe: Boolean? = null,
    val adaptiveStrength: Int? = null,
) {
    val budsInEar: Int
        get() = (if (primaryEar == EarState.IN_EAR) 1 else 0) + (if (secondaryEar == EarState.IN_EAR) 1 else 0)

    val hasBattery: Boolean get() = left != null || right != null || case != null

    fun batterySummary(): String {
        val parts = ArrayList<String>()
        left?.let { parts.add("L " + it.level + "%" + if (it.charging) " ⚡" else "") }
        right?.let { parts.add("R " + it.level + "%" + if (it.charging) " ⚡" else "") }
        case?.let { parts.add("Case " + it.level + "%" + if (it.charging) " ⚡" else "") }
        return parts.joinToString("  ·  ")
    }
}

/** Shared between the background service and the screens. */
object PodsRepo {
    private val _state = MutableStateFlow(PodsState())
    val state: StateFlow<PodsState> = _state

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    /** Set by the service while it runs. Returns false when there is no control channel. */
    @Volatile var sender: ((ByteArray) -> Boolean)? = null

    /** Set by the service while it runs: told about each on/off setting the user changes. */
    @Volatile var onToggleSet: ((Int, Boolean) -> Unit)? = null

    /** Set by the service while it runs: drop the control channel and connect again. */
    @Volatile var reconnect: (() -> Unit)? = null
    @Volatile var showBatteryCard: (() -> Unit)? = null

    fun update(change: (PodsState) -> PodsState) = _state.update(change)

    fun send(packet: ByteArray): Boolean = sender?.invoke(packet) ?: false

    /**
     * Changes an on/off setting on the AirPods. The screen is updated straight away,
     * because the AirPods do not always confirm a change back to the device that made it.
     */
    fun setToggle(id: Int, on: Boolean) {
        if (send(Aap.setToggle(id, on))) {
            applyControl(id, if (on) 1 else 2)
            onToggleSet?.invoke(id, on)
        }
    }

    /** Records a setting value, whether reported by the AirPods or just sent to them. */
    fun applyControl(id: Int, value: Int) {
        when (id) {
            ControlId.LISTENING_MODE -> NoiseMode.from(value)?.let { mode -> update { it.copy(noiseMode = mode) } }
            ControlId.CONVERSATION_AWARENESS -> update { it.copy(conversationAwareness = Aap.toggleValue(value)) }
            ControlId.ONE_BUD_ANC -> update { it.copy(oneBudAnc = Aap.toggleValue(value)) }
            ControlId.EAR_DETECTION -> update { it.copy(earDetection = Aap.toggleValue(value)) }
            ControlId.ALLOW_OFF_MODE -> update { it.copy(allowOffMode = Aap.toggleValue(value)) }
            ControlId.PERSONALIZED_VOLUME -> update { it.copy(personalizedVolume = Aap.toggleValue(value)) }
            ControlId.VOLUME_SWIPE -> update { it.copy(volumeSwipe = Aap.toggleValue(value)) }
            ControlId.ADAPTIVE_STRENGTH -> update { it.copy(adaptiveStrength = value) }
        }
    }

    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(message: String) {
        val line = time.format(Date()) + "  " + message
        _log.update { (it + line).takeLast(200) }
    }
}
