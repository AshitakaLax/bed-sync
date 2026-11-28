package app.bedsync

import app.bedsync.protocol.BedNames
import app.bedsync.protocol.Codes
import app.bedsync.protocol.Framing
import app.bedsync.protocol.Frames
import app.bedsync.protocol.Motor
import app.bedsync.protocol.Position
import app.bedsync.protocol.Timing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private fun wilinke(code: Int) = Frames.hex(Frames.command(code, Framing.WILINKE))

    @Test
    fun framesMatchTheVendorApp() {
        // Frames as the SVEN & SON app builds them in Utils.sendData.
        assertEquals("6E 01 00 24 93", wilinke(Motor.HEAD.up))
        assertEquals("6E 01 00 25 94", wilinke(Motor.HEAD.down))
        assertEquals("6E 01 00 26 95", wilinke(Motor.FEET.up))
        assertEquals("6E 01 00 27 96", wilinke(Motor.FEET.down))
        assertEquals("6E 01 00 3F AE", wilinke(Motor.PILLOW.up))
        assertEquals("6E 01 00 40 AF", wilinke(Motor.PILLOW.down))
        assertEquals("6E 01 00 41 B0", wilinke(Motor.LUMBAR.up))
        assertEquals("6E 01 00 42 B1", wilinke(Motor.LUMBAR.down))
        assertEquals("6E 01 00 31 A0", wilinke(Position.FLAT.recall))
        assertEquals("6E 01 00 45 B4", wilinke(Position.ZERO_G.recall))
        assertEquals("6E 01 00 66 D5", wilinke(Position.ZERO_G.save!!))
        assertEquals("6E 01 00 46 B5", wilinke(Position.ANTI_SNORE.recall))
        assertEquals("6E 01 00 69 D8", wilinke(Position.ANTI_SNORE.save!!))
        assertEquals("6E 01 00 2E 9D", wilinke(Position.MEMORY.recall))
        assertEquals("6E 01 00 2B 9A", wilinke(Position.MEMORY.save!!))
        assertEquals("6E 01 00 3C AB", wilinke(Codes.LIGHT))
        assertEquals("6E 01 00 5F CE", wilinke(Codes.MASSAGE_TIMER_ALL_OFF))
        assertEquals("6E 01 00 6E DD", wilinke(Codes.STOP))
    }

    @Test
    fun exitLimitFrameMatchesTheVendorApp() {
        assertEquals("6E 02 01 00 71", Frames.hex(Frames.EXIT_LIMIT))
    }

    @Test
    fun nordicTakesTheBareCode() {
        assertEquals("24", Frames.hex(Frames.command(0x24, Framing.BARE)))
    }

    @Test
    fun repeatIntervalFollowsTheDeviceName() {
        assertEquals(150L, Timing.repeatIntervalMs("QRRM1A2B", Framing.WILINKE))
        assertEquals(110L, Timing.repeatIntervalMs("TWRM0001", Framing.WILINKE))
        assertEquals(110L, Timing.repeatIntervalMs("mlrm", Framing.BARE))
        assertEquals(170L, Timing.repeatIntervalMs("6BRM", Framing.BARE))
        assertEquals(150L, Timing.repeatIntervalMs("6BRM", Framing.WILINKE))
        assertEquals(150L, Timing.repeatIntervalMs(null, Framing.WILINKE))
    }

    @Test
    fun recognisesRichmatNames() {
        assertTrue(BedNames.looksLikeBed("QRRM12AB"))
        assertTrue(BedNames.looksLikeBed("ggrm"))
        assertTrue(BedNames.looksLikeBed("6BRM-01"))
        assertFalse(BedNames.looksLikeBed("Pixel Buds"))
        assertFalse(BedNames.looksLikeBed(null))
    }
}
