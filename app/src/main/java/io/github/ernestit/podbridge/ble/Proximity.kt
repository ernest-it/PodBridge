package io.github.ernestit.podbridge.ble

/**
 * What AirPods broadcast over Bluetooth LE while the case is open or they are in use.
 * Levels are in steps of 10 percent; null means the AirPods did not report one.
 */
data class ProximityInfo(
    val model: Int,
    val left: Int?,
    val right: Int?,
    val case: Int?,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val caseCharging: Boolean,
    val leftInEar: Boolean,
    val rightInEar: Boolean,
    /** Null when no AirPod is in the case: the lid byte means nothing then. */
    val lidOpen: Boolean?,
    val rssi: Int,
) {
    val modelName: String get() = ProximityParser.modelName(model)
}

object ProximityParser {
    const val APPLE_COMPANY_ID = 0x004C
    private const val TYPE_PROXIMITY_PAIRING = 0x07
    private const val LENGTH = 0x19

    /** @param data Apple manufacturer data, without the two company id bytes. */
    fun parse(data: ByteArray?, rssi: Int): ProximityInfo? {
        if (data == null || data.size < 10) return null
        if (u(data, 0) != TYPE_PROXIMITY_PAIRING || u(data, 1) != LENGTH) return null

        val status = u(data, 5)
        // The broadcast is written from the point of view of whichever bud is primary.
        // When this bit is clear the left and right fields are swapped.
        val flipped = (status and 0x20) == 0

        val battery = u(data, 6)
        val high = battery shr 4
        val low = battery and 0x0F
        val left = if (flipped) high else low
        val right = if (flipped) low else high

        val chargeAndCase = u(data, 7)
        val charge = chargeAndCase shr 4
        val case = chargeAndCase and 0x0F

        val lid = u(data, 8)
        // The lid is only reported by an AirPod sitting in the case. AirPods that are being worn
        // send other values in this byte, which must not be read as "lid open".
        // 0x40: this AirPod is in the case, 0x10: one of them is, 0x04: both are.
        val inCase = (status and 0x54) != 0

        return ProximityInfo(
            model = (u(data, 3) shl 8) or u(data, 4),
            left = level(left),
            right = level(right),
            case = level(case),
            leftCharging = (charge and (if (flipped) 0x2 else 0x1)) != 0,
            rightCharging = (charge and (if (flipped) 0x1 else 0x2)) != 0,
            caseCharging = (charge and 0x4) != 0,
            leftInEar = (status and (if (flipped) 0x08 else 0x02)) != 0,
            rightInEar = (status and (if (flipped) 0x02 else 0x08)) != 0,
            lidOpen = if (inCase) (lid and 0x08) == 0 else null,
            rssi = rssi,
        )
    }

    /** Models whose broadcast layout this parser is known to read correctly. */
    fun isKnownModel(model: Int): Boolean = modelName(model) != "AirPods"

    private fun level(nibble: Int): Int? = if (nibble in 0..10) nibble * 10 else null

    fun modelName(model: Int): String = when (model) {
        0x0220 -> "AirPods (1st generation)"
        0x0F20 -> "AirPods (2nd generation)"
        0x1320 -> "AirPods (3rd generation)"
        0x1920 -> "AirPods 4"
        0x1B20 -> "AirPods 4 (ANC)"
        0x0A20 -> "AirPods Max"
        0x0E20 -> "AirPods Pro"
        0x1420 -> "AirPods Pro 2"
        0x2420 -> "AirPods Pro 2 (USB-C)"
        else -> "AirPods"
    }

    private fun u(p: ByteArray, i: Int) = p[i].toInt() and 0xFF
}
