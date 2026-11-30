package dev.jupiter.xonnect.bridges

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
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
class AssistantAndMediaDispatcher(
    private val context: Context,
    private val callAndSmsManager: CallAndSmsManager? = null,
) {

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
        val settings = RideStateStore.state.value.settings
        val callPhase = RideStateStore.state.value.incomingCall.phase
        val decision = resolveCallOrAssistAction(
            action = action,
            callPhase = callPhase,
            handlebarCallControlEnabled = settings.handlebarCallControlEnabled && callAndSmsManager != null,
            triggerAssistantOnVoice = triggerAssistantOnVoice,
        )
        executeDecision(
            decision = decision,
            logPrefix = if (action == ClusterSwitchAction.VOICE_ASSIST) {
                "Cluster Voice Assist switch"
            } else {
                "Cluster call switch: ${action.label}"
            },
            assistSource = "Cluster Voice Assist Switch",
        )
    }

    /**
     * Routes silence-gap Voice Assist gestures (`DOUBLE_TAP` / `LONG_HOLD`) through the same
     * call-aware rule: Pick Up while ringing, Cut while in an active call, or launch Gemini when idle.
     */
    fun handleVoiceAssistOrCallGesture(source: String, triggerAssistantOnVoice: Boolean) {
        val settings = RideStateStore.state.value.settings
        val callPhase = RideStateStore.state.value.incomingCall.phase
        val decision = resolveCallOrAssistAction(
            action = ClusterSwitchAction.VOICE_ASSIST,
            callPhase = callPhase,
            handlebarCallControlEnabled = settings.handlebarCallControlEnabled && callAndSmsManager != null,
            triggerAssistantOnVoice = triggerAssistantOnVoice,
        )
        executeDecision(
            decision = decision,
            logPrefix = "Voice Assist gesture ($source)",
            assistSource = source,
        )
    }

    private fun executeDecision(
        decision: CallRouterDecision,
        logPrefix: String,
        assistSource: String,
    ) {
        val am = audio
        when (decision) {
            CallRouterDecision.ACCEPT_CALL -> {
                RideStateStore.log("SYS", "$logPrefix -> Pick Up call")
                if (callAndSmsManager?.acceptCall() == true) return
                am?.let { sendMediaKey(it, KeyEvent.KEYCODE_HEADSETHOOK) }
            }
            CallRouterDecision.REJECT_CALL -> {
                RideStateStore.log("SYS", "$logPrefix -> Cut / Reject call")
                if (callAndSmsManager?.rejectCall(sendAutoSms = false) == true) return
                am?.let { sendMediaKey(it, KeyEvent.KEYCODE_HEADSETHOOK) }
            }
            CallRouterDecision.REJECT_CALL_SMS -> {
                RideStateStore.log("SYS", "$logPrefix -> Reject + Auto-SMS")
                if (callAndSmsManager != null) {
                    callAndSmsManager.rejectCall(sendAutoSms = true)
                    return
                }
                am?.let { sendMediaKey(it, KeyEvent.KEYCODE_HEADSETHOOK) }
            }
            CallRouterDecision.HEADSET_HOOK -> {
                RideStateStore.log("SYS", "$logPrefix -> Headset hook fallback")
                am?.let { sendMediaKey(it, KeyEvent.KEYCODE_HEADSETHOOK) }
            }
            CallRouterDecision.TRIGGER_ASSISTANT -> triggerGoogleAssistant(assistSource)
            CallRouterDecision.NONE -> Unit
        }
    }

    fun triggerGoogleAssistant(source: String) {
        val isScreenOff = powerManager?.isInteractive == false
        val isLocked = keyguardManager?.isKeyguardLocked == true
        val canOverlay = Settings.canDrawOverlays(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm?.canUseFullScreenIntent() ?: true
        } else {
            true
        }
        RideStateStore.log(
            "SYS",
            "Triggering Gemini overlay ($source, locked=$isLocked, screenOff=$isScreenOff, overlay=$canOverlay, fsi=$canFullScreen)",
        )
        RideStateStore.setLastGesture(source)

        if (isScreenOff) {
            wakeScreenBriefly()
        }

        val balOptions = buildBackgroundActivityOptions()
        val directIntents = buildGeminiLaunchCandidates(isLocked)
        val trampolineIntent = Intent(context, VoiceAssistTrampolineActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }

        // Launch ONE clean path without double-firing into FloatyActivity (which can toggle it closed)
        // and without firing KEYCODE_VOICE_ASSIST blindly (which wakes Bixby on Samsung).
        val launchViaTrampoline = isScreenOff || isLocked
        val launched = if (launchViaTrampoline) {
            // Lockscreen / screen-off: trampoline sets showWhenLocked + turnScreenOn and forwards from
            // an active foreground Activity so Android 15-17 BAL won't drop the cross-app Gemini launch.
            sendPendingActivity(trampolineIntent, balOptions, requestCode = 903) ||
                startActivityDirect(trampolineIntent, balOptions)
        } else {
            val primaryIntent = directIntents.firstOrNull {
                it.resolveActivity(context.packageManager) != null || it.`package` != null
            } ?: directIntents.first()
            // Unlocked (over Maps/home/app): PendingIntent.send with BAL options succeeds from FGS;
            // if it fails, try trampoline Activity and only fall back to direct startActivity.
            sendPendingActivity(primaryIntent, balOptions, requestCode = 902) ||
                sendPendingActivity(trampolineIntent, balOptions, requestCode = 903) ||
                startActivityDirect(primaryIntent, balOptions)
        }

        if (isScreenOff || isLocked || !launched || !canOverlay) {
            postFullScreenGeminiFallback(trampolineIntent, balOptions)
        }
        if (!launched) {
            val am = audio
            val keyOk = am != null && sendMediaKey(am, KeyEvent.KEYCODE_VOICE_ASSIST)
            RideStateStore.log(
                "SYS",
                "Gemini direct launch failed (overlay=$canOverlay, fsi=$canFullScreen, voiceKey=$keyOk); tap Gemini Wake notification if needed",
            )
        } else if (!canOverlay) {
            RideStateStore.log(
                "SYS",
                "Appear on Top disabled -> armed Gemini wake notification; enable Appear on Top in Connect for instant overlay",
            )
        }
    }

    private fun startActivityDirect(intent: Intent, balOptions: Bundle?): Boolean = runCatching {
        if (intent.component == null && intent.resolveActivity(context.packageManager) == null && intent.`package` == null) {
            return@runCatching false
        }
        if (balOptions != null) {
            context.startActivity(intent, balOptions)
        } else {
            context.startActivity(intent)
        }
        true
    }.getOrDefault(false)

    private fun buildBackgroundActivityOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            val opts = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                opts.setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                )
            }
            opts.toBundle()
        }.getOrNull()
    }

    private fun sendPendingActivity(targetIntent: Intent, balOptions: Bundle?, requestCode: Int = 902): Boolean = runCatching {
        val pi = PendingIntent.getActivity(
            context,
            requestCode,
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (balOptions != null) {
            pi.send(context, 0, null, null, null, null, balOptions)
        } else {
            pi.send()
        }
        true
    }.getOrDefault(false)

    internal fun buildGeminiLaunchCandidates(isLocked: Boolean): List<Intent> =
        buildGeminiIntentsForContext(context, isLocked)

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

    private fun postFullScreenGeminiFallback(targetIntent: Intent, balOptions: Bundle? = null) {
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

        val pi = if (balOptions != null) {
            PendingIntent.getActivity(
                context,
                901,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                balOptions,
            )
        } else {
            PendingIntent.getActivity(
                context,
                901,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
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

    private fun resolveVoiceAssistantPackage(): String? =
        resolveVoiceAssistantPackage(context)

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

    enum class CallRouterDecision {
        ACCEPT_CALL,
        REJECT_CALL,
        REJECT_CALL_SMS,
        HEADSET_HOOK,
        TRIGGER_ASSISTANT,
        NONE,
    }

    internal companion object {
        const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
        const val GEMINI_APP_PACKAGE = "com.google.android.apps.bard"
        const val GEMINI_WAKE_CHANNEL_ID = "jupiter_gemini_trigger"
        const val GEMINI_WAKE_NOTIF_ID = 12502

        /**
         * Determines what a cluster button press should do based on live [CallPhase]:
         * pressing the Voice Assist button picks up a ringing call, cuts an ongoing call,
         * and launches Gemini when no call is ringing or active.
         */
        fun resolveCallOrAssistAction(
            action: ClusterSwitchAction,
            callPhase: CallPhase,
            handlebarCallControlEnabled: Boolean,
            triggerAssistantOnVoice: Boolean,
        ): CallRouterDecision = when (action) {
            ClusterSwitchAction.CALL_ACCEPT -> {
                if (handlebarCallControlEnabled) CallRouterDecision.ACCEPT_CALL else CallRouterDecision.HEADSET_HOOK
            }
            ClusterSwitchAction.CALL_REJECT -> {
                if (handlebarCallControlEnabled) CallRouterDecision.REJECT_CALL else CallRouterDecision.HEADSET_HOOK
            }
            ClusterSwitchAction.CALL_REJECT_SMS -> {
                if (handlebarCallControlEnabled) CallRouterDecision.REJECT_CALL_SMS else CallRouterDecision.HEADSET_HOOK
            }
            ClusterSwitchAction.VOICE_ASSIST -> when {
                handlebarCallControlEnabled && callPhase == CallPhase.RINGING -> CallRouterDecision.ACCEPT_CALL
                handlebarCallControlEnabled && callPhase == CallPhase.ACTIVE -> CallRouterDecision.REJECT_CALL
                triggerAssistantOnVoice -> CallRouterDecision.TRIGGER_ASSISTANT
                else -> CallRouterDecision.NONE
            }
        }

        fun resolveVoiceAssistantPackage(context: Context): String? {
            val raw = runCatching {
                Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
                    ?: Settings.Secure.getString(context.contentResolver, "assistant")
            }.getOrNull()
            val configuredPkg = raw?.let { ComponentName.unflattenFromString(it)?.packageName }
            if (!configuredPkg.isNullOrBlank()) return configuredPkg

            val handsFree = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(GOOGLE_APP_PACKAGE)
            return if (handsFree.resolveActivity(context.packageManager) != null) GOOGLE_APP_PACKAGE else null
        }

        fun buildGeminiIntentsForContext(context: Context, isLocked: Boolean): List<Intent> {
            val assistantPkg = resolveVoiceAssistantPackage(context) ?: GOOGLE_APP_PACKAGE
            val intents = buildLaunchSpecs(assistantPkg, isLocked).mapTo(mutableListOf()) { spec ->
                Intent(spec.action).apply {
                    if (!spec.packageName.isNullOrBlank()) setPackage(spec.packageName)
                    addFlags(spec.flags)
                    spec.extraSecure?.let { putExtra(RecognizerIntent.EXTRA_SECURE, it) }
                }
            }
            context.packageManager.getLaunchIntentForPackage(GEMINI_APP_PACKAGE)?.let { launchBard ->
                launchBard.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                intents += launchBard
            }
            return intents
        }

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
