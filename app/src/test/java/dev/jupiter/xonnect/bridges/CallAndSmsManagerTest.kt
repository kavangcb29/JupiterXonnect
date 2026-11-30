package dev.jupiter.xonnect.bridges

import dev.jupiter.xonnect.protocol.JupiterFrameBuilder
import dev.jupiter.xonnect.protocol.OutboundPacketId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAndSmsManagerTest {

    @Test
    fun `caller text sanitizer strips bidi markers and +91 prefix`() {
        val raw = "\u202A+91 98765-43210\u202C"
        assertEquals("+919876543210", CallerTextSanitizer.extractPhoneNumber(raw))
        assertEquals("+919876543210", CallerTextSanitizer.normalizeDialNumber(" +91 98765-43210 "))
        assertEquals("09876543210", CallerTextSanitizer.normalizeDialNumber("098765 43210"))
        assertEquals("98765-43210", CallerTextSanitizer.formatForCluster(raw))
        assertNull(CallerTextSanitizer.extractPhoneNumber("No digits here"))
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
    fun `Truecaller SMS, spam, and Caller ID Active notifications are never treated as incoming calls`() {
        assertFalse(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.truecaller",
                category = "msg",
                channelId = "non_spam_sms_v2-528324925",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "HDFC Bank",
                text = "Your OTP is 482910",
                subText = "SMS",
            )
        )
        assertFalse(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.truecaller",
                category = null,
                channelId = "smart_sms1587217272",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "+91 9876543210",
                text = "Reached office safely",
                subText = null,
            )
        )
        assertFalse(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.truecaller",
                category = null,
                channelId = "caller_id",
                isOngoing = true,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "Caller ID Active",
                text = "Tap to disable",
                subText = null,
            )
        )
        assertFalse(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.samsung.android.dialer",
                category = null,
                channelId = "missed_calls",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "Missed call",
                text = "+91 98765 43210",
                subText = null,
            )
        )
        assertTrue(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.truecaller",
                category = "call",
                channelId = "incoming_calls",
                isOngoing = true,
                hasFullScreenIntent = true,
                hasCallActions = true,
                title = "Rohan Sharma",
                text = "Incoming call",
                subText = null,
            )
        )
        assertTrue(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.samsung.android.incallui",
                category = "call",
                channelId = "call_ongoing",
                isOngoing = true,
                hasFullScreenIntent = true,
                hasCallActions = true,
                title = "+91 98765 43210",
                text = "Incoming call",
                subText = null,
            )
        )
        assertTrue(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.whatsapp",
                category = "call",
                channelId = "voip_notification_3",
                isOngoing = true,
                hasFullScreenIntent = true,
                hasCallActions = true,
                title = "Asha",
                text = "Incoming voice call",
                subText = null,
            )
        )
        assertFalse(
            CallAndSmsManager.isIncomingCallNotification(
                packageName = "com.whatsapp",
                category = "msg",
                channelId = "voip_missed",
                isOngoing = false,
                hasFullScreenIntent = false,
                hasCallActions = false,
                title = "Asha",
                text = "Missed voice call",
                subText = null,
            )
        )
    }
}
