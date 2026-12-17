package dev.jupiter.xonnect.voice

import android.view.KeyEvent
import dev.jupiter.xonnect.ble.ClusterSwitchGestureTracker
import dev.jupiter.xonnect.ble.ScooterButtonMode
import dev.jupiter.xonnect.ble.ScooterButtonOutcome
import dev.jupiter.xonnect.ble.SwitchPressGesture
import dev.jupiter.xonnect.calls.CallControlManager
import dev.jupiter.xonnect.calls.CallPhase
import dev.jupiter.xonnect.protocol.ClusterMediaCommand
import dev.jupiter.xonnect.protocol.ClusterSwitchAction
import dev.jupiter.xonnect.state.RideStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cleanly separated handlebar switch (`0x10` byte `12`) and button-gesture router.
 *
 * Keeps Call Actions vs Voice Assistant vs Media Controls cleanly decoupled while preserving
 * `lastSwCode` across `CallPhase` transitions (so holding/latching a button when picking up
 * a call NEVER hangs up the same call 1 second later!).
 */
class HandlebarSwitchRouter(
    private val scope: CoroutineScope,
    private val callControlManager: CallControlManager,
    private val voiceLauncher: VoiceAssistantLauncher,
) {
    private val gestureTracker = ClusterSwitchGestureTracker()
    private var lastSwCode: Int = 0
    private var awaitNeutralAfterCall: Boolean = false
    private var pollJob: Job? = null

    fun reset() {
        lastSwCode = 0
        awaitNeutralAfterCall = false
        pollJob?.cancel()
        pollJob = null
        gestureTracker.reset()
    }

    fun onTelemetrySwitchByte(rawByte12: Int) {
        val swRaw = rawByte12 and 0xFF
        val swCode = swRaw and 0x0F
        val prevSwCode = lastSwCode
        lastSwCode = swCode

        val action = ClusterSwitchAction.fromCode(swCode)
        val state = RideStateStore.state.value
        val settings = state.settings
        val callPhase = state.incomingCall.phase

        if (swCode != 0 && swCode != prevSwCode) {
            if (action != null) {
                RideStateStore.log("RX", "Cluster switch 0x${"%02X".format(swRaw)} -> ${action.label} (phase=$callPhase)")
            } else {
                RideStateStore.log("RX", "Cluster switch unmapped byte 0x${"%02X".format(swRaw)} (low=$swCode)")
            }
        }

        // Priority 1: Dedicated call buttons (1/2/3) OR any switch press during an active/ringing call.
        if (callPhase != CallPhase.IDLE || (action != null && action != ClusterSwitchAction.VOICE_ASSIST)) {
            if (swCode != 0) {
                awaitNeutralAfterCall = true
            } else {
                awaitNeutralAfterCall = false
            }
            if (swCode != 0 && swCode != prevSwCode && action != null) {
                gestureTracker.reset()
                if (action == ClusterSwitchAction.VOICE_ASSIST &&
                    callPhase == CallPhase.ACTIVE &&
                    callControlManager.isWithinPostAcceptGrace()
                ) {
                    RideStateStore.log("SYS", "Ignoring bounced Voice button inside post-accept grace")
                    return
                }
                val decision = resolveDecision(
                    action = action,
                    callPhase = callPhase,
                    handlebarCallControlEnabled = settings.handlebarCallControlEnabled,
                    voiceAssistEnabled = settings.voiceAssistToGoogleAssistant,
                )
                executeCallOrAssistDecision(decision, "Switch ${action.label}")
            } else if (swCode == 0) {
                gestureTracker.onSwitchSample(0, settings.scooterButtonMode)
            }
            return
        }

        // If switch 4 stayed latched while a call ended, wait for release (0) before starting idle gestures.
        if (awaitNeutralAfterCall) {
            if (swCode == 0) {
                awaitNeutralAfterCall = false
                gestureTracker.onSwitchSample(0, settings.scooterButtonMode)
            }
            return
        }

        // Priority 2: Idle -> Voice Assistant / Gesture Mode (`swCode == 4` or `0` release)
        val immediateGesture = gestureTracker.onSwitchSample(
            swCode = swCode,
            mode = settings.scooterButtonMode,
        )
        if (immediateGesture != null) {
            dispatchIdleGesture(immediateGesture)
            return
        }
        if (gestureTracker.hasPendingTaps() && pollJob?.isActive != true) {
            pollJob = scope.launch {
                while (isActive && gestureTracker.hasPendingTaps()) {
                    delay(120L)
                    val expired = gestureTracker.pollTimeout()
                    if (expired != null) {
                        dispatchIdleGesture(expired)
                        break
                    }
                }
            }
        }
    }

    fun handleDirectSwitchAction(action: ClusterSwitchAction, source: String = "Cluster Switch") {
        val state = RideStateStore.state.value
        val decision = resolveDecision(
            action = action,
            callPhase = state.incomingCall.phase,
            handlebarCallControlEnabled = state.settings.handlebarCallControlEnabled,
            voiceAssistEnabled = state.settings.voiceAssistToGoogleAssistant,
        )
        executeCallOrAssistDecision(decision, source)
    }

    private fun dispatchIdleGesture(gesture: SwitchPressGesture) {
        val state = RideStateStore.state.value
        if (state.incomingCall.phase != CallPhase.IDLE) return
        val outcome = ClusterSwitchGestureTracker.resolveOutcome(
            gesture = gesture,
            mode = state.settings.scooterButtonMode,
            voiceAssistEnabled = state.settings.voiceAssistToGoogleAssistant,
        )
        when (outcome) {
            is ScooterButtonOutcome.TriggerAssistant -> {
                voiceLauncher.launchAssistant(
                    source = "Handlebar Button (${gesture.label})",
                    target = state.settings.voiceAssistantTarget,
                )
            }
            is ScooterButtonOutcome.MediaCommand -> {
                RideStateStore.setLastGesture("Handlebar Button (${gesture.label}) -> ${outcome.command.label}")
                voiceLauncher.dispatchMediaCommand(outcome.command)
            }
            is ScooterButtonOutcome.None -> Unit
        }
    }

    private fun executeCallOrAssistDecision(decision: RouterDecision, source: String) {
        when (decision) {
            RouterDecision.ACCEPT_CALL -> {
                RideStateStore.setLastGesture("$source -> Accept Call")
                callControlManager.acceptCall()
            }
            RouterDecision.REJECT_CALL -> {
                RideStateStore.setLastGesture("$source -> Reject / End Call")
                callControlManager.rejectCall(sendAutoSms = false)
            }
            RouterDecision.REJECT_CALL_SMS -> {
                RideStateStore.setLastGesture("$source -> Reject + SMS")
                callControlManager.rejectCall(sendAutoSms = true)
            }
            RouterDecision.HEADSET_HOOK -> {
                RideStateStore.log("SYS", "$source -> Headset hook fallback (call control off)")
                voiceLauncher.dispatchMediaCommand(ClusterMediaCommand.TOGGLE)
            }
            RouterDecision.TRIGGER_ASSISTANT -> {
                voiceLauncher.launchAssistant(
                    source = source,
                    target = RideStateStore.state.value.settings.voiceAssistantTarget,
                )
            }
            RouterDecision.NONE -> Unit
        }
    }

    enum class RouterDecision {
        ACCEPT_CALL,
        REJECT_CALL,
        REJECT_CALL_SMS,
        HEADSET_HOOK,
        TRIGGER_ASSISTANT,
        NONE,
    }

    companion object {
        fun resolveDecision(
            action: ClusterSwitchAction,
            callPhase: CallPhase,
            handlebarCallControlEnabled: Boolean,
            voiceAssistEnabled: Boolean,
        ): RouterDecision = when (action) {
            ClusterSwitchAction.CALL_ACCEPT ->
                if (handlebarCallControlEnabled) RouterDecision.ACCEPT_CALL else RouterDecision.HEADSET_HOOK
            ClusterSwitchAction.CALL_REJECT ->
                if (handlebarCallControlEnabled) RouterDecision.REJECT_CALL else RouterDecision.HEADSET_HOOK
            ClusterSwitchAction.CALL_REJECT_SMS ->
                if (handlebarCallControlEnabled) RouterDecision.REJECT_CALL_SMS else RouterDecision.HEADSET_HOOK
            ClusterSwitchAction.VOICE_ASSIST -> when {
                handlebarCallControlEnabled && callPhase == CallPhase.RINGING -> RouterDecision.ACCEPT_CALL
                handlebarCallControlEnabled && callPhase == CallPhase.ACTIVE -> RouterDecision.REJECT_CALL
                voiceAssistEnabled -> RouterDecision.TRIGGER_ASSISTANT
                else -> RouterDecision.NONE
            }
        }
    }
}
