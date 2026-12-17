package dev.jupiter.xonnect.calls

import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.protocol.OutboundPacketId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallControlTests {

    @Test
    fun `caller text sanitizer strips bidi markers, +91 prefix, and detects generic placeholders`() {
        val raw = "\u202A+91 98765-43210\u202C"
        assertEquals("+919876543210", CallerTextSanitizer.extractPhoneNumber(raw))
        assertEquals("+919876543210", CallerTextSanitizer.normalizeDialNumber(" +91 98765-43210 "))
        assertEquals("09876543210", CallerTextSanitizer.normalizeDialNumber("098765 43210"))
        assertEquals("98765-43210", CallerTextSanitizer.formatForCluster(raw))
        assertNull(CallerTextSanitizer.extractPhoneNumber("No digits here"))

        assertTrue(CallerTextSanitizer.isGenericCallPlaceholder("Incoming call"))
        assertTrue(CallerTextSanitizer.isGenericCallPlaceholder("Incoming voice call"))
        assertTrue(CallerTextSanitizer.isGenericCallPlaceholder("Wi-Fi calling"))
        assertFalse(CallerTextSanitizer.isGenericCallPlaceholder("Rohan Sharma"))
    }

    @Test
    fun `clusterDisplayLabel never lets generic title override resolved phone number`() {
        val infoWithNumber = IncomingCallInfo(
            phase = CallPhase.RINGING,
            phoneNumber = "+919876543210",
            contactName = "Incoming Call",
        )
        assertEquals("9876543210", infoWithNumber.clusterDisplayLabel())

        val infoWithContact = IncomingCallInfo(
            phase = CallPhase.RINGING,
            phoneNumber = "+919876543210",
            contactName = "Mom",
        )
        assertEquals("Mom", infoWithContact.clusterDisplayLabel())
    }

    @Test
    fun `jupiterCaller0x43 and clearCaller0x43 build valid 20-byte frames`() {
        val frame = JupiterFrameBuilder.jupiterCaller0x43("+91 Rohan Sharma")
        assertEquals(20, frame.size)
        assertEquals(OutboundPacketId.START_PHONE, frame[0].toInt() and 0xFF)
        assertEquals(OutboundPacketId.CALLER_INFO, frame[1].toInt() and 0xFF)
        assertEquals(0xFF, frame[19].toInt() and 0xFF)
        val payload = frame.copyOfRange(2, 19).toString(Charsets.UTF_8).trimEnd('\u0000')
        assertEquals("Rohan Sharma", payload)

        val clear = JupiterFrameBuilder.clearCaller0x43()
        assertEquals(20, clear.size)
        assertEquals(OutboundPacketId.CALLER_INFO, clear[1].toInt() and 0xFF)
        assertEquals(0, clear[2].toInt() and 0xFF)
        assertEquals(0xFF, clear[19].toInt() and 0xFF)
    }

    @Test
    fun `call notification extractor distinguishes calls from SMS, missed, and outgoing notifications`() {
        assertFalse(
            CallNotificationExtractor.isIncomingOrActiveCallNotification(
                packageName = "com.truecaller",
                category = "msg",
                channelId = "non_spam_sms_v2",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "HDFC Bank",
                text = "Your OTP is 482910",
                subText = "SMS",
            ),
        )
        assertFalse(
            CallNotificationExtractor.isIncomingOrActiveCallNotification(
                packageName = "com.samsung.android.dialer",
                category = null,
                channelId = "missed_calls",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "Missed call",
                text = "+91 98765 43210",
                subText = null,
            ),
        )
        assertTrue(
            CallNotificationExtractor.isIncomingOrActiveCallNotification(
                packageName = "com.samsung.android.incallui",
                category = "call",
                channelId = "call_ongoing",
                callType = 1,
                isOngoing = true,
                hasFullScreenIntent = true,
                hasCallActions = true,
                title = "+91 98765 43210",
                text = "Incoming call",
                subText = null,
            ),
        )
        assertTrue(
            CallNotificationExtractor.isRingingNotification(
                callType = 1,
                hasFullScreenIntent = false,
                hasFullScreenDenied = true,
                actions = CallNotificationActions(),
                combinedText = "whatsapp voice call",
            ),
        )
        assertFalse(
            CallNotificationExtractor.isRingingNotification(
                callType = 2,
                hasFullScreenIntent = false,
                hasFullScreenDenied = false,
                actions = CallNotificationActions(),
                combinedText = "ongoing call",
            ),
        )
    }
}
