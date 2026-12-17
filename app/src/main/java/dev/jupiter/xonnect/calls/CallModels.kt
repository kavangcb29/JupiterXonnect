package dev.jupiter.xonnect.calls

import android.app.PendingIntent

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
    val photoPngBytes: ByteArray? = null,
    val appLabel: String = "",
    val source: String = "",
    val updatedAtMs: Long = 0L,
    val lastAutoSmsNumber: String? = null,
    val lastAutoSmsText: String? = null,
    val lastAutoSmsAtMs: Long? = null,
) {
    fun clusterDisplayLabel(): String {
        val raw = contactName
            ?.takeIf { it.isNotBlank() && !CallerTextSanitizer.isGenericCallPlaceholder(it) }
            ?: phoneNumber.takeIf { it.isNotBlank() }
            ?: "Incoming Call"
        return CallerTextSanitizer.formatForCluster(raw)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IncomingCallInfo) return false
        return phase == other.phase &&
            phoneNumber == other.phoneNumber &&
            contactName == other.contactName &&
            photoPngBytes.contentEquals(other.photoPngBytes) &&
            appLabel == other.appLabel &&
            source == other.source &&
            updatedAtMs == other.updatedAtMs &&
            lastAutoSmsNumber == other.lastAutoSmsNumber &&
            lastAutoSmsText == other.lastAutoSmsText &&
            lastAutoSmsAtMs == other.lastAutoSmsAtMs
    }

    override fun hashCode(): Int {
        var result = phase.hashCode()
        result = 31 * result + phoneNumber.hashCode()
        result = 31 * result + (contactName?.hashCode() ?: 0)
        result = 31 * result + (photoPngBytes?.contentHashCode() ?: 0)
        result = 31 * result + appLabel.hashCode()
        result = 31 * result + source.hashCode()
        result = 31 * result + updatedAtMs.hashCode()
        result = 31 * result + (lastAutoSmsNumber?.hashCode() ?: 0)
        result = 31 * result + (lastAutoSmsText?.hashCode() ?: 0)
        result = 31 * result + (lastAutoSmsAtMs?.hashCode() ?: 0)
        return result
    }
}

object CallerTextSanitizer {
    private val BIDI_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u00A0]")
    private val PHONE_CANDIDATE_REGEX = Regex("""(\+?\d[\d\s\-()]{6,}\d)""")

    private val GENERIC_PLACEHOLDERS = setOf(
        "incoming call",
        "incoming voice call",
        "incoming video call",
        "voice call",
        "video call",
        "phone call",
        "wi-fi calling",
        "wifi calling",
        "ongoing call",
        "ongoing voice call",
        "call in progress",
        "calling",
        "calling...",
        "ringing",
        "unknown",
        "unknown caller",
        "private number",
        "withheld",
        "mobile",
    )

    fun stripBidi(input: String): String = BIDI_REGEX.replace(input, "").trim()

    fun isGenericCallPlaceholder(raw: String?): Boolean {
        val clean = raw?.let(::stripBidi)?.lowercase()?.trim().orEmpty()
        if (clean.isEmpty()) return true
        return clean in GENERIC_PLACEHOLDERS ||
            clean.startsWith("incoming ") && clean.endsWith(" call") ||
            clean.startsWith("ongoing ") && clean.endsWith(" call")
    }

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
