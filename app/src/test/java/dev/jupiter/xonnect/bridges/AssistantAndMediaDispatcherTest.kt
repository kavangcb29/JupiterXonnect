package dev.jupiter.xonnect.bridges

import android.content.Intent
import android.speech.RecognizerIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantAndMediaDispatcherTest {

    @Test
    fun `primary Gemini launch spec uses hands-free Floaty action and EXTRA_SECURE when locked`() {
        val lockedSpecs = AssistantAndMediaDispatcher.buildLaunchSpecs(
            assistantPkg = null,
            isLocked = true,
        )
        assertTrue(lockedSpecs.isNotEmpty())
        assertEquals(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE, lockedSpecs[0].action)
        assertEquals(AssistantAndMediaDispatcher.GOOGLE_APP_PACKAGE, lockedSpecs[0].packageName)
        assertTrue(lockedSpecs[0].extraSecure == true)

        val unlockedSpecs = AssistantAndMediaDispatcher.buildLaunchSpecs(
            assistantPkg = "com.google.android.googlequicksearchbox",
            isLocked = false,
        )
        assertFalse(unlockedSpecs[0].extraSecure == true)
        assertEquals(Intent.ACTION_SEARCH_LONG_PRESS, unlockedSpecs[1].action)
        assertEquals(Intent.ACTION_VOICE_COMMAND, unlockedSpecs[2].action)
        assertEquals(Intent.ACTION_ASSIST, unlockedSpecs[3].action)
    }
}
