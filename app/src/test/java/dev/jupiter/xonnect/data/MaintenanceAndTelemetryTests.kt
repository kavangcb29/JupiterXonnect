package dev.jupiter.xonnect.data

import android.telephony.TelephonyManager
import dev.jupiter.xonnect.service.PhoneStatusTelemetryProvider
import dev.jupiter.xonnect.state.BridgeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MaintenanceAndTelemetryTests {

    @Test
    fun `MaintenanceReminderScheduler computes odometer, service date, insurance, and PUC urgencies`() {
        val dayMs = 86_400_000L
        val nowMs = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2026-12-17 10:00")!!.time
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val inThreeDays = fmt.format(Date(nowMs + 3 * dayMs))
        val twoDaysAgo = fmt.format(Date(nowMs - 2 * dayMs))
        val inThirtyDays = fmt.format(Date(nowMs + 30 * dayMs))

        val settings = BridgeSettings(
            lastServiceOdoKm = 6000.0,
            serviceIntervalKm = 3000, // due at 9000 km
            nextServiceDate = inThreeDays,
            insuranceExpiry = twoDaysAgo,
            pucExpiry = inThirtyDays,
        )

        val overview = MaintenanceReminderScheduler.computeOverview(
            settings = settings,
            currentOdoKm = 8750.0, // 250 km left <= 500 km threshold
            ecuServiceDue = false,
            nowMs = nowMs,
        )

        assertEquals(ReminderUrgency.DUE_SOON, overview.serviceKmStatus.urgency)
        assertTrue(overview.serviceKmStatus.subtitle.contains("250 km left"))

        assertNotNull(overview.serviceDateStatus)
        assertEquals(ReminderUrgency.DUE_SOON, overview.serviceDateStatus!!.urgency)

        assertEquals(ReminderUrgency.OVERDUE, overview.insuranceStatus.urgency)
        assertTrue(overview.insuranceStatus.title.contains("Expired"))

        assertEquals(ReminderUrgency.NORMAL, overview.pucStatus.urgency)
        assertTrue(overview.pucStatus.title.contains("Valid"))
    }

    @Test
    fun `PhoneStatusTelemetryProvider maps Android network types to TVS cluster codes 0-3-4-5`() {
        assertEquals(3, PhoneStatusTelemetryProvider.mapTelephonyNetworkType(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals(3, PhoneStatusTelemetryProvider.mapTelephonyNetworkType(TelephonyManager.NETWORK_TYPE_HSPA))
        assertEquals(4, PhoneStatusTelemetryProvider.mapTelephonyNetworkType(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals(5, PhoneStatusTelemetryProvider.mapTelephonyNetworkType(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals(0, PhoneStatusTelemetryProvider.mapTelephonyNetworkType(TelephonyManager.NETWORK_TYPE_UNKNOWN))

        assertEquals("Clear", PhoneStatusTelemetryProvider.mapWmoWeatherLabel(0))
        assertEquals("Rain", PhoneStatusTelemetryProvider.mapWmoWeatherLabel(61))
        assertEquals("Storm", PhoneStatusTelemetryProvider.mapWmoWeatherLabel(95))
    }
}
