package dev.jupiter.xonnect.voice

import android.content.Intent
import android.speech.RecognizerIntent
import dev.jupiter.xonnect.calls.CallPhase
import dev.jupiter.xonnect.protocol.ClusterSwitchAction
import dev.jupiter.xonnect.voice.HandlebarSwitchRouter.RouterDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceAndSwitchTests {

    @Test
    fun `buildLaunchSpecs respects lockscreen security and selectable VoiceAssistantTarget`() {
        val autoLocked = VoiceAssistantLauncher.buildLaunchSpecs(
            assistantPkg = null,
            isLocked = true,
            target = VoiceAssistantTarget.AUTO,
        )
        assertTrue(autoLocked.isNotEmpty())
        assertEquals(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE, autoLocked[0].action)
        assertTrue(autoLocked[0].extraSecure == true)

        val sysUnlocked = VoiceAssistantLauncher.buildLaunchSpecs(
            assistantPkg = "com.google.android.googlequicksearchbox",
            isLocked = false,
            target = VoiceAssistantTarget.SYSTEM_COMMAND,
        )
        assertEquals(Intent.ACTION_VOICE_COMMAND, sysUnlocked[0].action)
        assertEquals(Intent.ACTION_ASSIST, sysUnlocked[1].action)
        assertFalse(sysUnlocked.any { it.extraSecure == true })

        val geminiUnlocked = VoiceAssistantLauncher.buildLaunchSpecs(
            assistantPkg = "com.google.android.apps.bard",
            isLocked = false,
            target = VoiceAssistantTarget.GEMINI_APP,
        )
        assertEquals(Intent.ACTION_VOICE_COMMAND, geminiUnlocked[0].action)
        assertTrue(geminiUnlocked.any { it.packageName == VoiceAssistantLauncher.GEMINI_APP_PACKAGE })
    }

    @Test
    fun `HandlebarSwitchRouter routes switch codes cleanly across CallPhase and Voice Assist`() {
        assertEquals(
            RouterDecision.ACCEPT_CALL,
            HandlebarSwitchRouter.resolveDecision(
                action = ClusterSwitchAction.VOICE_ASSIST,
                callPhase = CallPhase.RINGING,
                handlebarCallControlEnabled = true,
                voiceAssistEnabled = true,
            ),
        )
        assertEquals(
            RouterDecision.REJECT_CALL,
            HandlebarSwitchRouter.resolveDecision(
                action = ClusterSwitchAction.VOICE_ASSIST,
                callPhase = CallPhase.ACTIVE,
                handlebarCallControlEnabled = true,
                voiceAssistEnabled = true,
            ),
        )
        assertEquals(
            RouterDecision.TRIGGER_ASSISTANT,
            HandlebarSwitchRouter.resolveDecision(
                action = ClusterSwitchAction.VOICE_ASSIST,
                callPhase = CallPhase.IDLE,
                handlebarCallControlEnabled = true,
                voiceAssistEnabled = true,
            ),
        )
        assertEquals(
            RouterDecision.NONE,
            HandlebarSwitchRouter.resolveDecision(
                action = ClusterSwitchAction.VOICE_ASSIST,
                callPhase = CallPhase.IDLE,
                handlebarCallControlEnabled = true,
                voiceAssistEnabled = false,
            ),
        )
        assertEquals(
            RouterDecision.REJECT_CALL_SMS,
            HandlebarSwitchRouter.resolveDecision(
                action = ClusterSwitchAction.CALL_REJECT_SMS,
                callPhase = CallPhase.RINGING,
                handlebarCallControlEnabled = true,
                voiceAssistEnabled = true,
            ),
        )
    }
}
