package dev.jupiter.xonnect.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SilenceGapDetectorTest {

    @Test
    fun `detects double tap and long hold gestures from telemetry gaps`() {
        val d = SilenceGapDetector()
        assertNull(d.onTelemetryFrame(1000L))
        assertNull(d.onTelemetryFrame(1020L))

        // First short tap (300ms pause)
        assertNull(d.onTelemetryFrame(1320L))
        // Second short tap 350ms later
        assertEquals(SilenceGapDetector.Gesture.DOUBLE_TAP, d.onTelemetryFrame(1670L))

        // Long hold (800ms pause)
        assertEquals(SilenceGapDetector.Gesture.LONG_HOLD, d.onTelemetryFrame(2470L))
    }
}
