package dev.jupiter.xonnect.nav

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.jupiter.xonnect.ble.ScooterCompanionSupport
import dev.jupiter.xonnect.data.MaintenanceReminderScheduler
import dev.jupiter.xonnect.data.ReminderUrgency
import dev.jupiter.xonnect.protocol.ManeuverResolver
import dev.jupiter.xonnect.service.PhoneStatusTelemetryProvider
import dev.jupiter.xonnect.state.BridgeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class NavBitmapAndDeviceAndroidTest {

    private fun appContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun navIconClassifier_detectsClosedAndOpenRingRoundaboutsOnRealAndroidCanvas() {
        val ctx = appContext()
        val reader = MapsTurnIconReader(ctx)
        reader.warmUp()

        // 1. Closed roundabout ring on dark opaque disc
        val closedBmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        Canvas(closedBmp).apply {
            drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 7f
            }
            drawOval(RectF(16f, 16f, 56f, 56f), paint)
        }
        val closedClass = reader.classify(
            packageName = "com.example.nav",
            largeIcon = null,
            legacyLargeBitmap = closedBmp,
        )
        assertNotNull(closedClass)
        assertEquals(ManeuverResolver.ROUNDABOUT_STRAIGHT, closedClass!!.pictogramId)
        closedBmp.recycle()

        // 2. Open-ring roundabout with exit gap -> must trigger 4-quadrant hollow-core fallback
        val openBmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        Canvas(openBmp).apply {
            drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 7f
            }
            drawArc(RectF(14f, 14f, 58f, 58f), -50f, 305f, false, paint)
        }
        val openClass = reader.classify(
            packageName = "com.example.nav",
            largeIcon = null,
            legacyLargeBitmap = openBmp,
        )
        assertNotNull(openClass)
        assertEquals(ManeuverResolver.ROUNDABOUT_STRAIGHT, openClass!!.pictogramId)
        openBmp.recycle()
    }

    @Test
    fun deviceServices_companionSupportAndPhoneTelemetryRunSafelyOnRealDevice() {
        val ctx = appContext()

        // Phone status telemetry (no internet/location calls when allowAmbientTemp=false)
        val status = PhoneStatusTelemetryProvider(ctx).readPhoneStatus(allowAmbientTemp = false)
        assertTrue(status.signalLevel in 0..4)
        assertTrue(status.networkTypeCode in setOf(0, 3, 4, 5))

        // Samsung Galaxy phone supports CompanionDeviceManager hardware wake
        assertTrue(ScooterCompanionSupport.isHardwareSupported(ctx))
        assertFalse(ScooterCompanionSupport.isAssociated(ctx, "00:11:22:33:44:55"))

        // System AlarmManager & NotificationManager + Maintenance computeOverview sanity check
        assertNotNull(ctx.getSystemService(AlarmManager::class.java))
        assertNotNull(ctx.getSystemService(NotificationManager::class.java))

        val dayMs = 86_400_000L
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val now = System.currentTimeMillis()
        val settings = BridgeSettings(
            lastServiceOdoKm = 5000.0,
            serviceIntervalKm = 3000,
            nextServiceDate = fmt.format(Date(now + 2 * dayMs)),
            insuranceExpiry = fmt.format(Date(now + 45 * dayMs)),
            pucExpiry = fmt.format(Date(now - 1 * dayMs)),
        )
        val overview = MaintenanceReminderScheduler.computeOverview(
            settings = settings,
            currentOdoKm = 7950.0,
            ecuServiceDue = false,
            nowMs = now,
        )
        assertEquals(ReminderUrgency.DUE_SOON, overview.serviceKmStatus.urgency)
        assertEquals(ReminderUrgency.DUE_SOON, overview.serviceDateStatus?.urgency)
        assertEquals(ReminderUrgency.NORMAL, overview.insuranceStatus.urgency)
        assertEquals(ReminderUrgency.OVERDUE, overview.pucStatus.urgency)
    }
}
