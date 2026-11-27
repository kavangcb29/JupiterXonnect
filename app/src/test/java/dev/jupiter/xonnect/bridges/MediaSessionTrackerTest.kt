package dev.jupiter.xonnect.bridges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionTrackerTest {

    @Test
    fun `extracts Apple Music Media3 paused notification with Play action`() {
        val track = MediaSessionTracker.extractFromNotificationFields(
            packageName = "com.apple.android.music",
            title = "Starboy",
            text = "The Weeknd — Starboy",
            subText = "Starboy",
            actionTitles = listOf("Rewind to previous item", "Play", "Forward to next item"),
        )
        assertNotNull(track)
        assertEquals("Starboy", track!!.title)
        assertEquals("The Weeknd — Starboy", track.artist)
        assertEquals("com.apple.android.music", track.sourcePackage)
        assertFalse(track.isPlaying)
    }

    @Test
    fun `detects playing state when Pause action is present`() {
        val track = MediaSessionTracker.extractFromNotificationFields(
            packageName = "com.apple.android.music",
            title = "Blinding Lights",
            text = "The Weeknd",
            subText = null,
            actionTitles = listOf("Previous", "Pause", "Next"),
        )
        assertNotNull(track)
        assertTrue(track!!.isPlaying)
    }

    @Test
    fun `ignores empty notification metadata`() {
        assertNull(
            MediaSessionTracker.extractFromNotificationFields(
                packageName = "com.apple.android.music",
                title = "  ",
                text = null,
                subText = null,
                actionTitles = listOf("Play"),
            )
        )
    }
}
