package dev.jupiter.xonnect.service

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import dev.jupiter.xonnect.calls.CallPhase
import dev.jupiter.xonnect.protocol.JupiterTelemetryState
import dev.jupiter.xonnect.state.RideStateStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BridgeServiceAndComponentsAndroidTest {

    @get:Rule
    val permissionRule: GrantPermissionRule = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        GrantPermissionRule.grant(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    } else {
        GrantPermissionRule.grant(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    }

    private fun appContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(60L)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    @After
    fun tearDown() {
        val ctx = appContext()
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_CLEAR_NAV)
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_CLEAR_CALL)
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_DISCONNECT)
        SystemClock.sleep(250L)
        RideStateStore.setNowPlaying(null)
        RideStateStore.updateTelemetry(JupiterTelemetryState())
        RideStateStore.recordSnapshot(null)
        File(ctx.cacheDir, "snapshots").listFiles()?.forEach { it.delete() }
    }

    @Test
    fun rideForegroundService_handlesSampleEcu_testNav_testMusic_andCallFlowOnAndroid17() {
        val ctx = appContext()

        // 1. Sample ECU frames (verifies ForegroundService start on Android 17 + 0x10/0x11/0x18/0x19 decode)
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_SAMPLE_ECU)
        waitUntil {
            val t = RideStateStore.state.value.telemetry
            t.odometerKm == 8542.4 && t.speedKph == 24 && t.averageFuelEconomyKmpl == 52
        }
        val t = RideStateStore.state.value.telemetry
        assertEquals(3521, t.engineRpm)
        assertEquals(13.9, t.batteryVoltage!!, 0.05)
        assertEquals(58, t.instantFuelEconomyKmpl)
        assertEquals(4, t.issCount)
        assertEquals(91, t.engineTempC)
        assertEquals(55, t.intakeAirTempC)

        // 2. Navigation test step -> clear nav
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_SEND_TEST_NAV)
        waitUntil { RideStateStore.state.value.activeNav != null }
        assertNotNull(RideStateStore.state.value.activeNav)
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_CLEAR_NAV)
        waitUntil { RideStateStore.state.value.activeNav == null }
        assertNull(RideStateStore.state.value.activeNav)

        // 3. Offline Music preview frame logging
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_SEND_TEST_MUSIC)
        waitUntil { RideStateStore.state.value.nowPlaying != null }
        assertNotNull(RideStateStore.state.value.nowPlaying)

        // 4. Call flow: Simulate -> Accept -> Clear (exercises CallControlManager + HandlebarSwitchRouter)
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_SIMULATE_CALL)
        waitUntil { RideStateStore.state.value.incomingCall.phase == CallPhase.RINGING }
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_ACCEPT_CALL)
        waitUntil { RideStateStore.state.value.incomingCall.phase == CallPhase.ACTIVE }
        RideForegroundService.sendAction(ctx, RideForegroundService.ACTION_CLEAR_CALL)
        waitUntil { RideStateStore.state.value.incomingCall.phase == CallPhase.IDLE }
    }
}
