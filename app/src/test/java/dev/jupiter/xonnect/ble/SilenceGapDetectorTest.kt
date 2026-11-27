package dev.jupiter.xonnect.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SilenceGapDetectorTest {

    @Test
    fun `detects double tap and long hold gestures after sustained 50Hz baseline`() {
        val d = SilenceGapDetector()
        // 16 frames at 20 ms spacing -> 15 intervals spanning 300 ms arms high-rate gesture detection
        var t = 1000L
        for (i in 0..15) {
            assertNull(d.onTelemetryFrame(t))
            t += 20L
        }

        // First short tap (300ms pause)
        t += 280L
        assertNull(d.onTelemetryFrame(t))
        // Second short tap 350ms later
        t += 350L
        assertEquals(SilenceGapDetector.Gesture.DOUBLE_TAP, d.onTelemetryFrame(t))

        // Long hold (800ms pause)
        t += 800L
        assertEquals(SilenceGapDetector.Gesture.LONG_HOLD, d.onTelemetryFrame(t))
        // After disarm, subsequent 1 Hz ticks remain inert
        t += 1000L
        assertNull(d.onTelemetryFrame(t))
    }

    @Test
    fun `ignores 1Hz Jupiter telemetry and short BLE bursts`() {
        val d = SilenceGapDetector()
        var t = 1_795_769_960_000L
        // Simulate real 1 Hz Jupiter 125 frames (~1000ms, 1240ms, 3000ms)
        val gaps = listOf(1001L, 999L, 1000L, 1240L, 1000L, 3000L, 1001L)
        assertNull(d.onTelemetryFrame(t))
        for (g in gaps) {
            t += g
            assertNull(d.onTelemetryFrame(t))
        }

        // Simulate 15 queued L2CAP packets flushing 2ms apart, followed by a 1000ms tick
        for (i in 1..15) {
            t += 2L
            assertNull(d.onTelemetryFrame(t))
        }
        t += 1000L
        assertNull(d.onTelemetryFrame(t))
    }
}
