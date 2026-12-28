package io.github.ernestit.podbridge

import io.github.ernestit.podbridge.aap.Aap
import io.github.ernestit.podbridge.aap.AapEvent
import io.github.ernestit.podbridge.aap.ChargeState
import io.github.ernestit.podbridge.aap.ControlId
import io.github.ernestit.podbridge.aap.EarState
import io.github.ernestit.podbridge.aap.NoiseMode
import io.github.ernestit.podbridge.ble.ProximityParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private fun bytes(hex: String): ByteArray =
        hex.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun batteryReport() {
        val e = Aap.parse(bytes("04 00 04 00 04 00 03 02 01 64 02 01 04 01 63 01 01 08 01 11 02 01")) as AapEvent.Battery
        assertEquals(100, e.right!!.level)
        assertEquals(ChargeState.DISCHARGING, e.right!!.state)
        assertEquals(99, e.left!!.level)
        assertEquals(ChargeState.CHARGING, e.left!!.state)
        assertEquals(17, e.case!!.level)
    }

    @Test
    fun disconnectedPartHasNoReading() {
        val e = Aap.parse(bytes("04 00 04 00 04 00 02 02 01 50 02 01 08 01 00 04 01")) as AapEvent.Battery
        assertEquals(80, e.right!!.level)
        assertNull(e.case)
        assertNull(e.left)
    }

    @Test
    fun truncatedBatteryReportDoesNotCrash() {
        assertNotNull(Aap.parse(bytes("04 00 04 00 04 00 03 02 01")))
    }

    @Test
    fun earDetection() {
        val e = Aap.parse(bytes("04 00 04 00 06 00 00 02")) as AapEvent.Ears
        assertEquals(EarState.IN_EAR, e.primary)
        assertEquals(EarState.IN_CASE, e.secondary)
    }

    @Test
    fun noiseModeRoundTrip() {
        val packet = Aap.setNoiseMode(NoiseMode.TRANSPARENCY)
        assertArrayEquals(bytes("04 00 04 00 09 00 0D 03 00 00 00"), packet)
        val e = Aap.parse(packet) as AapEvent.Control
        assertEquals(ControlId.LISTENING_MODE, e.id)
        assertEquals(NoiseMode.TRANSPARENCY, NoiseMode.from(e.value))
    }

    @Test
    fun oneBudAncToggle() {
        assertArrayEquals(bytes("04 00 04 00 09 00 1B 01 00 00 00"), Aap.setToggle(ControlId.ONE_BUD_ANC, true))
        assertArrayEquals(bytes("04 00 04 00 09 00 1B 02 00 00 00"), Aap.setToggle(ControlId.ONE_BUD_ANC, false))
    }

    @Test
    fun conversationLevel() {
        val e = Aap.parse(bytes("04 00 04 00 4B 00 02 00 01 02")) as AapEvent.ConversationLevel
        assertEquals(2, e.level)
    }

    @Test
    fun junkIsIgnored() {
        assertNull(Aap.parse(bytes("01 02 03")))
        assertNull(Aap.parse(bytes("00 00 04 00 01 00 02 00")))
    }

    @Test
    fun proximityNotFlipped() {
        // status 0x32: not flipped, one AirPod in the case (0x10), left in ear (0x02).
        // battery 0x98: right 90, left 80. charge 0x57: case and left charging, case 70. lid 0x30: open.
        val info = ProximityParser.parse(bytes("07 19 01 14 20 32 98 57 30 00 00"), -40)!!
        assertEquals(0x1420, info.model)
        assertEquals(80, info.left)
        assertEquals(90, info.right)
        assertEquals(70, info.case)
        assertTrue(info.leftCharging)
        assertFalse(info.rightCharging)
        assertTrue(info.caseCharging)
        assertTrue(info.leftInEar)
        assertFalse(info.rightInEar)
        assertEquals(true, info.lidOpen)
    }

    @Test
    fun proximityFlippedSwapsSides() {
        // status 0x12: flipped, so bit 0x02 is the right bud; one AirPod in the case. battery 0x98: left 90, right 80.
        val info = ProximityParser.parse(bytes("07 19 01 14 20 12 98 1F 38 00 00"), -40)!!
        assertEquals(90, info.left)
        assertEquals(80, info.right)
        assertNull(info.case)
        assertTrue(info.rightCharging)
        assertFalse(info.leftCharging)
        assertTrue(info.rightInEar)
        assertFalse(info.leftInEar)
        assertEquals(false, info.lidOpen)
    }

    @Test
    fun lidIsUnknownWhileBothAirPodsAreWorn() {
        // status 0x2B: both in ear, none in the case. The lid byte must not be read as "open".
        val info = ProximityParser.parse(bytes("07 19 01 14 20 2B 98 0F 00 00 00"), -40)!!
        assertNull(info.lidOpen)
    }

    @Test
    fun otherAppleBroadcastsAreIgnored() {
        assertNull(ProximityParser.parse(bytes("10 05 01 14 20 2B 98 57 30 00 00"), -40))
        assertNull(ProximityParser.parse(null, -40))
    }
}
