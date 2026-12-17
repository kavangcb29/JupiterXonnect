package dev.jupiter.xonnect.bridges

import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.state.NowPlayingTrack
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

    @Test
    fun `prefers live MediaController playback state when notification actions are icon-only or localized`() {
        val playing = MediaSessionTracker.extractFromNotificationFields(
            packageName = "com.google.android.apps.youtube.music",
            title = "Levitating",
            text = "Dua Lipa",
            subText = "Future Nostalgia",
            actionTitles = emptyList(),
            controllerIsPlaying = true,
        )
        assertNotNull(playing)
        assertTrue(playing!!.isPlaying)

        val paused = MediaSessionTracker.extractFromNotificationFields(
            packageName = "com.spotify.music",
            title = "Levitating",
            text = "Dua Lipa",
            subText = null,
            actionTitles = listOf("Pause"),
            controllerIsPlaying = false,
        )
        assertNotNull(paused)
        assertFalse(paused!!.isPlaying)
    }

    @Test
    fun `maps localized or Media3 notification action labels to transport commands cleanly`() {
        assertEquals(ClusterMediaCommand.PREVIOUS, MediaSessionTracker.mapActionTitleToCommand("Rewind to previous item"))
        assertEquals(ClusterMediaCommand.NEXT, MediaSessionTracker.mapActionTitleToCommand("Forward to next item"))
        assertEquals(ClusterMediaCommand.PLAY, MediaSessionTracker.mapActionTitleToCommand("Play"))
        assertEquals(ClusterMediaCommand.PAUSE, MediaSessionTracker.mapActionTitleToCommand("Pause"))

        val actions = mapOf(
            ClusterMediaCommand.PLAY to "play_intent",
            ClusterMediaCommand.PAUSE to "pause_intent",
            ClusterMediaCommand.NEXT to "next_intent",
        )
        assertEquals(
            "pause_intent",
            MediaSessionTracker.resolveNotificationActionIntent(ClusterMediaCommand.TOGGLE, actions, isCurrentlyPlaying = true),
        )
        assertEquals(
            "play_intent",
            MediaSessionTracker.resolveNotificationActionIntent(ClusterMediaCommand.TOGGLE, actions, isCurrentlyPlaying = false),
        )
        assertEquals(
            "next_intent",
            MediaSessionTracker.resolveNotificationActionIntent(ClusterMediaCommand.NEXT, actions, isCurrentlyPlaying = false),
        )
    }

    @Test
    fun `resolves human-friendly music app names instead of generic music suffix`() {
        assertEquals("Apple Music", NowPlayingTrack.resolveAppName("com.apple.android.music"))
        assertEquals("Spotify", NowPlayingTrack.resolveAppName("com.spotify.music"))
        assertEquals("YouTube Music", NowPlayingTrack.resolveAppName("com.google.android.apps.youtube.music"))
        assertEquals("Amazon Music", NowPlayingTrack.resolveAppName("com.amazon.mp3"))
    }
}
