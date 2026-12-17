package dev.jupiter.xonnect.voice

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Translucent trampoline Activity that wakes the screen / shows above lockscreen
 * so Voice Assistant / Gemini launches reliably from handlebar triggers.
 */
class VoiceAssistTrampolineActivity : Activity() {

    private var dispatched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        launchAssistantNow()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatched = false
        launchAssistantNow()
    }

    private fun launchAssistantNow() {
        if (dispatched) return
        dispatched = true

        val isLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val target = VoiceAssistantTarget.fromId(
            intent?.getStringExtra(VoiceAssistantLauncher.EXTRA_TARGET_ID)
                ?: RideStateStore.state.value.settings.voiceAssistantTarget.id,
        )
        val candidates = VoiceAssistantLauncher.buildAssistantIntentsForContext(
            context = this,
            isLocked = isLocked,
            target = target,
        )
        var launched = false
        for (candidate in candidates) {
            if (candidate.component == null && candidate.resolveActivity(packageManager) == null) continue
            val ok = runCatching {
                startActivity(candidate)
                true
            }.getOrDefault(false)
            if (ok) {
                launched = true
                RideStateStore.log("SYS", "Voice Assist opened via wake bridge (${candidate.action ?: candidate.`package`})")
                break
            }
        }
        if (!launched) {
            RideStateStore.log("SYS", "Voice Assist wake bridge found no matching assistant Activity")
        }
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
