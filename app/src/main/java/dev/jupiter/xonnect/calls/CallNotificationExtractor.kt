package dev.jupiter.xonnect.calls

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import java.io.ByteArrayOutputStream

data class ExtractedCallNotification(
    val packageName: String,
    val appLabel: String,
    val isRinging: Boolean,
    val isOngoingActive: Boolean,
    val isExplicitCategoryCall: Boolean,
    val callerName: String?,
    val phoneNumber: String?,
    val photoPngBytes: ByteArray?,
    val actions: CallNotificationActions,
    val rawTitle: String?,
    val rawText: String?,
    val rawSubText: String?,
)

/**
 * Extracts caller identity (name, phone number, profile avatar bitmap from `Person.icon`
 * or `getLargeIcon()`), ringing vs ongoing CallStyle state, and Answer/Decline/HangUp actions.
 */
object CallNotificationExtractor {

    private const val CALL_TYPE_INCOMING = 1
    private const val CALL_TYPE_ONGOING = 2
    private const val FLAG_FULL_SCREEN_DENIED = 0x4000

    fun extract(context: Context, sbn: StatusBarNotification): ExtractedCallNotification? {
        val n = sbn.notification ?: return null
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()

        val actions = extractActions(n)
        val hasCallActions = actions.hasAny()
        val isOngoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val callType = extras.getInt("android.callType", -1)

        val ok = isIncomingOrActiveCallNotification(
            packageName = sbn.packageName,
            category = n.category,
            channelId = n.channelId,
            callType = callType,
            isOngoing = isOngoing,
            hasFullScreenIntent = n.fullScreenIntent != null,
            hasFullScreenDenied = (n.flags and FLAG_FULL_SCREEN_DENIED) != 0,
            hasCallActions = hasCallActions,
            title = title,
            text = text,
            subText = subText,
        )
        if (!ok) return null

        val callPerson = BundleCompat.getParcelable(extras, Notification.EXTRA_CALL_PERSON, Person::class.java)
            ?: extras.getParcelableArrayList<Person>("android.people.list")?.firstOrNull()
        val personName = callPerson?.name?.toString()?.trim()?.takeIf {
            it.isNotBlank() && !CallerTextSanitizer.isGenericCallPlaceholder(it)
        }
        val personTel = callPerson?.uri?.let { rawUri ->
            runCatching { Uri.parse(rawUri).schemeSpecificPart }.getOrNull()
        }

        @Suppress("DEPRECATION")
        val incomingAddressRaw = extras.get("android.telecom.extra.INCOMING_CALL_ADDRESS")
        val incomingAddress = (incomingAddressRaw as? Uri)?.schemeSpecificPart
            ?: incomingAddressRaw as? String

        val phoneNumber = CallerTextSanitizer.extractPhoneNumber(
            incomingAddress,
            personTel,
            text,
            title,
            subText,
        )

        val cleanTitle = title?.let(CallerTextSanitizer::stripBidi)
            ?.takeIf { it.isNotBlank() && !CallerTextSanitizer.isGenericCallPlaceholder(it) }
        val cleanTextName = text?.let(CallerTextSanitizer::stripBidi)
            ?.takeIf {
                it.isNotBlank() &&
                    !CallerTextSanitizer.isGenericCallPlaceholder(it) &&
                    CallerTextSanitizer.extractPhoneNumber(it) == null
            }
        val resolvedName = personName
            ?: cleanTitle?.takeIf { CallerTextSanitizer.extractPhoneNumber(it) == null }
            ?: cleanTextName

        val photoPng = extractAvatarPng(context, callPerson?.icon, n)

        val ringing = isRingingNotification(
            callType = callType,
            hasFullScreenIntent = n.fullScreenIntent != null,
            hasFullScreenDenied = (n.flags and FLAG_FULL_SCREEN_DENIED) != 0,
            actions = actions,
            combinedText = listOfNotNull(title, text, subText).joinToString(" ").lowercase(),
        )
        val ongoingActive = !ringing && (
            callType == CALL_TYPE_ONGOING ||
                actions.hangUpIntent != null ||
                extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) ||
                isOngoing
            )

        return ExtractedCallNotification(
            packageName = sbn.packageName,
            appLabel = appLabelForPackage(sbn.packageName),
            isRinging = ringing,
            isOngoingActive = ongoingActive,
            isExplicitCategoryCall = n.category == Notification.CATEGORY_CALL,
            callerName = resolvedName,
            phoneNumber = phoneNumber,
            photoPngBytes = photoPng,
            actions = actions,
            rawTitle = title,
            rawText = text,
            rawSubText = subText,
        )
    }

    private fun extractActions(notif: Notification): CallNotificationActions {
        val extras = notif.extras
        var answer = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_ANSWER_INTENT, PendingIntent::class.java)
        }
        var decline = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_DECLINE_INTENT, PendingIntent::class.java)
        }
        var hangUp = extras?.let {
            BundleCompat.getParcelable(it, Notification.EXTRA_HANG_UP_INTENT, PendingIntent::class.java)
        }

        notif.actions?.forEach { action ->
            val label = action.title?.toString()?.trim()?.lowercase().orEmpty()
            val intent = action.actionIntent ?: return@forEach
            when {
                answer == null && ("answer" in label || "accept" in label || "pick" in label) ->
                    answer = intent
                decline == null && ("decline" in label || "reject" in label || "dismiss" in label) ->
                    decline = intent
                hangUp == null && ("hang up" in label || "hangup" in label || "end call" in label || label == "end" || "disconnect" in label) ->
                    hangUp = intent
            }
        }
        return CallNotificationActions(answerIntent = answer, declineIntent = decline, hangUpIntent = hangUp)
    }

    private fun extractAvatarPng(context: Context, personIcon: Icon?, notif: Notification): ByteArray? {
        val icon = personIcon ?: notif.getLargeIcon()
        val drawable = icon?.let { runCatching { it.loadDrawable(context) }.getOrNull() }
        val bmp: Bitmap? = when {
            drawable is BitmapDrawable -> drawable.bitmap
            drawable != null -> {
                val w = drawable.intrinsicWidth.coerceIn(32, 160)
                val h = drawable.intrinsicHeight.coerceIn(32, 160)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    drawable.setBounds(0, 0, w, h)
                    drawable.draw(Canvas(it))
                }
            }
            else -> {
                @Suppress("DEPRECATION")
                notif.extras?.getParcelable(Notification.EXTRA_LARGE_ICON)
            }
        }
        bmp ?: return null
        return compressBitmapToPng(bmp)
    }

    internal fun compressBitmapToPng(raw: Bitmap, maxDim: Int = 128): ByteArray? = runCatching {
        val soft = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && raw.config == Bitmap.Config.HARDWARE) {
            raw.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            raw
        }
        val scaled = if (soft.width > maxDim || soft.height > maxDim) {
            Bitmap.createScaledBitmap(soft, maxDim, maxDim, true)
        } else {
            soft
        }
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 90, baos)
        if (scaled !== raw && scaled !== soft) scaled.recycle()
        if (soft !== raw) soft.recycle()
        baos.toByteArray()
    }.getOrNull()

    fun isRingingNotification(
        callType: Int,
        hasFullScreenIntent: Boolean,
        hasFullScreenDenied: Boolean,
        actions: CallNotificationActions,
        combinedText: String,
    ): Boolean {
        if (callType > 0) return callType == CALL_TYPE_INCOMING
        if (actions.answerIntent != null) return true
        if (actions.hangUpIntent != null && actions.declineIntent == null) return false
        if ("calling..." in combinedText || "dialing" in combinedText || "outgoing" in combinedText) return false
        return hasFullScreenIntent || hasFullScreenDenied || "incoming" in combinedText
    }

    fun isIncomingOrActiveCallNotification(
        packageName: String,
        category: String?,
        channelId: String?,
        callType: Int = -1,
        isOngoing: Boolean,
        hasFullScreenIntent: Boolean,
        hasFullScreenDenied: Boolean = false,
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

        if (cat == "call" || callType > 0) return true
        if (packageName !in DIALER_PACKAGES) return false

        if (packageName == "com.truecaller") {
            return (hasCallActions || hasFullScreenIntent || hasFullScreenDenied) &&
                (chan.isEmpty() || "call" in chan || "ring" in chan)
        }

        return hasCallActions || hasFullScreenIntent || hasFullScreenDenied || isOngoing
    }

    fun appLabelForPackage(pkg: String): String = when (pkg) {
        "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
        "org.telegram.messenger", "org.telegram.messenger.web" -> "Telegram"
        "com.google.android.apps.tachyon" -> "Google Meet"
        "com.google.android.dialer", "com.samsung.android.incallui", "com.samsung.android.dialer",
        "com.android.incallui", "com.android.server.telecom" -> "Phone"
        "com.truecaller" -> "Truecaller"
        else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    val DIALER_PACKAGES = setOf(
        "com.google.android.dialer",
        "com.samsung.android.incallui",
        "com.samsung.android.dialer",
        "com.android.incallui",
        "com.android.server.telecom",
        "com.truecaller",
    )

    private val NON_CALL_CATEGORIES = setOf(
        "msg", "email", "social", "promo", "recommendation", "status",
        "transport", "progress", "service", "sys", "alarm", "event", "reminder", "err",
    )

    private val NON_RINGING_CHANNEL_MARKERS = listOf(
        "sms", "mms", "msg", "message", "chat", "unread", "inbox", "nudge",
        "otp", "promo", "missed", "blocked", "voicemail", "recorded", "backup", "profile", "spam",
    )

    private val NON_RINGING_TEXT_MARKERS = listOf(
        "missed call", "missed voice", "missed video", "caller id active",
        "blocked call", "voicemail", "new message", "unread message", "unread chat", "spam sms",
    )
}
