package dev.jupiter.xonnect.calls

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dev.jupiter.xonnect.state.RideStateStore
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Ground-up Calling & Caller ID manager.
 *
 * Fixes three critical bugs from the previous version:
 * 1. Race condition where `TelephonyCallback.CallStateListener(CALL_STATE_RINGING, null)`
 *    wiped out `lastKnownContact`/`lastKnownNumber` already extracted from `PHONE_STATE` or
 *    `Dialer Notification`! Now resolved identity & photo are NEVER erased mid-ring.
 * 2. Extracts caller profile photo from `Notification.EXTRA_CALL_PERSON`, `getLargeIcon()`,
 *    AND `ContactsContract.Contacts.openContactPhotoInputStream`.
 * 3. Handles Accept / Decline / Hang-Up cleanly across Cellular (`TelecomManager`),
 *    Samsung/Google `CallStyle` notifications (`PendingIntent` with Android 14-17 BAL allow),
 *    VoIP calls (WhatsApp/Meet/Telegram), and Quick Auto-SMS with `CallLog` retry.
 */
class CallControlManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val telephony = appContext.getSystemService(TelephonyManager::class.java)
    private val telecom = appContext.getSystemService(TelecomManager::class.java)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val subscriptionManager = appContext.getSystemService(SubscriptionManager::class.java)
    private val callStateLock = Any()
    private var executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private var registeredCallback: TelephonyCallback? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneListener: PhoneStateListener? = null
    private var phoneStateReceiver: BroadcastReceiver? = null
    private var smsSentReceiver: BroadcastReceiver? = null

    @Volatile private var lastKnownNumber: String = ""
    @Volatile private var lastKnownContact: String? = null
    @Volatile private var lastKnownPhotoPng: ByteArray? = null
    @Volatile private var lastKnownAppLabel: String = ""
    @Volatile private var lastSmsSentTo: String = ""
    @Volatile private var lastSmsSentAtMs: Long = 0L
    @Volatile private var ringStartedAtMs: Long = 0L
    @Volatile private var smsSentThisCall: Boolean = false
    @Volatile private var activeNotifActions: CallNotificationActions? = null
    @Volatile private var sawRingingInCurrentSession: Boolean = false
    @Volatile private var callEndAcceptedAtMs: Long = 0L

    private fun ensureExecutor(): ScheduledExecutorService {
        synchronized(callStateLock) {
            if (executor.isShutdown || executor.isTerminated) {
                executor = Executors.newSingleThreadScheduledExecutor()
            }
            return executor
        }
    }

    fun start() {
        val exec = ensureExecutor()
        registerSmsSentReceiver()
        val tm = telephony ?: return
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return

        // 1. Register PHONE_STATE broadcast receiver (delivers EXTRA_INCOMING_NUMBER to READ_CALL_LOG holders!)
        if (phoneStateReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
                    val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
                    @Suppress("DEPRECATION")
                    val numberExtra = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    val mapped = when (stateStr) {
                        TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
                        TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
                        TelephonyManager.EXTRA_STATE_IDLE -> TelephonyManager.CALL_STATE_IDLE
                        else -> return
                    }
                    ensureExecutor().execute { handleCallStateChanged(mapped, numberExtra, sourceTag = "Phone State") }
                }
            }
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                phoneStateReceiver = receiver
            }.onFailure {
                RideStateStore.log("SYS", "Phone-state broadcast register failed: ${it.message}")
            }
        }

        // 2. Register TelephonyCallback (instant state) alongside legacy PhoneStateListener fallback if possible
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && registeredCallback == null) {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleCallStateChanged(state, incomingNumber = null, sourceTag = "Telephony")
                }
            }
            runCatching {
                tm.registerTelephonyCallback(exec, cb)
                registeredCallback = cb
            }.onFailure {
                RideStateStore.log("SYS", "TelephonyCallback init failed: ${it.message}")
            }
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && legacyPhoneListener == null) {
            @Suppress("DEPRECATION")
            val pl = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    ensureExecutor().execute { handleCallStateChanged(state, phoneNumber, sourceTag = "PhoneStateListener") }
                }
            }
            runCatching {
                @Suppress("DEPRECATION")
                tm.listen(pl, PhoneStateListener.LISTEN_CALL_STATE)
                legacyPhoneListener = pl
            }
        }
    }

    fun stop() {
        registeredCallback?.let { cb -> runCatching { telephony?.unregisterTelephonyCallback(cb) } }
        registeredCallback = null
        @Suppress("DEPRECATION")
        legacyPhoneListener?.let { pl -> runCatching { telephony?.listen(pl, PhoneStateListener.LISTEN_NONE) } }
        legacyPhoneListener = null
        phoneStateReceiver?.let { r -> runCatching { appContext.unregisterReceiver(r) } }
        phoneStateReceiver = null
        smsSentReceiver?.let { r -> runCatching { appContext.unregisterReceiver(r) } }
        smsSentReceiver = null
        synchronized(callStateLock) {
            runCatching { executor.shutdownNow() }
        }
    }

    /**
     * Called by `RideNotificationListener` when any call/dialer/VoIP notification updates.
     * Merges contact name, phone number, profile avatar, and CallStyle actions cleanly.
     */
    fun onCallNotificationPosted(extracted: ExtractedCallNotification) {
        ensureExecutor().execute {
            val livePhoneState = readLivePhoneState()
            val hasActions = extracted.actions.hasAny()
            if (livePhoneState == TelephonyManager.CALL_STATE_IDLE &&
                (!extracted.isExplicitCategoryCall && !hasActions)
            ) {
                return@execute
            }

            if (hasActions) {
                activeNotifActions = extracted.actions
            }

            val cur = RideStateStore.state.value.incomingCall
            val number = extracted.phoneNumber?.takeIf { it.length >= 7 }
                ?: lastKnownNumber
                ?: cur.phoneNumber
            if (number.isNotBlank()) lastKnownNumber = number

            val resolvedContact = if (number.isNotBlank()) {
                lookupContactInfo(number)
            } else {
                ContactLookupResult(null, null)
            }

            val bestName = extracted.callerName
                ?.takeIf { !CallerTextSanitizer.isGenericCallPlaceholder(it) }
                ?: resolvedContact.name
                ?: lastKnownContact?.takeIf { !CallerTextSanitizer.isGenericCallPlaceholder(it) }
                ?: cur.contactName?.takeIf { !CallerTextSanitizer.isGenericCallPlaceholder(it) }
            if (!bestName.isNullOrBlank()) lastKnownContact = bestName

            val bestPhoto = extracted.photoPngBytes
                ?: resolvedContact.photoPngBytes
                ?: lastKnownPhotoPng
                ?: cur.photoPngBytes
            if (bestPhoto != null) lastKnownPhotoPng = bestPhoto

            if (extracted.appLabel.isNotBlank()) lastKnownAppLabel = extracted.appLabel

            val now = System.currentTimeMillis()
            when {
                extracted.isOngoingActive && !extracted.isRinging -> {
                    // Only show ACTIVE if this call had rung (cellular/VoIP) or is an active VoIP call
                    if (sawRingingInCurrentSession || cur.phase != CallPhase.IDLE || extracted.isExplicitCategoryCall) {
                        RideStateStore.updateIncomingCall(
                            cur.copy(
                                phase = CallPhase.ACTIVE,
                                phoneNumber = lastKnownNumber.ifBlank { cur.phoneNumber },
                                contactName = lastKnownContact ?: cur.contactName,
                                photoPngBytes = bestPhoto,
                                appLabel = lastKnownAppLabel.ifBlank { cur.appLabel },
                                source = extracted.appLabel.ifBlank { "Dialer" },
                                updatedAtMs = now,
                            ),
                        )
                    }
                }
                extracted.isRinging || cur.phase != CallPhase.ACTIVE -> {
                    val wasIdle = cur.phase == CallPhase.IDLE
                    if (wasIdle) {
                        ringStartedAtMs = now
                        smsSentThisCall = false
                        sawRingingInCurrentSession = true
                    }
                    RideStateStore.updateIncomingCall(
                        cur.copy(
                            phase = CallPhase.RINGING,
                            phoneNumber = lastKnownNumber,
                            contactName = lastKnownContact,
                            photoPngBytes = bestPhoto,
                            appLabel = lastKnownAppLabel.ifBlank { extracted.appLabel },
                            source = extracted.appLabel.ifBlank { "Notification" },
                            updatedAtMs = now,
                        ),
                    )
                    if (wasIdle || bestName != cur.contactName || number != cur.phoneNumber) {
                        val label = lastKnownContact ?: lastKnownNumber.ifBlank { "Unknown" }
                        RideStateStore.log("SYS", "Incoming ${extracted.appLabel.ifBlank { "Call" }} ringing: $label")
                    }
                }
            }
        }
    }

    fun onCallNotificationRemoved() {
        ensureExecutor().execute {
            val cur = RideStateStore.state.value.incomingCall
            if (cur.phase == CallPhase.IDLE || cur.source == "Simulated Call") return@execute
            val liveState = readLivePhoneState()
            if (liveState != null && liveState != TelephonyManager.CALL_STATE_IDLE) return@execute
            clearSessionToIdle(cur)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleCallStateChanged(
        state: Int,
        incomingNumber: String?,
        sourceTag: String,
    ) {
        val cur = RideStateStore.state.value.incomingCall
        val now = System.currentTimeMillis()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                val isFreshFromIdle = cur.phase == CallPhase.IDLE
                if (isFreshFromIdle && now - ringStartedAtMs > 3_500L) {
                    // Genuine new call starting from IDLE — reset prior call metadata BEFORE merging new number
                    lastKnownNumber = ""
                    lastKnownContact = null
                    lastKnownPhotoPng = null
                    lastKnownAppLabel = "Phone"
                    ringStartedAtMs = now
                    smsSentThisCall = false
                    sawRingingInCurrentSession = true
                } else if (ringStartedAtMs == 0L) {
                    ringStartedAtMs = now
                    sawRingingInCurrentSession = true
                }

                val fromExtra = incomingNumber
                    ?.let { CallerTextSanitizer.normalizeDialNumber(it) }
                    ?.takeIf { it.length >= 7 }

                // CRITICAL: NEVER wipe already-resolved contactName/number/photo when TelephonyCallback
                // delivers `incomingNumber = null` after `PHONE_STATE` or `Dialer Notification`!
                val bestNum = fromExtra ?: lastKnownNumber.ifBlank { cur.phoneNumber }
                val numberChanged = bestNum.isNotBlank() && bestNum != lastKnownNumber
                if (bestNum.isNotBlank()) lastKnownNumber = bestNum

                val contactResult = if (bestNum.isNotBlank() && (lastKnownContact.isNullOrBlank() || lastKnownPhotoPng == null || numberChanged)) {
                    lookupContactInfo(bestNum)
                } else {
                    ContactLookupResult(null, null)
                }
                val bestName = lastKnownContact?.takeIf { !CallerTextSanitizer.isGenericCallPlaceholder(it) }
                    ?: contactResult.name
                    ?: cur.contactName?.takeIf { !CallerTextSanitizer.isGenericCallPlaceholder(it) }
                if (!bestName.isNullOrBlank()) lastKnownContact = bestName

                val bestPhoto = lastKnownPhotoPng ?: contactResult.photoPngBytes ?: cur.photoPngBytes
                if (bestPhoto != null) lastKnownPhotoPng = bestPhoto

                val app = lastKnownAppLabel.ifBlank { "Phone" }
                RideStateStore.updateIncomingCall(
                    cur.copy(
                        phase = CallPhase.RINGING,
                        phoneNumber = lastKnownNumber,
                        contactName = lastKnownContact,
                        photoPngBytes = bestPhoto,
                        appLabel = app,
                        source = if (!fromExtra.isNullOrBlank()) sourceTag else cur.source.ifBlank { sourceTag },
                        updatedAtMs = now,
                    ),
                )
                if (isFreshFromIdle || numberChanged) {
                    val label = lastKnownContact ?: lastKnownNumber.ifBlank { "Resolving caller..." }
                    RideStateStore.log("SYS", "Call ringing ($sourceTag): $label")
                }
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                // Only transition to ACTIVE if this call had rung or we already showed an incoming call
                // (dialed calls never show as incoming calls on cluster unless active VoIP/user wants cut).
                if (sawRingingInCurrentSession || cur.phase != CallPhase.IDLE) {
                    RideStateStore.updateIncomingCall(
                        cur.copy(
                            phase = CallPhase.ACTIVE,
                            phoneNumber = lastKnownNumber.ifBlank { cur.phoneNumber },
                            contactName = lastKnownContact ?: cur.contactName,
                            photoPngBytes = lastKnownPhotoPng ?: cur.photoPngBytes,
                            updatedAtMs = now,
                        ),
                    )
                }
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                if (cur.source == "Simulated Call") return
                val wasRinging = cur.phase == CallPhase.RINGING
                val ringSnapshot = if (ringStartedAtMs > 0L) ringStartedAtMs else now
                val numSnapshot = lastKnownNumber
                val s = RideStateStore.state.value.settings
                clearSessionToIdle(cur)

                if (wasRinging && !smsSentThisCall && s.autoSmsOnMissedCall && s.quickAutoSmsEnabled) {
                    if (numSnapshot.isNotBlank()) {
                        sendQuickAutoSms(reason = "Missed Call Auto-SMS", overrideRecipient = numSnapshot)
                    } else {
                        scheduleCallLogNumberRetry(
                            minTs = ringSnapshot - 5_000L,
                            delayMs = 1_000L,
                            attempt = 0,
                        ) { logged ->
                            if (!smsSentThisCall && logged != null) {
                                sendQuickAutoSms(reason = "Missed Call Auto-SMS", overrideRecipient = logged)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun clearSessionToIdle(cur: IncomingCallInfo) {
        activeNotifActions = null
        ringStartedAtMs = 0L
        sawRingingInCurrentSession = false
        lastKnownNumber = ""
        lastKnownContact = null
        lastKnownPhotoPng = null
        lastKnownAppLabel = ""
        if (cur.phase != CallPhase.IDLE) {
            RideStateStore.updateIncomingCall(
                cur.copy(
                    phase = CallPhase.IDLE,
                    phoneNumber = "",
                    contactName = null,
                    photoPngBytes = null,
                    appLabel = "",
                    source = "",
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun acceptCall(): Boolean = synchronized(callStateLock) {
        val cur = RideStateStore.state.value.incomingCall
        if (cur.source == "Simulated Call" && cur.phase == CallPhase.RINGING) {
            callEndAcceptedAtMs = System.currentTimeMillis()
            RideStateStore.updateIncomingCall(
                cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis()),
            )
            RideStateStore.log("SYS", "Accepted simulated call (${cur.clusterDisplayLabel()})")
            return true
        }

        val livePhoneState = readLivePhoneState()
        val tm = telecom
        val canAnswer = granted(Manifest.permission.ANSWER_PHONE_CALLS)
        val actions = activeNotifActions

        // 1. For VoIP calls (or when cellular isn't ringing), answer via CallStyle PendingIntent with BAL allow
        if (livePhoneState != TelephonyManager.CALL_STATE_RINGING &&
            sendCallPendingIntent(actions?.answerIntent, "Accepted VoIP/dialer call")
        ) {
            callEndAcceptedAtMs = System.currentTimeMillis()
            if (cur.phase == CallPhase.RINGING) {
                RideStateStore.updateIncomingCall(cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis()))
            }
            return true
        }

        // 2. For cellular calls with ANSWER_PHONE_CALLS granted, answer via TelecomManager
        if (tm != null && canAnswer) {
            val ok = runCatching {
                @Suppress("DEPRECATION")
                tm.acceptRingingCall()
                true
            }.getOrElse {
                RideStateStore.log("SYS", "TelecomManager acceptRingingCall error: ${it.message}")
                false
            }
            if (ok) {
                callEndAcceptedAtMs = System.currentTimeMillis()
                RideStateStore.log("SYS", "Accepted call via TelecomManager")
                RideStateStore.updateIncomingCall(cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis()))
                return true
            }
        }

        // 3. Notification Answer action fallback (e.g. missing ANSWER_PHONE_CALLS or dialer intercept)
        if (sendCallPendingIntent(actions?.answerIntent, "Accepted call via notification button")) {
            callEndAcceptedAtMs = System.currentTimeMillis()
            if (cur.phase == CallPhase.RINGING) {
                RideStateStore.updateIncomingCall(cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis()))
            }
            return true
        }

        // 4. Headset hook final fallback
        return dispatchHeadsetHook("Accept Call fallback").also {
            if (it) callEndAcceptedAtMs = System.currentTimeMillis()
        }
    }

    /**
     * Prevents a latched handlebar switch press that just answered a ringing call
     * from accidentally hanging up on the very next telemetry frame.
     */
    fun isWithinPostAcceptGrace(graceMs: Long = 2_600L): Boolean =
        callEndAcceptedAtMs > 0L && (System.currentTimeMillis() - callEndAcceptedAtMs) < graceMs

    @SuppressLint("MissingPermission")
    fun rejectCall(sendAutoSms: Boolean): Boolean = synchronized(callStateLock) {
        val cur = RideStateStore.state.value.incomingCall
        if (cur.source == "Simulated Call" && cur.phase != CallPhase.IDLE) {
            val numSnapshot = cur.phoneNumber
            clearSessionToIdle(cur)
            RideStateStore.log("SYS", "Ended simulated call")
            if (sendAutoSms && RideStateStore.state.value.settings.quickAutoSmsEnabled) {
                sendQuickAutoSms(reason = "Simulated Reject+SMS", overrideRecipient = numSnapshot)
            }
            return true
        }

        val livePhoneState = readLivePhoneState()
        val tm = telecom
        val canAnswer = granted(Manifest.permission.ANSWER_PHONE_CALLS)
        val actions = activeNotifActions
        val numberSnapshot = lastKnownNumber.ifBlank { cur.phoneNumber }

        var ended = false
        if (livePhoneState != null && livePhoneState != TelephonyManager.CALL_STATE_IDLE && tm != null && canAnswer) {
            ended = runCatching {
                @Suppress("DEPRECATION")
                tm.endCall()
            }.getOrDefault(false)
            if (ended) RideStateStore.log("SYS", "Ended call via TelecomManager")
        }

        if (!ended) {
            val intent = if (cur.phase == CallPhase.ACTIVE) {
                actions?.hangUpIntent ?: actions?.declineIntent
            } else {
                actions?.declineIntent ?: actions?.hangUpIntent
            }
            ended = sendCallPendingIntent(intent, "Ended call via notification button")
        }

        if (!ended && tm != null && canAnswer) {
            ended = runCatching {
                @Suppress("DEPRECATION")
                tm.endCall()
            }.getOrDefault(false)
        }

        if (!ended) {
            ended = dispatchHeadsetHook("End Call fallback")
        }

        if (ended) {
            clearSessionToIdle(cur)
        }

        if (sendAutoSms) {
            val s = RideStateStore.state.value.settings
            if (s.quickAutoSmsEnabled) {
                val since = (ringStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()) - 120_000L
                if (numberSnapshot.length >= 7) {
                    sendQuickAutoSms(reason = "Handlebar Reject+SMS", overrideRecipient = numberSnapshot)
                } else {
                    scheduleCallLogNumberRetry(minTs = since, delayMs = 300L, attempt = 0) { logged ->
                        if (!logged.isNullOrBlank()) {
                            sendQuickAutoSms(reason = "Handlebar Reject+SMS", overrideRecipient = logged)
                        } else {
                            RideStateStore.log("SYS", "Auto-SMS skipped: number unavailable in CallLog")
                        }
                    }
                }
            }
        }
        return@synchronized ended
    }

    fun triggerSimulatedCall() = synchronized(callStateLock) {
        val now = System.currentTimeMillis()
        lastKnownNumber = "+919876543210"
        lastKnownContact = "Rohan Sharma"
        lastKnownPhotoPng = null
        lastKnownAppLabel = "Phone"
        ringStartedAtMs = now
        sawRingingInCurrentSession = true
        RideStateStore.updateIncomingCall(
            IncomingCallInfo(
                phase = CallPhase.RINGING,
                phoneNumber = "+919876543210",
                contactName = "Rohan Sharma",
                appLabel = "Phone",
                source = "Simulated Call",
                updatedAtMs = now,
            ),
        )
        RideStateStore.log("SYS", "Simulated incoming call: Rohan Sharma (0x5B 0x43 active)")
    }

    fun clearCallState() = synchronized(callStateLock) {
        val cur = RideStateStore.state.value.incomingCall
        if (cur.source == "Simulated Call" || cur.phase == CallPhase.IDLE) {
            clearSessionToIdle(cur)
            RideStateStore.log("SYS", "Cleared call banner")
        } else {
            rejectCall(sendAutoSms = false)
        }
    }

    fun sendQuickAutoSms(reason: String, overrideRecipient: String? = null): Boolean {
        if (!granted(Manifest.permission.SEND_SMS)) {
            RideStateStore.log("SYS", "Quick Auto-SMS skipped ($reason): SEND_SMS permission missing")
            return false
        }
        val recipient = CallerTextSanitizer.normalizeDialNumber(
            overrideRecipient ?: lastKnownNumber.ifBlank { readLatestIncomingNumberFromCallLog().orEmpty() },
        )
        if (recipient.length < 7) {
            RideStateStore.log("SYS", "Quick Auto-SMS skipped ($reason): caller number unknown")
            return false
        }
        val now = System.currentTimeMillis()
        if (recipient == lastSmsSentTo && now - lastSmsSentAtMs < SMS_DEDUPE_WINDOW_MS) {
            return false
        }
        val message = RideStateStore.state.value.settings.quickAutoSmsMessage.ifBlank { DEFAULT_AUTO_SMS }
        return runCatching {
            val subId = SubscriptionManager.getDefaultSmsSubscriptionId()
            val rawSms = appContext.getSystemService(SmsManager::class.java)
            val smsManager = if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && rawSms != null) {
                rawSms.createForSubscriptionId(subId)
            } else {
                rawSms
            } ?: return false
            val sentPi = PendingIntent.getBroadcast(
                appContext,
                (now and 0x7FFF).toInt(),
                Intent(ACTION_SMS_SENT).putExtra("recipient", recipient).setPackage(appContext.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(recipient, null, parts, ArrayList(List(parts.size) { sentPi }), null)
            } else {
                smsManager.sendTextMessage(recipient, null, message, sentPi, null)
            }
            lastSmsSentTo = recipient
            lastSmsSentAtMs = now
            smsSentThisCall = true
            val cur = RideStateStore.state.value.incomingCall
            RideStateStore.updateIncomingCall(
                cur.copy(lastAutoSmsNumber = recipient, lastAutoSmsText = message, lastAutoSmsAtMs = now),
            )
            RideStateStore.log("SYS", "Auto-SMS sent -> $recipient ($reason)")
            true
        }.getOrElse {
            RideStateStore.log("SYS", "Quick Auto-SMS failed: ${it.message}")
            false
        }
    }

    private fun readLivePhoneState(): Int? {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return null
        @Suppress("DEPRECATION")
        return runCatching { telephony?.callState }.getOrNull()
    }

    private fun sendCallPendingIntent(intent: PendingIntent?, label: String): Boolean {
        intent ?: return false
        val opts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
            }.getOrNull()
        } else null
        return runCatching {
            if (opts != null) intent.send(appContext, 0, null, null, null, null, opts) else intent.send()
            RideStateStore.log("SYS", label)
            true
        }.getOrElse {
            runCatching {
                intent.send()
                RideStateStore.log("SYS", label)
                true
            }.getOrDefault(false)
        }
    }

    private fun dispatchHeadsetHook(label: String): Boolean {
        val am = audioManager ?: return false
        return runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK))
            RideStateStore.log("SYS", "Dispatched HEADSETHOOK ($label)")
            true
        }.getOrDefault(false)
    }

    private data class ContactLookupResult(val name: String?, val photoPngBytes: ByteArray?)

    private fun lookupContactInfo(phoneNumber: String): ContactLookupResult {
        if (!granted(Manifest.permission.READ_CONTACTS) || phoneNumber.isBlank()) {
            return ContactLookupResult(null, null)
        }
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber))
            appContext.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.CONTACT_ID,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use ContactLookupResult(null, null)
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() }
                val contactId = cursor.getLong(1)
                val thumbUri = cursor.getString(2)
                var photoBytes: ByteArray? = null
                if (contactId > 0L) {
                    val contactUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contactId.toString())
                    photoBytes = runCatching {
                        ContactsContract.Contacts.openContactPhotoInputStream(appContext.contentResolver, contactUri, true)
                            ?.use { stream ->
                                BitmapFactory.decodeStream(stream)?.let { CallNotificationExtractor.compressBitmapToPng(it) }
                            }
                    }.getOrNull()
                }
                if (photoBytes == null && !thumbUri.isNullOrBlank()) {
                    photoBytes = runCatching {
                        appContext.contentResolver.openInputStream(Uri.parse(thumbUri))?.use { stream ->
                            BitmapFactory.decodeStream(stream)?.let { CallNotificationExtractor.compressBitmapToPng(it) }
                        }
                    }.getOrNull()
                }
                ContactLookupResult(name, photoBytes)
            } ?: ContactLookupResult(null, null)
        }.getOrDefault(ContactLookupResult(null, null))
    }

    private fun scheduleCallLogNumberRetry(
        minTs: Long,
        delayMs: Long,
        attempt: Int,
        onResult: (String?) -> Unit,
    ) {
        val exec = runCatching { ensureExecutor() }.getOrNull() ?: return
        runCatching {
            exec.schedule(
                {
                    val num = readLatestIncomingNumberFromCallLog(minTs)
                    if (!num.isNullOrBlank() || attempt >= 3) {
                        onResult(num)
                    } else {
                        scheduleCallLogNumberRetry(minTs, delayMs = 900L, attempt = attempt + 1, onResult = onResult)
                    }
                },
                delayMs,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun readLatestIncomingNumberFromCallLog(minTimestampMs: Long? = null): String? {
        if (!granted(Manifest.permission.READ_CALL_LOG)) return null
        val selection = minTimestampMs?.let { "${CallLog.Calls.DATE} >= ?" }
        val args = minTimestampMs?.let { arrayOf(it.toString()) }
        return runCatching {
            appContext.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
                selection,
                args,
                "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val t = c.getInt(1)
                    if (t == CallLog.Calls.INCOMING_TYPE || t == CallLog.Calls.MISSED_TYPE || t == CallLog.Calls.REJECTED_TYPE) {
                        val n = c.getString(0)?.takeIf { it.isNotBlank() }
                        if (n != null) return@use n
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun registerSmsSentReceiver() {
        if (smsSentReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val recipient = intent.getStringExtra("recipient").orEmpty()
                val label = when (resultCode) {
                    Activity.RESULT_OK -> "sent OK"
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "failed (NO_SERVICE)"
                    else -> "status=$resultCode"
                }
                RideStateStore.log("SYS", "Auto-SMS to $recipient: $label")
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(ACTION_SMS_SENT),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            smsSentReceiver = receiver
        }
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val DEFAULT_AUTO_SMS = "Riding my Jupiter 125 right now — I'll call you back shortly."
        private const val SMS_DEDUPE_WINDOW_MS = 15_000L
        private const val ACTION_SMS_SENT = "dev.jupiter.xonnect.SMS_SENT"
    }
}
