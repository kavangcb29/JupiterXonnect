package dev.jupiter.xonnect.voice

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
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import dev.jupiter.xonnect.R
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.state.RideStateStore

/**
 * Ground-up Voice Assistant launcher & cluster media key dispatcher.
 *
 * Designed specifically for Android 14-17 Background Activity Launch (BAL) rules
 * on Samsung One UI / Pixel:
 * - Never assumes `PendingIntent.send()` succeeded when `SYSTEM_ALERT_WINDOW` is missing.
 * - Filters launch intents against `PackageManager.resolveActivity` before trying.
 * - Supports selectable targets ([VoiceAssistantTarget]): Auto, Gemini App (`com.google.android.apps.bard`),
 *   Google Hands-Free (`ACTION_VOICE_SEARCH_HANDS_FREE`), and System Voice (`ACTION_VOICE_COMMAND` / `ACTION_ASSIST`).
 * - Falls back cleanly to Lockscreen Wake Trampoline Activity + High-Priority Full-Screen Intent Notification
 *   and `KEYCODE_VOICE_ASSIST` when overlay permission is missing.
 */
class VoiceAssistantLauncher(private val context: Context) {

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val keyguardManager = appContext.getSystemService(KeyguardManager::class.java)

    @Volatile
    private var lastLaunchedAtMs: Long = 0L

    fun dispatchMediaCommand(cmd: ClusterMediaCommand) {
        RideStateStore.getMediaControlObserver()?.let { observer ->
            if (observer.dispatchCommand(cmd)) {
                RideStateStore.log("SYS", "Media command -> MediaController: ${cmd.label}")
                return
            }
        }
        val am = audio ?: return
        RideStateStore.log("SYS", "Media command -> AudioManager: ${cmd.label}")
        when (cmd) {
            ClusterMediaCommand.PLAY -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY)
            ClusterMediaCommand.PAUSE -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE)
            ClusterMediaCommand.TOGGLE -> sendMediaKey(
                am,
                if (am.isMusicActive) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            )
            ClusterMediaCommand.NEXT -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
            ClusterMediaCommand.PREVIOUS -> sendMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            ClusterMediaCommand.VOLUME_UP ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            ClusterMediaCommand.VOLUME_DOWN ->
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
    }

    fun launchAssistant(
        source: String,
        target: VoiceAssistantTarget = RideStateStore.state.value.settings.voiceAssistantTarget,
        bypassCooldown: Boolean = false,
    ): Boolean {
        val now = System.currentTimeMillis()
        if (!bypassCooldown && now - lastLaunchedAtMs < LAUNCH_COOLDOWN_MS) {
            RideStateStore.log("SYS", "Voice Assist deduplicated ($source)")
            return false
        }

        val isScreenOff = powerManager?.isInteractive == false
        val isLocked = keyguardManager?.isKeyguardLocked == true
        val canOverlay = Settings.canDrawOverlays(appContext)
        val nm = appContext.getSystemService(NotificationManager::class.java)
        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm?.canUseFullScreenIntent() ?: true
        } else {
            true
        }

        RideStateStore.log(
            "SYS",
            "Voice Assist ($source, target=${target.label}, locked=$isLocked, screenOff=$isScreenOff, overlay=$canOverlay, fsi=$canFullScreen)",
        )
        RideStateStore.setLastGesture("$source -> ${target.label}")

        if (isScreenOff) {
            wakeScreenBriefly()
        }

        val balOptions = buildBackgroundActivityOptions()
        val trampolineIntent = Intent(appContext, VoiceAssistTrampolineActivity::class.java).apply {
            putExtra(EXTRA_TARGET_ID, target.id)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }

        val candidates = buildAssistantIntentsForContext(
            context = appContext,
            isLocked = isLocked,
            target = target,
        )

        var started = false
        var launchedAction = ""

        // When triggered from background without Appear-on-Top, dispatch KEYCODE_VOICE_ASSIST + wake alert
        // (and when unlocked/screen-on, also try direct launch specs when overlay permission is granted).
        if (!started && (bypassCooldown || canOverlay)) {
            if (!isLocked && !isScreenOff) {
                for (candidate in candidates) {
                    if (startActivityDirect(candidate, balOptions)) {
                        started = true
                        launchedAction = candidate.action ?: candidate.`package` ?: "activity"
                        break
                    }
                }
            } else {
                started = startActivityDirect(trampolineIntent, balOptions) ||
                    sendPendingActivity(trampolineIntent, balOptions, requestCode = 903)
                if (started) launchedAction = "trampoline"
                if (!started) {
                    for (candidate in candidates) {
                        if (startActivityDirect(candidate, balOptions)) {
                            started = true
                            launchedAction = candidate.action ?: candidate.`package` ?: "activity"
                            break
                        }
                    }
                }
            }
        }

        // Extra fallback when unlocked overlay couldn't start a specific intent -> try trampoline or hardware voice key
        if (!started && (canOverlay || bypassCooldown)) {
            started = startActivityDirect(trampolineIntent, balOptions) ||
                sendPendingActivity(trampolineIntent, balOptions, requestCode = 903)
            if (started) launchedAction = "trampoline"
        }

        if (!started) {
            val keyOk = audio?.let { sendMediaKey(it, KeyEvent.KEYCODE_VOICE_ASSIST) } == true
            postFullScreenWakeNotification(trampolineIntent, balOptions)
            if (!canOverlay) {
                RideStateStore.log(
                    "SYS",
                    "Grant 'Appear on Top' in Settings so Hold opens Gemini directly over Maps (voiceKey=$keyOk)",
                )
            } else {
                RideStateStore.log("SYS", "Voice Assist hardware key fallback fired (voiceKey=$keyOk)")
            }
            if (keyOk) {
                lastLaunchedAtMs = now
                return true
            }
            return false
        }

        if (isScreenOff || isLocked) {
            postFullScreenWakeNotification(trampolineIntent, balOptions)
        }

        lastLaunchedAtMs = now
        RideStateStore.log("SYS", "Voice Assist opened ($launchedAction)")
        return true
    }

    private fun startActivityDirect(intent: Intent, balOptions: Bundle?): Boolean = runCatching {
        if (intent.component == null && intent.resolveActivity(appContext.packageManager) == null) {
            return@runCatching false
        }
        if (balOptions != null) {
            appContext.startActivity(intent, balOptions)
        } else {
            appContext.startActivity(intent)
        }
        true
    }.getOrDefault(false)

    private fun buildBackgroundActivityOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            val opts = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                opts.setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            opts.toBundle()
        }.getOrNull()
    }

    private fun sendPendingActivity(targetIntent: Intent, balOptions: Bundle?, requestCode: Int): Boolean = runCatching {
        val pi = PendingIntent.getActivity(
            appContext,
            requestCode,
            targetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (balOptions != null) pi.send(appContext, 0, null, null, null, null, balOptions) else pi.send()
        true
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        runCatching {
            val pm = powerManager ?: return
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "JupiterXonnect:VoiceWake",
            )
            wl.setReferenceCounted(false)
            wl.acquire(3_500L)
        }
    }

    private fun postFullScreenWakeNotification(targetIntent: Intent, balOptions: Bundle?) {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                VOICE_WAKE_CHANNEL_ID,
                "Voice Assistant Trigger",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        val pi = if (balOptions != null) {
            PendingIntent.getActivity(
                appContext,
                901,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                balOptions,
            )
        } else {
            PendingIntent.getActivity(
                appContext,
                901,
                targetIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val notif = NotificationCompat.Builder(appContext, VOICE_WAKE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle("Voice Assistant Ready")
            .setContentText("Tap to speak with Gemini / Assistant")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(VOICE_WAKE_NOTIF_ID, notif) }
    }

    private fun sendMediaKey(am: AudioManager, keyCode: Int): Boolean = runCatching {
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0))
        true
    }.getOrDefault(false)

    internal data class AssistantLaunchSpec(
        val action: String,
        val packageName: String?,
        val flags: Int,
        val extraSecure: Boolean? = null,
    )

    companion object {
        const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
        const val GEMINI_APP_PACKAGE = "com.google.android.apps.bard"
        const val EXTRA_TARGET_ID = "voice_target_id"
        private const val VOICE_WAKE_CHANNEL_ID = "jupiter_voice_wake"
        private const val VOICE_WAKE_NOTIF_ID = 12502
        private const val LAUNCH_COOLDOWN_MS = 2_000L

        fun resolveDefaultAssistantPackage(context: Context): String? {
            val raw = runCatching {
                Settings.Secure.getString(context.contentResolver, "voice_interaction_service")
                    ?: Settings.Secure.getString(context.contentResolver, "assistant")
            }.getOrNull()
            val configuredPkg = raw?.let { ComponentName.unflattenFromString(it)?.packageName }
            if (!configuredPkg.isNullOrBlank()) return configuredPkg

            val handsFree = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).setPackage(GOOGLE_APP_PACKAGE)
            if (handsFree.resolveActivity(context.packageManager) != null) return GOOGLE_APP_PACKAGE

            val cmd = Intent(Intent.ACTION_VOICE_COMMAND)
            return cmd.resolveActivity(context.packageManager)?.packageName
        }

        fun buildAssistantIntentsForContext(
            context: Context,
            isLocked: Boolean,
            target: VoiceAssistantTarget = VoiceAssistantTarget.AUTO,
        ): List<Intent> {
            val defaultPkg = resolveDefaultAssistantPackage(context)
            val specs = buildLaunchSpecs(defaultPkg, isLocked, target)
            val list = specs.mapTo(mutableListOf()) { spec ->
                Intent(spec.action).apply {
                    if (!spec.packageName.isNullOrBlank()) setPackage(spec.packageName)
                    addFlags(spec.flags)
                    spec.extraSecure?.let { putExtra(RecognizerIntent.EXTRA_SECURE, it) }
                }
            }
            if (target == VoiceAssistantTarget.GEMINI_APP || target == VoiceAssistantTarget.AUTO) {
                context.packageManager.getLaunchIntentForPackage(GEMINI_APP_PACKAGE)?.let { bardIntent ->
                    bardIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    list += bardIntent
                }
            }
            return list
        }

        internal fun buildLaunchSpecs(
            assistantPkg: String?,
            isLocked: Boolean,
            target: VoiceAssistantTarget = VoiceAssistantTarget.AUTO,
        ): List<AssistantLaunchSpec> {
            val baseFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val handsFreeGoogle = AssistantLaunchSpec(
                action = RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE,
                packageName = GOOGLE_APP_PACKAGE,
                flags = baseFlags,
                extraSecure = isLocked,
            )
            val handsFreeAny = AssistantLaunchSpec(
                action = RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE,
                packageName = assistantPkg,
                flags = baseFlags,
                extraSecure = isLocked,
            )
            val voiceCommandSystem = AssistantLaunchSpec(
                action = Intent.ACTION_VOICE_COMMAND,
                packageName = null,
                flags = Intent.FLAG_ACTIVITY_NEW_TASK,
            )
            val voiceCommandPkg = AssistantLaunchSpec(
                action = Intent.ACTION_VOICE_COMMAND,
                packageName = assistantPkg,
                flags = Intent.FLAG_ACTIVITY_NEW_TASK,
            )
            val voiceCommandBard = AssistantLaunchSpec(
                action = Intent.ACTION_VOICE_COMMAND,
                packageName = GEMINI_APP_PACKAGE,
                flags = baseFlags,
            )
            val assistBard = AssistantLaunchSpec(
                action = Intent.ACTION_ASSIST,
                packageName = GEMINI_APP_PACKAGE,
                flags = baseFlags,
            )
            val assistSystem = AssistantLaunchSpec(
                action = Intent.ACTION_ASSIST,
                packageName = null,
                flags = Intent.FLAG_ACTIVITY_NEW_TASK,
            )
            val longPressSearch = AssistantLaunchSpec(
                action = Intent.ACTION_SEARCH_LONG_PRESS,
                packageName = assistantPkg ?: GOOGLE_APP_PACKAGE,
                flags = baseFlags,
            )

            return when (target) {
                VoiceAssistantTarget.SYSTEM_COMMAND -> listOf(
                    voiceCommandSystem,
                    assistSystem,
                    voiceCommandPkg,
                    handsFreeGoogle,
                )
                VoiceAssistantTarget.GOOGLE_ASSISTANT -> listOf(
                    handsFreeGoogle,
                    longPressSearch,
                    voiceCommandPkg,
                    assistSystem,
                )
                VoiceAssistantTarget.GEMINI_APP -> if (isLocked) {
                    listOf(
                        handsFreeGoogle,
                        voiceCommandBard,
                        assistBard,
                        voiceCommandSystem,
                        assistSystem,
                    )
                } else {
                    listOf(
                        voiceCommandSystem,
                        assistSystem,
                        voiceCommandBard,
                        assistBard,
                        handsFreeGoogle,
                        longPressSearch,
                    )
                }
                VoiceAssistantTarget.AUTO -> if (isLocked) {
                    listOf(
                        handsFreeGoogle,
                        voiceCommandSystem,
                        assistSystem,
                        handsFreeAny,
                        voiceCommandPkg,
                        longPressSearch,
                    )
                } else {
                    listOf(
                        voiceCommandSystem,
                        assistSystem,
                        handsFreeGoogle,
                        voiceCommandBard,
                        handsFreeAny,
                        longPressSearch,
                    )
                }
            }
        }
    }
}
