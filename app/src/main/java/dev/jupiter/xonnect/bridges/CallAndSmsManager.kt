package dev.jupiter.xonnect.bridges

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
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.TelecomManager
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

enum class CallPhase {
    IDLE,
    RINGING,
    ACTIVE,
}

data class CallNotificationActions(
    val answerIntent: PendingIntent? = null,
    val declineIntent: PendingIntent? = null,
    val hangUpIntent: PendingIntent? = null,
) {
    fun hasAny(): Boolean = answerIntent != null || declineIntent != null || hangUpIntent != null
}

data class IncomingCallInfo(
    val phase: CallPhase = CallPhase.IDLE,
    val phoneNumber: String = "",
    val contactName: String? = null,
    val source: String = "",
    val updatedAtMs: Long = 0L,
    val lastAutoSmsNumber: String? = null,
    val lastAutoSmsText: String? = null,
    val lastAutoSmsAtMs: Long? = null,
) {
    fun clusterDisplayLabel(): String {
        val raw = contactName?.takeIf { it.isNotBlank() }
            ?: phoneNumber.takeIf { it.isNotBlank() }
            ?: "Incoming Call"
        return CallerTextSanitizer.formatForCluster(raw)
    }
}

object CallerTextSanitizer {
    private val BIDI_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u00A0]")
    private val PHONE_CANDIDATE_REGEX = Regex("""(\+?\d[\d\s\-()]{6,}\d)""")

    fun stripBidi(input: String): String = BIDI_REGEX.replace(input, "").trim()

    fun extractPhoneNumber(vararg candidates: String?): String? {
        for (raw in candidates) {
            if (raw.isNullOrBlank()) continue
            val clean = stripBidi(raw)
            val match = PHONE_CANDIDATE_REGEX.find(clean)?.value ?: continue
            val compact = normalizeDialNumber(match)
            if (compact.length >= 7) return compact
        }
        return null
    }

    fun normalizeDialNumber(raw: String): String {
        val clean = stripBidi(raw)
        val hasPlus = clean.startsWith("+")
        val digits = clean.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        return if (hasPlus) "+$digits" else digits
    }

    fun formatForCluster(raw: String): String {
        val stripped = stripBidi(raw).removePrefix("+91").trim()
        return stripped.ifBlank { "Incoming Call" }
    }
}

/**
 * Handles incoming caller identification, handlebar switch Call Accept/Reject/Reject+SMS
 * via `TelecomManager` + `SmsManager`, and dialer notification fallback.
 *
 * Clean-room implementation for JupiterXonnect (handlebar call control & quick auto-SMS UX
 * inspired by `aiyu-ayaan/RideLink`, built independently on standard Android Telecom/SMS APIs
 * and TVS `JUPITER_U566` switch codes `0x10[12] = 1/2/3`).
 */
class CallAndSmsManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val telephony = appContext.getSystemService(TelephonyManager::class.java)
    private val telecom = appContext.getSystemService(TelecomManager::class.java)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val subscriptionManager = appContext.getSystemService(SubscriptionManager::class.java)
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

    private var registeredCallback: TelephonyCallback? = null
    private var phoneStateReceiver: BroadcastReceiver? = null
    private var smsSentReceiver: BroadcastReceiver? = null

    @Volatile
    private var lastKnownNumber: String = ""

    @Volatile
    private var lastKnownContact: String? = null

    @Volatile
    private var lastSmsSentTo: String = ""

    @Volatile
    private var lastSmsSentAtMs: Long = 0L

    @Volatile
    private var ringStartedAtMs: Long = 0L

    @Volatile
    private var smsSentThisCall: Boolean = false

    @Volatile
    private var activeNotifActions: CallNotificationActions? = null

    fun start() {
        registerSmsSentReceiver()

        val tm = telephony ?: return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        if (registeredCallback == null) {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleCallStateChanged(state, incomingNumber = null)
                }
            }
            runCatching {
                tm.registerTelephonyCallback(executor, cb)
                registeredCallback = cb
                RideStateStore.log("SYS", "Call listener registered (TelephonyCallback)")
            }.onFailure {
                RideStateStore.log("SYS", "Call listener init failed: ${it.message}")
            }
        }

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
                    executor.execute {
                        handleCallStateChanged(mapped, numberExtra)
                    }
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
                RideStateStore.log("SYS", "Phone-state broadcast receiver registered (caller ID ready)")
            }.onFailure {
                RideStateStore.log("SYS", "Phone-state broadcast receiver init failed: ${it.message}")
            }
        }
    }

    private fun registerSmsSentReceiver() {
        if (smsSentReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val recipient = intent.getStringExtra("recipient").orEmpty()
                val label = when (resultCode) {
                    Activity.RESULT_OK -> "delivered to radio (RESULT_OK)"
                    SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "failed: GENERIC_FAILURE (check SIM balance/default SMS SIM)"
                    SmsManager.RESULT_ERROR_RADIO_OFF -> "failed: RADIO_OFF"
                    SmsManager.RESULT_ERROR_NULL_PDU -> "failed: NULL_PDU"
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "failed: NO_SERVICE"
                    SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "failed: LIMIT_EXCEEDED"
                    else -> "status code $resultCode"
                }
                RideStateStore.log("SYS", "Quick Auto-SMS carrier status ($recipient): $label")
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

    fun stop() {
        registeredCallback?.let { cb ->
            runCatching { telephony?.unregisterTelephonyCallback(cb) }
        }
        registeredCallback = null
        phoneStateReceiver?.let { r ->
            runCatching { appContext.unregisterReceiver(r) }
        }
        phoneStateReceiver = null
        smsSentReceiver?.let { r ->
            runCatching { appContext.unregisterReceiver(r) }
        }
        smsSentReceiver = null
    }

    fun onDialerNotificationPosted(
        title: String?,
        text: String?,
        subText: String?,
        isExplicitCategoryCall: Boolean = true,
        hasCallActions: Boolean = false,
        actions: CallNotificationActions? = null,
    ) {
        val cleanTitle = CallerTextSanitizer.stripBidi(title.orEmpty())
        val extractedNum = CallerTextSanitizer.extractPhoneNumber(text, title, subText).orEmpty()
        val contact = when {
            extractedNum.isNotBlank() -> lookupContactName(extractedNum)
                ?: cleanTitle.takeIf { it.isNotBlank() && CallerTextSanitizer.extractPhoneNumber(it) == null }
            cleanTitle.isNotBlank() -> cleanTitle
            else -> null
        }

        val livePhoneState = readLivePhoneState()
        val effectiveHasActions = hasCallActions || (actions?.hasAny() == true)
        // When Cellular telephony is IDLE, never treat a non-actionable / non-CALL notification (e.g. Truecaller SMS)
        // as an incoming call; VoIP calls (WhatsApp/Meet) still pass via CATEGORY_CALL + call actions.
        if (livePhoneState == TelephonyManager.CALL_STATE_IDLE && (!isExplicitCategoryCall || !effectiveHasActions)) {
            return
        }

        if (actions != null && actions.hasAny()) {
            activeNotifActions = actions
        }

        if (extractedNum.isNotBlank()) lastKnownNumber = extractedNum
        if (!contact.isNullOrBlank()) lastKnownContact = contact

        val now = System.currentTimeMillis()
        val cur = RideStateStore.state.value.incomingCall
        val isOngoingActiveNotif = actions != null &&
            actions.hangUpIntent != null &&
            actions.answerIntent == null &&
            actions.declineIntent == null
        when {
            isOngoingActiveNotif -> {
                if (cur.phase != CallPhase.ACTIVE || cur.contactName.isNullOrBlank()) {
                    RideStateStore.updateIncomingCall(
                        cur.copy(
                            phase = CallPhase.ACTIVE,
                            phoneNumber = lastKnownNumber.ifBlank { cur.phoneNumber },
                            contactName = lastKnownContact ?: cur.contactName,
                            source = if (cur.source.isNotBlank() && cur.source != "Simulated Call") cur.source else "Dialer Notification",
                            updatedAtMs = now,
                        )
                    )
                }
            }
            cur.phase != CallPhase.ACTIVE || actions?.answerIntent != null -> {
                val wasIdle = cur.phase == CallPhase.IDLE
                RideStateStore.updateIncomingCall(
                    cur.copy(
                        phase = CallPhase.RINGING,
                        phoneNumber = lastKnownNumber,
                        contactName = lastKnownContact,
                        source = "Dialer Notification",
                        updatedAtMs = now,
                    )
                )
                if (wasIdle && livePhoneState == TelephonyManager.CALL_STATE_IDLE) {
                    val label = lastKnownContact ?: lastKnownNumber.ifBlank { "VoIP Call" }
                    RideStateStore.log("SYS", "Incoming VoIP/call notification ringing: $label")
                }
            }
        }
    }

    fun onDialerNotificationRemoved() {
        val cur = RideStateStore.state.value.incomingCall
        if (cur.phase == CallPhase.IDLE || cur.source == "Simulated Call") return
        val liveState = readLivePhoneState()
        // On Android 15+, heads-up notification swipe/update shouldn't clear an active cellular call.
        if (liveState != null && liveState != TelephonyManager.CALL_STATE_IDLE) return
        activeNotifActions = null
        if (cur.source == "Dialer Notification") {
            RideStateStore.updateIncomingCall(
                cur.copy(
                    phase = CallPhase.IDLE,
                    updatedAtMs = System.currentTimeMillis(),
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleCallStateChanged(state: Int, incomingNumber: String? = null) {
        val cur = RideStateStore.state.value.incomingCall
        val now = System.currentTimeMillis()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                val isFreshRing = cur.phase != CallPhase.RINGING
                if (isFreshRing) {
                    lastKnownNumber = ""
                    lastKnownContact = null
                    ringStartedAtMs = now
                    smsSentThisCall = false
                }
                val fromExtra = incomingNumber?.let { CallerTextSanitizer.normalizeDialNumber(it) }
                    ?.takeIf { it.length >= 7 }
                val minTs = (ringStartedAtMs.takeIf { it > 0L } ?: now) - 5_000L
                val number = fromExtra
                    ?: lastKnownNumber.ifBlank { readLatestIncomingNumberFromCallLog(minTimestampMs = minTs).orEmpty() }
                val numberChanged = number.isNotBlank() && number != lastKnownNumber
                if (number.isNotBlank()) lastKnownNumber = number
                val contact = lastKnownContact ?: if (number.isNotBlank()) lookupContactName(number) else null
                if (!contact.isNullOrBlank()) lastKnownContact = contact

                RideStateStore.updateIncomingCall(
                    cur.copy(
                        phase = CallPhase.RINGING,
                        phoneNumber = lastKnownNumber,
                        contactName = lastKnownContact,
                        source = if (!fromExtra.isNullOrBlank()) "Phone State" else "Telephony Ring",
                        updatedAtMs = now,
                    )
                )
                if (isFreshRing || numberChanged) {
                    val label = lastKnownContact ?: lastKnownNumber.ifBlank { "Unknown" }
                    RideStateStore.log("SYS", "Incoming call ringing: $label")
                }
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (cur.phase != CallPhase.ACTIVE) {
                    RideStateStore.updateIncomingCall(
                        cur.copy(
                            phase = CallPhase.ACTIVE,
                            updatedAtMs = now,
                        )
                    )
                }
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                activeNotifActions = null
                if (cur.phase == CallPhase.IDLE) return
                val wasRinging = cur.phase == CallPhase.RINGING
                val ringStartSnapshot = if (ringStartedAtMs > 0L) ringStartedAtMs else now
                val numberSnapshot = lastKnownNumber
                val s = RideStateStore.state.value.settings
                RideStateStore.updateIncomingCall(
                    cur.copy(
                        phase = CallPhase.IDLE,
                        updatedAtMs = now,
                    )
                )
                ringStartedAtMs = 0L

                if (wasRinging && !smsSentThisCall && s.autoSmsOnMissedCall && s.quickAutoSmsEnabled) {
                    if (numberSnapshot.isNotBlank()) {
                        sendQuickAutoSms(reason = "Missed Call Auto-SMS", overrideRecipient = numberSnapshot)
                    } else {
                        executor.schedule(
                            {
                                if (!smsSentThisCall) {
                                    val logged = readLatestIncomingNumberFromCallLog(
                                        minTimestampMs = ringStartSnapshot - 5_000L,
                                    )
                                    if (!logged.isNullOrBlank()) {
                                        lastKnownNumber = logged
                                        sendQuickAutoSms(reason = "Missed Call Auto-SMS", overrideRecipient = logged)
                                    } else {
                                        RideStateStore.log(
                                            "SYS",
                                            "Missed Call Auto-SMS skipped: caller number unavailable in CallLog",
                                        )
                                    }
                                }
                            },
                            700L,
                            TimeUnit.MILLISECONDS,
                        )
                    }
                }
            }
        }
    }

    private fun readLivePhoneState(): Int? {
        val canReadPhone = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (!canReadPhone) return null
        @Suppress("DEPRECATION")
        return runCatching { telephony?.callState }.getOrNull()
    }

    private fun sendCallPendingIntent(intent: PendingIntent?, label: String): Boolean {
        intent ?: return false
        val opts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                    .toBundle()
            }.getOrNull()
        } else {
            null
        }
        return runCatching {
            if (opts != null) {
                intent.send(appContext, 0, null, null, null, null, opts)
            } else {
                intent.send()
            }
            RideStateStore.log("SYS", "$label via notification PendingIntent")
            true
        }.getOrElse { firstErr ->
            runCatching {
                intent.send()
                RideStateStore.log("SYS", "$label via notification PendingIntent")
                true
            }.getOrElse { secondErr ->
                RideStateStore.log("SYS", "$label PendingIntent failed (${secondErr.message ?: firstErr.message})")
                false
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun acceptCall(): Boolean {
        val cur = RideStateStore.state.value.incomingCall
        if (cur.source == "Simulated Call" && cur.phase == CallPhase.RINGING) {
            RideStateStore.updateIncomingCall(
                cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis())
            )
            RideStateStore.log("SYS", "Accepted simulated call (${cur.clusterDisplayLabel()})")
            return true
        }

        val livePhoneState = readLivePhoneState()
        val tm = telecom
        val canAnswer = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        val actions = activeNotifActions

        // VoIP calls (WhatsApp/Meet/Telegram) leave Cellular TelephonyManager in IDLE;
        // answer via CallStyle EXTRA_ANSWER_INTENT / Answer action first.
        if (livePhoneState != TelephonyManager.CALL_STATE_RINGING &&
            sendCallPendingIntent(actions?.answerIntent, "Accepted VoIP/dialer call")
        ) {
            if (cur.phase == CallPhase.RINGING) {
                RideStateStore.updateIncomingCall(
                    cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis())
                )
            }
            return true
        }

        if (tm != null && canAnswer) {
            val telecomAccepted = runCatching {
                @Suppress("DEPRECATION")
                tm.acceptRingingCall()
                RideStateStore.log("SYS", "Accepted call via TelecomManager")
                true
            }.getOrElse {
                RideStateStore.log("SYS", "TelecomManager acceptCall failed (${it.message})")
                false
            }
            if (telecomAccepted) return true
        } else {
            RideStateStore.log("SYS", "Accept Call permission missing or Telecom unavailable")
        }

        if (sendCallPendingIntent(actions?.answerIntent, "Accepted call fallback")) {
            if (cur.phase == CallPhase.RINGING) {
                RideStateStore.updateIncomingCall(
                    cur.copy(phase = CallPhase.ACTIVE, updatedAtMs = System.currentTimeMillis())
                )
            }
            return true
        }

        return dispatchHeadsetHook("Accept Call fallback")
    }

    private fun dispatchHeadsetHook(label: String): Boolean {
        val am = audioManager ?: return false
        return runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK))
            RideStateStore.log("SYS", "Dispatched KEYCODE_HEADSETHOOK ($label)")
            true
        }.getOrDefault(false)
    }

    private fun resolveEndCallIntent(
        phase: CallPhase,
        actions: CallNotificationActions?,
    ): PendingIntent? = if (phase == CallPhase.ACTIVE) {
        actions?.hangUpIntent ?: actions?.declineIntent
    } else {
        actions?.declineIntent ?: actions?.hangUpIntent
    }

    private fun tryEndViaNotification(
        cur: IncomingCallInfo,
        actions: CallNotificationActions?,
        label: String,
    ): Boolean {
        val intent = resolveEndCallIntent(cur.phase, actions)
        if (!sendCallPendingIntent(intent, label)) return false
        activeNotifActions = null
        if (cur.source == "Dialer Notification") {
            RideStateStore.updateIncomingCall(
                cur.copy(phase = CallPhase.IDLE, updatedAtMs = System.currentTimeMillis())
            )
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun rejectCall(sendAutoSms: Boolean): Boolean {
        val cur = RideStateStore.state.value.incomingCall
        val isSimulated = cur.source == "Simulated Call" &&
            (cur.phase == CallPhase.RINGING || cur.phase == CallPhase.ACTIVE)
        val livePhoneState = readLivePhoneState()
        val tm = telecom
        val canAnswer = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        val actions = activeNotifActions

        var endedViaNotif = false
        val ended = when {
            isSimulated -> {
                RideStateStore.updateIncomingCall(
                    cur.copy(phase = CallPhase.IDLE, updatedAtMs = System.currentTimeMillis())
                )
                RideStateStore.log("SYS", "Ended simulated call (${cur.clusterDisplayLabel()})")
                true
            }
            livePhoneState == TelephonyManager.CALL_STATE_IDLE -> {
                // VoIP calls are not managed by Cellular TelecomManager; invoke Decline / HangUp notification intent first.
                endedViaNotif = tryEndViaNotification(cur, actions, "Ended VoIP/dialer call")
                when {
                    endedViaNotif -> true
                    tm != null && canAnswer && runCatching {
                        @Suppress("DEPRECATION")
                        tm.endCall()
                    }.getOrDefault(false) -> {
                        RideStateStore.log("SYS", "Rejected/ended call via TelecomManager")
                        true
                    }
                    else -> dispatchHeadsetHook("Cut Call fallback")
                }
            }
            tm != null && canAnswer -> {
                val tmEnded = runCatching {
                    @Suppress("DEPRECATION")
                    val ok = tm.endCall()
                    if (!ok) {
                        RideStateStore.log("SYS", "TelecomManager.endCall() returned false (no active/ringing Telecom call)")
                    }
                    ok
                }.getOrElse {
                    RideStateStore.log("SYS", "TelecomManager endCall failed: ${it.message}")
                    false
                }
                if (tmEnded) {
                    true
                } else {
                    endedViaNotif = tryEndViaNotification(cur, actions, "Ended call fallback")
                    endedViaNotif || dispatchHeadsetHook("Cut Call fallback")
                }
            }
            else -> {
                endedViaNotif = tryEndViaNotification(cur, actions, "Ended call (no Telecom permission)")
                if (endedViaNotif) {
                    true
                } else {
                    RideStateStore.log("SYS", "Reject Call blocked: grant Call Control permission in Connect tab")
                    dispatchHeadsetHook("Cut Call fallback")
                }
            }
        }

        if (sendAutoSms) {
            val s = RideStateStore.state.value.settings
            if (s.quickAutoSmsEnabled) {
                sendQuickAutoSms(reason = "Handlebar Reject + Auto-SMS")
            } else {
                RideStateStore.log("SYS", "Call rejected (Quick Auto-SMS is disabled in Controls)")
            }
        } else if (ended && !isSimulated && !endedViaNotif && livePhoneState != TelephonyManager.CALL_STATE_IDLE) {
            RideStateStore.log("SYS", "Ended call via TelecomManager")
        }
        return ended
    }

    fun sendQuickAutoSms(
        reason: String,
        overrideRecipient: String? = null,
    ): Boolean {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            RideStateStore.log("SYS", "Quick Auto-SMS skipped ($reason): SEND_SMS permission missing")
            return false
        }

        val recipient = CallerTextSanitizer.normalizeDialNumber(
            overrideRecipient ?: lastKnownNumber.ifBlank { readLatestIncomingNumberFromCallLog().orEmpty() }
        )
        if (recipient.length < 7) {
            RideStateStore.log("SYS", "Quick Auto-SMS skipped ($reason): no caller phone number available")
            return false
        }

        val now = System.currentTimeMillis()
        if (recipient == lastSmsSentTo && now - lastSmsSentAtMs < SMS_DEDUPE_WINDOW_MS) {
            RideStateStore.log("SYS", "Quick Auto-SMS deduplicated for $recipient")
            return false
        }

        val template = RideStateStore.state.value.settings.quickAutoSmsMessage
            .trim()
            .ifBlank { DEFAULT_AUTO_SMS }

        val baseMgr = appContext.getSystemService(SmsManager::class.java)
            ?: @Suppress("DEPRECATION") SmsManager.getDefault()
        val resolvedSubId = resolveActiveSmsSubId()
        val mgr = if (resolvedSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            runCatching { baseMgr.createForSubscriptionId(resolvedSubId) }.getOrDefault(baseMgr)
        } else {
            baseMgr
        }

        return runCatching {
            val sentIntent = PendingIntent.getBroadcast(
                appContext,
                (now and 0x7FFF).toInt(),
                Intent(ACTION_SMS_SENT).apply {
                    setPackage(appContext.packageName)
                    putExtra("recipient", recipient)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val parts = mgr.divideMessage(template)
            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size).apply {
                    repeat(parts.size) { add(sentIntent) }
                }
                mgr.sendMultipartTextMessage(recipient, null, parts, sentIntents, null)
            } else {
                mgr.sendTextMessage(recipient, null, template, sentIntent, null)
            }
            lastSmsSentTo = recipient
            lastSmsSentAtMs = now
            smsSentThisCall = true
            val cur = RideStateStore.state.value.incomingCall
            RideStateStore.updateIncomingCall(
                cur.copy(
                    lastAutoSmsNumber = recipient,
                    lastAutoSmsText = template,
                    lastAutoSmsAtMs = now,
                )
            )
            RideStateStore.log("SYS", "Quick Auto-SMS queued to $recipient (subId=$resolvedSubId, $reason): \"$template\"")
            true
        }.getOrElse {
            RideStateStore.log("SYS", "Quick Auto-SMS failed: ${it.message}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveActiveSmsSubId(): Int {
        val defaultSms = SubscriptionManager.getDefaultSmsSubscriptionId()
        if (SubscriptionManager.isValidSubscriptionId(defaultSms)) return defaultSms
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        return runCatching {
            subscriptionManager?.activeSubscriptionInfoList?.firstOrNull()?.subscriptionId
                ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }.getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
    }

    fun triggerSimulatedCall(name: String = "Rider Contact", number: String = "+919876543210") {
        lastKnownNumber = number
        lastKnownContact = name
        smsSentThisCall = false
        RideStateStore.updateIncomingCall(
            RideStateStore.state.value.incomingCall.copy(
                phase = CallPhase.RINGING,
                phoneNumber = number,
                contactName = name,
                source = "Simulated Call",
                updatedAtMs = System.currentTimeMillis(),
            )
        )
        RideStateStore.log("SYS", "Simulated incoming call: $name ($number)")
    }

    fun clearCallState() {
        RideStateStore.updateIncomingCall(
            RideStateStore.state.value.incomingCall.copy(
                phase = CallPhase.IDLE,
                updatedAtMs = System.currentTimeMillis(),
            )
        )
    }

    private fun lookupContactName(phoneNumber: String): String? {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber))
            appContext.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun readLatestIncomingNumberFromCallLog(minTimestampMs: Long? = null): String? {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CALL_LOG) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val selection = if (minTimestampMs != null) {
            "${android.provider.CallLog.Calls.DATE} >= ?"
        } else {
            null
        }
        val selectionArgs = if (minTimestampMs != null) arrayOf(minTimestampMs.toString()) else null
        return runCatching {
            appContext.contentResolver.query(
                android.provider.CallLog.Calls.CONTENT_URI,
                arrayOf(android.provider.CallLog.Calls.NUMBER, android.provider.CallLog.Calls.TYPE),
                selection,
                selectionArgs,
                "${android.provider.CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getInt(1)
                    if (type == android.provider.CallLog.Calls.INCOMING_TYPE ||
                        type == android.provider.CallLog.Calls.MISSED_TYPE ||
                        type == android.provider.CallLog.Calls.REJECTED_TYPE
                    ) {
                        val num = c.getString(0)?.takeIf { it.isNotBlank() }
                        if (num != null) return@use num
                    }
                }
                null
            }
        }.getOrNull()
    }

    companion object {
        const val DEFAULT_AUTO_SMS = "Riding my Jupiter 125 right now — I'll call you back shortly."
        private const val SMS_DEDUPE_WINDOW_MS = 15_000L
        private const val ACTION_SMS_SENT = "dev.jupiter.xonnect.SMS_SENT"

        val DIALER_PACKAGES = setOf(
            "com.google.android.dialer",
            "com.samsung.android.incallui",
            "com.samsung.android.dialer",
            "com.android.incallui",
            "com.android.server.telecom",
            "com.truecaller",
        )

        private val NON_CALL_CATEGORIES = setOf(
            "msg",
            "email",
            "social",
            "promo",
            "recommendation",
            "status",
            "transport",
            "progress",
            "service",
            "sys",
            "alarm",
            "event",
            "reminder",
            "err",
        )

        private val NON_RINGING_CHANNEL_MARKERS = listOf(
            "sms",
            "mms",
            "msg",
            "message",
            "chat",
            "unread",
            "inbox",
            "nudge",
            "otp",
            "promo",
            "missed",
            "blocked",
            "voicemail",
            "recorded",
            "backup",
            "profile",
            "spam",
        )

        private val NON_RINGING_TEXT_MARKERS = listOf(
            "missed call",
            "missed voice",
            "missed video",
            "caller id active",
            "blocked call",
            "voicemail",
            "new message",
            "unread message",
            "unread chat",
            "spam sms",
        )

        fun isIncomingCallNotification(
            packageName: String,
            category: String?,
            channelId: String?,
            isOngoing: Boolean,
            hasFullScreenIntent: Boolean,
            hasCallActions: Boolean,
            title: String?,
            text: String?,
            subText: String?,
        ): Boolean {
            val cat = category?.trim()?.lowercase().orEmpty()
            if (cat in NON_CALL_CATEGORIES) return false

            val chan = channelId?.trim()?.lowercase().orEmpty()
            if (chan == "caller_id" || NON_RINGING_CHANNEL_MARKERS.any { it in chan }) {
                return false
            }

            val combinedText = listOfNotNull(title, text, subText)
                .joinToString(" ")
                .lowercase()
            if (NON_RINGING_TEXT_MARKERS.any { it in combinedText }) {
                return false
            }

            if (cat == "call") return true
            if (packageName !in DIALER_PACKAGES) return false

            // Dual-role apps like Truecaller also post SMS / OTP / spam alerts.
            // Require real call indicators unless notification explicitly uses CATEGORY_CALL.
            if (packageName == "com.truecaller") {
                return (hasCallActions || hasFullScreenIntent) &&
                    (chan.isEmpty() || "call" in chan || "ring" in chan)
            }

            return hasCallActions || hasFullScreenIntent || isOngoing
        }
    }
}
