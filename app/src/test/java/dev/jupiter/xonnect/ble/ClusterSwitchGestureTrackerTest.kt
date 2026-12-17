package dev.jupiter.xonnect.ble

import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterSwitchGestureTrackerTest {

    @Test
    fun `voice plus music mode preserves single press for voice and routes double triple hold to songs`() {
        val tracker = ClusterSwitchGestureTracker(multiTapWindowMs = 2_200L, holdThresholdMs = 1_800L)

        // Single press (1 Hz cadence: 4 at t=0, 0 at t=1000, release-anchored timeout at t=3200) -> SINGLE_PRESS -> Gemini
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 0L))
        assertTrue(tracker.hasPendingTaps())
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 1_000L))
        assertNull(tracker.pollTimeout(nowMs = 2_000L))
        val single = tracker.pollTimeout(nowMs = 3_200L)
        assertEquals(SwitchPressGesture.SINGLE_PRESS, single)
        assertFalse(tracker.hasPendingTaps())
        assertEquals(
            ScooterButtonOutcome.TriggerAssistant,
            ClusterSwitchGestureTracker.resolveOutcome(single!!, ScooterButtonMode.VOICE_PLUS_MUSIC, voiceAssistEnabled = true),
        )

        // Double press (4 at t=5000, 0 at t=6000, 4 at t=7000, 0 at t=8000, release-anchored timeout at t=10200) -> DOUBLE_PRESS -> Next
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 5_000L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 6_000L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 7_000L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 8_000L))
        val dbl = tracker.pollTimeout(nowMs = 10_200L)
        assertEquals(SwitchPressGesture.DOUBLE_PRESS, dbl)
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.NEXT),
            ClusterSwitchGestureTracker.resolveOutcome(dbl!!, ScooterButtonMode.VOICE_PLUS_MUSIC, voiceAssistEnabled = true),
        )

        // Triple press fires immediately on 3rd press -> Play/Pause
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 12_000L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 13_000L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 14_000L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 15_000L))
        val triple = tracker.onSwitchSample(4, ScooterButtonMode.VOICE_PLUS_MUSIC, nowMs = 16_000L)
        assertEquals(SwitchPressGesture.TRIPLE_PRESS, triple)
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE),
            ClusterSwitchGestureTracker.resolveOutcome(triple!!, ScooterButtonMode.VOICE_PLUS_MUSIC, voiceAssistEnabled = true),
        )
    }

    @Test
    fun `long hold detects sustained press across 1 Hz frames without counting release as tap`() {
        val tracker = ClusterSwitchGestureTracker(multiTapWindowMs = 2_200L, holdThresholdMs = 1_800L)

        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 1_000L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 2_000L))
        val hold = tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 3_000L)
        assertEquals(SwitchPressGesture.LONG_HOLD, hold)
        assertFalse(tracker.hasPendingTaps())
        // Releasing after hold finishes must not start a tap
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 4_000L))
        assertNull(tracker.pollTimeout(nowMs = 8_000L))

        assertEquals(
            ScooterButtonOutcome.TriggerAssistant,
            ClusterSwitchGestureTracker.resolveOutcome(hold!!, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE),
            ClusterSwitchGestureTracker.resolveOutcome(SwitchPressGesture.SINGLE_PRESS, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.PREVIOUS),
            ClusterSwitchGestureTracker.resolveOutcome(SwitchPressGesture.TRIPLE_PRESS, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )
    }

    @Test
    fun `1 Hz latched cluster switch press for 1s resolves to SINGLE_PRESS not LONG_HOLD in default production thresholds`() {
        val tracker = ClusterSwitchGestureTracker()
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 0L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 1_000L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 1_200L))
        // Release-anchored multi-tap gap waits after release so rider can land a 2nd press cleanly
        assertNull(tracker.pollTimeout(nowMs = 1_800L))
        val gesture = tracker.pollTimeout(nowMs = 1_200L + ClusterSwitchGestureTracker.DEFAULT_MULTI_TAP_WINDOW_MS)
        assertEquals(SwitchPressGesture.SINGLE_PRESS, gesture)
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.TOGGLE),
            ClusterSwitchGestureTracker.resolveOutcome(gesture!!, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )
    }

    @Test
    fun `single latched 4 sample never misfires as LONG_HOLD even before release arrives`() {
        val tracker = ClusterSwitchGestureTracker()
        assertEquals(ScooterButtonMode.MUSIC_PRIMARY, ScooterButtonMode.fromId(null))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 0L))
        // Only 1 sample observed -> even past holdThresholdMs, must wait for 2nd confirmation
        assertNull(tracker.pollTimeout(nowMs = ClusterSwitchGestureTracker.DEFAULT_HOLD_THRESHOLD_MS + 100L))
        // Once released at 1s and gap expires, cleanly resolves SINGLE_PRESS (Play/Pause)
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 1_000L))
        assertEquals(
            SwitchPressGesture.SINGLE_PRESS,
            tracker.pollTimeout(nowMs = 1_000L + ClusterSwitchGestureTracker.DEFAULT_MULTI_TAP_WINDOW_MS),
        )
    }

    @Test
    fun `voice only mode triggers immediately on press with zero wait`() {
        val tracker = ClusterSwitchGestureTracker()
        val immediate = tracker.onSwitchSample(4, ScooterButtonMode.VOICE_ONLY, nowMs = 100L)
        assertEquals(SwitchPressGesture.SINGLE_PRESS, immediate)
        assertFalse(tracker.hasPendingTaps())
    }

    @Test
    fun `default Songs Primary timing resolves 2x Next after release and Hold to Gemini cleanly`() {
        val tracker = ClusterSwitchGestureTracker()
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 0L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 300L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 600L))
        assertNull(tracker.onSwitchSample(0, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 900L))
        val dbl = tracker.pollTimeout(nowMs = 900L + ClusterSwitchGestureTracker.DEFAULT_MULTI_TAP_WINDOW_MS)
        assertEquals(SwitchPressGesture.DOUBLE_PRESS, dbl)
        assertEquals(
            ScooterButtonOutcome.MediaCommand(ClusterMediaCommand.NEXT),
            ClusterSwitchGestureTracker.resolveOutcome(dbl!!, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )

        // Sustained hold across frames >= DEFAULT_HOLD_THRESHOLD_MS -> Gemini
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 5_000L))
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 6_000L))
        val hold = tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 7_500L)
        assertEquals(SwitchPressGesture.LONG_HOLD, hold)
        assertEquals(
            ScooterButtonOutcome.TriggerAssistant,
            ClusterSwitchGestureTracker.resolveOutcome(hold!!, ScooterButtonMode.MUSIC_PRIMARY, voiceAssistEnabled = true),
        )
    }

    @Test
    fun `silent latched switch 4 recovers cleanly when pendingDeadlineMs expires without release frame`() {
        val tracker = ClusterSwitchGestureTracker()
        assertNull(tracker.onSwitchSample(4, ScooterButtonMode.MUSIC_PRIMARY, nowMs = 1_000L))
        // Before deadline while waiting on release/hold confirmation -> still pending
        assertNull(tracker.pollTimeout(nowMs = 2_000L))
        // Once holdThresholdMs + multiTapWindowMs elapses with no follow-up BLE frame, poll resolves SINGLE_PRESS
        val expiredAt = 1_000L + ClusterSwitchGestureTracker.DEFAULT_HOLD_THRESHOLD_MS + ClusterSwitchGestureTracker.DEFAULT_MULTI_TAP_WINDOW_MS
        assertEquals(SwitchPressGesture.SINGLE_PRESS, tracker.pollTimeout(nowMs = expiredAt))
        assertFalse(tracker.hasPendingTaps())
    }
}
