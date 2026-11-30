package dev.jupiter.xonnect.bridges

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Invisible translucent trampoline Activity that wakes the screen / shows above the lockscreen
 * so Gemini's hands-free overlay can launch cleanly from background FGS triggers on Android 14-17.
 */
class VoiceAssistTrampolineActivity : Activity() {

    private var dispatched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        launchGeminiNow()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatched = false
        launchGeminiNow()
    }

    private fun launchGeminiNow() {
        if (dispatched) return
        dispatched = true

        val isLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val candidates = AssistantAndMediaDispatcher.buildGeminiIntentsForContext(
            context = this,
            isLocked = isLocked,
        )
        var launched = false
        for (candidate in candidates) {
            val ok = runCatching {
                startActivity(candidate)
                true
            }.getOrDefault(false)
            if (ok) {
                launched = true
                RideStateStore.log("SYS", "Gemini overlay launched via wake bridge (${candidate.action})")
                break
            }
        }
        if (!launched) {
            RideStateStore.log("SYS", "Gemini wake bridge found no matching assistant Activity")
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
