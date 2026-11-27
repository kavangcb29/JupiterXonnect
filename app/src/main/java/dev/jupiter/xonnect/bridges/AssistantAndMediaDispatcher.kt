package dev.jupiter.xonnect.bridges

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.protocol.ClusterSwitchAction
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Handles scooter cluster hardware events on Android:
 * - Voice Assist switch (`0x10` byte 12 == 4 or silence-gap gesture) -> Gemini hands-free overlay.
 * - Call Accept/Reject switch (`0x10` byte 12 == 1/2) -> Headset hook.
 * - Cluster media keys (`0x6B`) -> AudioManager media/volume events.
 */
class AssistantAndMediaDispatcher(private val context: Context) {

    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
    private val keyguardManager = context.applicationContext.getSystemService(KeyguardManager::class.java)

    fun handleMediaCommand(cmd: ClusterMediaCommand) {
        val am = audio ?: return
        RideStateStore.log("SYS", "Cluster media command: ${cmd.label}")
        when (cmd) {
            ClusterMediaCommand.PLAY -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY)
            ClusterMediaCommand.PAUSE -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE)
            ClusterMediaCommand.TOGGLE -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            ClusterMediaCommand.NEXT -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
            ClusterMediaCommand.PREVIOUS -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            ClusterMediaCommand.VOLUME_UP ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            ClusterMediaCommand.VOLUME_DOWN ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
    }

    fun handleSwitchAction(action: ClusterSwitchAction, triggerAssistantOnVoice: Boolean) {
        val am = audio ?: return
        when (action) {
            ClusterSwitchAction.CALL_ACCEPT, ClusterSwitchAction.CALL_REJECT -> {
                RideStateStore.log("SYS", "Cluster call switch: ${action.label}")
                sendMediaKey(am, KeyEvent.KEYCODE_HEADSETHOOK)
            }
            ClusterSwitchAction.CALL_REJECT_SMS -> {
                RideStateStore.log("SYS", "Cluster call reject+SMS (requires default dialer; sending hook)")
                sendMediaKey(am, KeyEvent.KEYCODE_HEADSETHOOK)
            }
            ClusterSwitchAction.VOICE_ASSIST -> {
                if (triggerAssistantOnVoice) {
                    triggerGoogleAssistant("Cluster Voice Assist Switch")
                }
            }
        }
    }

    fun triggerGoogleAssistant(source: String) {
        val isScreenOff = powerManager?.isInteractive == false
        val isLocked = keyguardManager?.isKeyguardLocked == true
        val canOverlay = Settings.canDrawOverlays(context)
        RideStateStore.log(
            "SYS",
            "Triggering Gemini overlay ($source, locked=$isLocked, screenOff=$isScreenOff, overlay=$canOverlay)",
        )
        RideStateStore.setLastGesture(source)

        if (isScreenOff) {
            wakeScreenBriefly()
        }

        val candidates = buildGeminiLaunchCandidates(isLocked)
        val primaryIntent = candidates.first()

        // Try direct launch (works from foreground Activity, or from background/lockscreen when "Appear on top" is granted).
        for (candidate in candidates) {
            val started = runCatching {
                if (candidate.resolveActivity(context.packageManager) != null || candidate.`package` != null) {
                    context.startActivity(candidate)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (started) {
                // If triggered with screen off without overlay exemption, also arm full-screen wake fallback.
                if (isScreenOff && !canOverlay) {
                    postFullScreenGeminiFallback(primaryIntent)
                }
                return
            }
        }

        if (isScreenOff) {
            postFullScreenGeminiFallback(primaryIntent)
        }

        val am = audio
        val keyOk = am != null && sendMediaKey(am, KeyEvent.KEYCODE_VOICE_ASSIST)
        if (!keyOk) {
            RideStateStore.log("SYS", "Gemini overlay blocked; enable 'Appear on Top' in Connect tab")
        }
    }

    internal fun buildGeminiLaunchCandidates(isLocked: Boolean): List<Intent> {
        val assistantPkg = resolveVoiceAssistantPackage() ?: GOOGLE_APP_PACKAGE
        return buildLaunchSpecs(assistantPkg, isLocked).map { spec ->
            Intent(spec.action).apply {
                if (!spec.packageName.isNullOrBlank()) setPackage(spec.packageName)
                addFlags(spec.flags)
                spec.extraSecure?.let { putExtra(RecognizerIntent.EXTRA_SECURE, it) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        runCatching {
            val pm = powerManager ?: return
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "JupiterXonnect:GeminiWake",
            )
            wl.setReferenceCounted(false)
            wl.acquire(3_500L)
        }
    }

    private fun postFullScreenGeminiFallback(targetIntent: Intent) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            GEMINI_WAKE_CHANNEL_ID,
            "Gemini Lockscreen Trigger",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)

        val pi = PendingIntent.getActivity(
            context,
            901,
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, GEMINI_WAKE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Gemini Voice Ready")
            .setContentText("Tap to speak with Gemini")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(GEMINI_WAKE_NOTIF_ID, notif) }
    }

    private fun resolveVoiceAssistantPackage(): String? {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
                ?: Settings.Secure.getString(context.contentResolver, "assistant")
        }.getOrNull()
        val configuredPkg = raw?.let { ComponentName.unflattenFromString(it)?.packageName }
        if (!configuredPkg.isNullOrBlank()) return configuredPkg

        val handsFree = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(GOOGLE_APP_PACKAGE)
        return if (handsFree.resolveActivity(context.packageManager) != null) GOOGLE_APP_PACKAGE else null
    }

    private fun sendMediaKey(am: AudioManager, keyCode: Int): Boolean = runCatching {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        true
    }.getOrElse {
        RideStateStore.log("SYS", "Media key $keyCode failed: ${it.message}")
        false
    }

    internal data class GeminiLaunchSpec(
        val action: String,
        val packageName: String?,
        val flags: Int,
        val extraSecure: Boolean? = null,
    )

    internal companion object {
        const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
        const val GEMINI_WAKE_CHANNEL_ID = "jupiter_gemini_trigger"
        const val GEMINI_WAKE_NOTIF_ID = 12502

        internal fun buildLaunchSpecs(assistantPkg: String?, isLocked: Boolean): List<GeminiLaunchSpec> {
            val resolved = assistantPkg ?: GOOGLE_APP_PACKAGE
            return listOf(
                GeminiLaunchSpec(
                    action = RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE,
                    packageName = GOOGLE_APP_PACKAGE,
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                    extraSecure = isLocked,
                ),
                GeminiLaunchSpec(
                    action = Intent.ACTION_SEARCH_LONG_PRESS,
                    packageName = resolved,
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ),
                GeminiLaunchSpec(
                    action = Intent.ACTION_VOICE_COMMAND,
                    packageName = resolved,
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK,
                ),
                GeminiLaunchSpec(
                    action = Intent.ACTION_ASSIST,
                    packageName = resolved,
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK,
                ),
            )
        }
    }
}
