package io.github.ernestit.podbridge.aap

/** Listening modes, with the byte the AirPods use for each. */
enum class NoiseMode(val id: Int, val label: String) {
    OFF(1, "Off"),
    ANC(2, "Noise Cancellation"),
    TRANSPARENCY(3, "Transparency"),
    ADAPTIVE(4, "Adaptive");

    companion object {
        fun from(id: Int): NoiseMode? = entries.firstOrNull { it.id == id }
    }
}

enum class EarState { IN_EAR, OUT, IN_CASE, UNKNOWN }

enum class ChargeState { UNKNOWN, CHARGING, DISCHARGING }

data class BatteryReading(val level: Int, val state: ChargeState) {
    val charging: Boolean get() = state == ChargeState.CHARGING
}

/** Something the AirPods told us. */
sealed interface AapEvent {
    /** A null reading means that part is not connected (for example, a bud left in the closed case). */
    data class Battery(val left: BatteryReading?, val right: BatteryReading?, val case: BatteryReading?) : AapEvent
    data class Ears(val primary: EarState, val secondary: EarState) : AapEvent
    data class Control(val id: Int, val value: Int, val value2: Int) : AapEvent
    data class ConversationLevel(val level: Int) : AapEvent
    data class DeviceInfo(val strings: List<String>) : AapEvent
    data class Unknown(val opcode: Int, val size: Int, val hex: String) : AapEvent
}

/** Identifiers for the "control command" packet (opcode 0x0009). */
object ControlId {
    const val EAR_DETECTION = 0x0A
    const val LISTENING_MODE = 0x0D
    const val ONE_BUD_ANC = 0x1B
    const val VOLUME_SWIPE = 0x25
    const val PERSONALIZED_VOLUME = 0x26
    const val CONVERSATION_AWARENESS = 0x28
    const val ADAPTIVE_STRENGTH = 0x2E
    const val ALLOW_OFF_MODE = 0x34
}

/**
 * Builders and parsers for the Apple Accessory Protocol packets this app uses.
 * Pure Kotlin so it can be unit tested off-device.
 */
object Aap {
    const val PSM = 0x1001

    private const val OP_BATTERY = 0x0004
    private const val OP_EARS = 0x0006
    private const val OP_CONTROL = 0x0009
    private const val OP_DEVICE_INFO = 0x001D
    private const val OP_CONVERSATION = 0x004B

    private const val PART_RIGHT = 0x02
    private const val PART_LEFT = 0x04
    private const val PART_CASE = 0x08

    private const val ON = 0x01
    private const val OFF = 0x02

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** Must be the first packet; the AirPods ignore everything until they get it. */
    val HANDSHAKE: ByteArray = bytes(0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00, 0, 0, 0, 0, 0, 0, 0, 0)

    /** Unlocks conversation awareness during playback and Adaptive mode. */
    val SET_FEATURES: ByteArray = bytes(0x04, 0x00, 0x04, 0x00, 0x4D, 0x00, 0xFF, 0, 0, 0, 0, 0, 0, 0)

    /** Asks for battery, ear detection, listening mode and other notifications. */
    val REQUEST_NOTIFICATIONS: ByteArray = bytes(0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0xFF, 0xFF, 0xFF, 0xFF)

    fun control(id: Int, value: Int, value2: Int = 0): ByteArray =
        bytes(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, id, value, value2, 0x00, 0x00)

    fun setNoiseMode(mode: NoiseMode) = control(ControlId.LISTENING_MODE, mode.id)

    /** Most on/off settings use 1 for on and 2 for off. */
    fun setToggle(id: Int, on: Boolean) = control(id, if (on) ON else OFF)

    fun setAdaptiveStrength(percent: Int) = control(ControlId.ADAPTIVE_STRENGTH, percent.coerceIn(0, 100))

    fun toggleValue(value: Int): Boolean? = when (value) {
        ON -> true
        OFF -> false
        else -> null
    }

    fun parse(p: ByteArray): AapEvent? {
        if (p.size < 6) return null
        if (u(p, 0) != 0x04 || u(p, 1) != 0x00 || u(p, 2) != 0x04 || u(p, 3) != 0x00) return null
        val opcode = u(p, 4) or (u(p, 5) shl 8)
        return when (opcode) {
            OP_BATTERY -> parseBattery(p)
            OP_EARS -> if (p.size >= 8) AapEvent.Ears(ear(u(p, 6)), ear(u(p, 7))) else null
            OP_CONTROL -> if (p.size >= 8) AapEvent.Control(u(p, 6), u(p, 7), if (p.size > 8) u(p, 8) else 0) else null
            OP_CONVERSATION -> if (p.size >= 10) AapEvent.ConversationLevel(u(p, 9)) else null
            OP_DEVICE_INFO -> AapEvent.DeviceInfo(readableStrings(p, 6))
            else -> AapEvent.Unknown(opcode, p.size, p.take(24).joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) })
        }
    }

    private fun parseBattery(p: ByteArray): AapEvent.Battery? {
        if (p.size < 7) return null
        val count = u(p, 6)
        var left: BatteryReading? = null
        var right: BatteryReading? = null
        var case: BatteryReading? = null
        for (i in 0 until count) {
            val o = 7 + i * 5
            if (o + 3 >= p.size) break
            val level = u(p, o + 2)
            val reading = when (u(p, o + 3)) {
                0x01 -> BatteryReading(level.coerceIn(0, 100), ChargeState.CHARGING)
                0x02 -> BatteryReading(level.coerceIn(0, 100), ChargeState.DISCHARGING)
                0x04 -> null
                else -> BatteryReading(level.coerceIn(0, 100), ChargeState.UNKNOWN)
            }
            when (u(p, o)) {
                PART_LEFT -> left = reading
                PART_RIGHT -> right = reading
                PART_CASE -> case = reading
            }
        }
        return AapEvent.Battery(left, right, case)
    }

    private fun ear(v: Int) = when (v) {
        0x00 -> EarState.IN_EAR
        0x01 -> EarState.OUT
        0x02 -> EarState.IN_CASE
        else -> EarState.UNKNOWN
    }

    /** The device information packet is a run of zero-terminated strings with a few binary bytes between them. */
    private fun readableStrings(p: ByteArray, from: Int): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (i in from until p.size) {
            val c = u(p, i)
            if (c in 0x20..0x7E) {
                sb.append(c.toChar())
            } else {
                if (sb.length >= 2) out.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.length >= 2) out.add(sb.toString())
        return out
    }

    private fun u(p: ByteArray, i: Int) = p[i].toInt() and 0xFF

    fun hex(p: ByteArray, max: Int = 32): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(p.size, max)) {
            if (i > 0) sb.append(' ')
            sb.append(String.format("%02X", p[i].toInt() and 0xFF))
        }
        if (p.size > max) sb.append(" …")
        return sb.toString()
    }
}
