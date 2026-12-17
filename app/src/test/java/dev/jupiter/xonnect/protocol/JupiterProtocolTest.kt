package dev.jupiter.xonnect.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JupiterProtocolTest {

    @Test
    fun `TVSNT0FHB1790 is prioritized as SmartXonnect match even without UUID`() {
        val score = SmartXonnectGatt.matchScore("TVSNT0FHB1790", emptyList())
        assertTrue("Expected score >= 50 for TVSNT0FHB1790", score >= 50)
    }

    @Test
    fun `keepalive 0x4A matches TVS JUPITER_U566 layout without checksum at byte 18`() {
        val frame = JupiterFrameBuilder.keepalive0x4A(
            signalLevel = 4,
            batteryPercent = 82,
            ambientTempC = 28,
            findMe = true,
            nowMillis = 1795275057376L,
        )
        assertEquals(20, frame.size)
        assertEquals(0x5B, frame[0].toInt() and 0xFF)
        assertEquals(0x4A, frame[1].toInt() and 0xFF)
        // signal=4, battery 82% -> iceBatteryLevel=5 -> 0x45
        assertEquals(0x45, frame[2].toInt() and 0xFF)
        assertEquals(68, frame[4].toInt() and 0xFF) // 28C + 40
        assertEquals(0x00, frame[16].toInt() and 0xFF)
        assertEquals(0x01, frame[17].toInt() and 0xFF)
        assertEquals(0x00, frame[18].toInt() and 0xFF)
        assertEquals(0xFF, frame[19].toInt() and 0xFF)

        val dndCleared = JupiterFrameBuilder.keepalive0x4A(voiceAssistEnabled = true)
        assertEquals(0x00, dndCleared[16].toInt() and 0x01)
    }

    private fun expectedChecksum(frame: ByteArray): Int =
        (255 - ((0..17).sumOf { frame[it].toInt() and 0xFF } % 256)) and 0xFF

    @Test
    fun `jupiter music packets 0x62 title, 0x63 artist, and 0x60 play-pause match TVS BleMusicDataSourceImpl`() {
        val title = JupiterFrameBuilder.musicTitle0x62("Blinding Lights Long")
        assertEquals(0x5B, title[0].toInt() and 0xFF)
        assertEquals(0x62, title[1].toInt() and 0xFF)
        assertEquals("Blinding Lights ", title.copyOfRange(2, 18).toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals(expectedChecksum(title), title[18].toInt() and 0xFF)
        assertEquals(0xFF, title[19].toInt() and 0xFF)

        val artist = JupiterFrameBuilder.musicArtist0x63("The Weeknd")
        assertEquals(0x5B, artist[0].toInt() and 0xFF)
        assertEquals(0x63, artist[1].toInt() and 0xFF)
        assertEquals("The Weeknd", artist.copyOfRange(2, 18).toString(Charsets.UTF_8).trimEnd('\u0000'))
        assertEquals(expectedChecksum(artist), artist[18].toInt() and 0xFF)
        assertEquals(0xFF, artist[19].toInt() and 0xFF)

        val album = JupiterFrameBuilder.mediaMeta(OutboundPacketId.MEDIA_ALBUM, "After Hours")
        assertEquals(0x5B, album[0].toInt() and 0xFF)
        assertEquals(0x61, album[1].toInt() and 0xFF)
        assertEquals(expectedChecksum(album), album[18].toInt() and 0xFF)
        assertEquals(0xFF, album[19].toInt() and 0xFF)

        val playing = JupiterFrameBuilder.playPauseState0x60(isPlaying = true, volumePercent = 72)
        assertEquals(0x5B, playing[0].toInt() and 0xFF)
        assertEquals(0x60, playing[1].toInt() and 0xFF)
        assertEquals(0x00, playing[3].toInt() and 0xFF) // Playing = 0
        assertEquals(72, playing[7].toInt() and 0xFF)
        assertEquals(expectedChecksum(playing), playing[18].toInt() and 0xFF)
        assertEquals(0xFF, playing[19].toInt() and 0xFF)

        val paused = JupiterFrameBuilder.playPauseState0x60(isPlaying = false, volumePercent = 48)
        assertEquals(0x01, paused[3].toInt() and 0xFF) // Paused = 1
        assertEquals(48, paused[7].toInt() and 0xFF)
        assertEquals(expectedChecksum(paused), paused[18].toInt() and 0xFF)
        assertEquals(0xFF, paused[19].toInt() and 0xFF)

        val stopped = JupiterFrameBuilder.playPauseState0x60(isPlaying = false, volumePercent = 48, isStopped = true)
        assertEquals(0x04, stopped[3].toInt() and 0xFF) // Stop = 4
        assertEquals(expectedChecksum(stopped), stopped[18].toInt() and 0xFF)
        assertEquals(0xFF, stopped[19].toInt() and 0xFF)

        val timed = JupiterFrameBuilder.playPauseState0x60(
            isPlaying = true,
            volumePercent = 65,
            positionMs = 83_000L, // 1:23
            durationMs = 245_000L, // 4:05
            includeTrackProgress = true,
        )
        assertEquals(0x00, timed[3].toInt() and 0xFF)
        assertEquals(0x01, timed[4].toInt() and 0xFF)
        assertEquals(1, timed[5].toInt() and 0xFF)
        assertEquals(23, timed[6].toInt() and 0xFF)
        assertEquals(65, timed[7].toInt() and 0xFF)
        assertEquals(4, timed[12].toInt() and 0xFF)
        assertEquals(5, timed[13].toInt() and 0xFF)
        assertEquals(expectedChecksum(timed), timed[18].toInt() and 0xFF)
        assertEquals(0xFF, timed[19].toInt() and 0xFF)
    }

    @Test
    fun `brightness 0x5A 0xF1 uses JUPITER_U566 theme-2 illumination bytes`() {
        val frame = JupiterFrameBuilder.brightness0x5AF1(level = 4, nowMillis = 1795275057376L)
        assertEquals(20, frame.size)
        assertEquals(0x5A, frame[0].toInt() and 0xFF)
        assertEquals(0xF1, frame[1].toInt() and 0xFF)
        assertEquals(0x90, frame[2].toInt() and 0xFF)
        assertEquals(0x07, frame[3].toInt() and 0xFF)
        assertEquals(0x00, frame[5].toInt() and 0xFF)
        assertEquals(0x01, frame[12].toInt() and 0xFF)
        assertEquals(0x01, frame[13].toInt() and 0xFF)
        assertEquals(0xFF, frame[19].toInt() and 0xFF)
    }

    @Test
    fun `nav control 0x5A 0x4E encodes big-endian distance and ETA`() {
        val frame = JupiterFrameBuilder.navControl0x5A4E(
            distanceToTurnMeters = 550,
            etaMinutes = 14,
            remainingTripMeters = 4200,
            pictogramId = ManeuverResolver.LEFT,
        )
        assertEquals(0x5A, frame[0].toInt() and 0xFF)
        assertEquals(0x4E, frame[1].toInt() and 0xFF)
        // 550 = 0x0226 big-endian
        assertEquals(0x02, frame[2].toInt() and 0xFF)
        assertEquals(0x26, frame[3].toInt() and 0xFF)
        assertEquals(0x00, frame[4].toInt() and 0xFF)
        assertEquals(14, frame[5].toInt() and 0xFF)
        assertEquals(ManeuverResolver.LEFT, frame[9].toInt() and 0xFF)
        assertEquals(0x01, frame[11].toInt() and 0xFF)
        assertEquals(0xFF, frame[19].toInt() and 0xFF)

        val cleared = JupiterFrameBuilder.navControl0x5A4E(
            distanceToTurnMeters = 550,
            etaMinutes = 0,
            remainingTripMeters = 0,
            pictogramId = ManeuverResolver.STRAIGHT,
            active = false,
        )
        assertEquals(0x00, cleared[6].toInt() and 0xFF)
        assertEquals(0x00, cleared[7].toInt() and 0xFF)
        assertEquals(0x00, cleared[8].toInt() and 0xFF)
        assertEquals(0x00, cleared[11].toInt() and 0xFF)
    }

    @Test
    fun `sanitizer converts separators to spaces and preserves readable titles`() {
        val full = JupiterTextSanitizer.sanitize("Blinding Lights - The Weeknd", maxBytes = 64)
        assertEquals("Blinding Lights The Weeknd", full)
        assertFalse(full.contains('X'))

        val truncated = JupiterTextSanitizer.sanitize("Blinding Lights - The Weeknd", maxBytes = 17)
        assertEquals("Blinding Lights T", truncated)
        assertTrue(truncated.toByteArray(Charsets.UTF_8).size <= 17)

        val emDashAndAccents = JupiterTextSanitizer.sanitize("Don\u2019t Start \u2014 Beyonc\u00E9!", maxBytes = 32)
        assertEquals("Dont Start Beyonce", emDashAndAccents)
        assertFalse(emDashAndAccents.contains('X'))
    }

    @Test
    fun `decoder handles Jupiter 125 0x10 primary telemetry with low-nibble fuel and voice switch`() {
        val raw = ByteArray(20)
        raw[0] = 0x5A
        raw[1] = 0x10
        raw[2] = 42 // speed 42 kph
        // Odometer 8541.7 km -> 85417 -> 0x014DA9
        raw[3] = 0x01
        raw[4] = 0x4D
        raw[5] = 0xA9.toByte()
        raw[6] = 0x83.toByte() // 3 bars + upper nibble reserve bit (as seen in CSV!)
        raw[10] = 15 // 15 * 0.5 = 7.5% throttle
        raw[11] = 0x31 // backlight=3, btPairMode=1
        raw[12] = 0x04 // voice assist switch
        raw[14] = 0x00
        raw[15] = 0x00
        raw[16] = 0x1A // 2.6 km trip F
        raw[17] = 0x0E
        raw[18] = 0x10 // 3600 RPM
        raw[19] = 0xFF.toByte()

        val evt = JupiterTelemetryDecoder.decode(raw, JupiterTelemetryState())
        assertTrue(evt is InboundEvent.TelemetryUpdated)
        val up = evt as InboundEvent.TelemetryUpdated
        assertEquals(42, up.state.speedKph)
        assertEquals(8541.7, up.state.odometerKm!!, 0.01)
        assertEquals(3, up.state.fuelBars)
        assertTrue(up.state.fuelReserve)
        assertEquals(7.5, up.state.throttlePercent!!, 0.01)
        assertEquals(3, up.state.backlightIllumination)
        assertEquals(1, up.state.btPairMode)
        assertEquals(2.6, up.state.tripFKm!!, 0.01)
        assertEquals(3600, up.state.engineRpm)
        assertEquals(ClusterSwitchAction.VOICE_ASSIST, up.switchAction)

        // Ignition high bits (0x20 / 0x80) combined with low-nibble switch actions (1..4)
        val cases = listOf(
            0x21 to ClusterSwitchAction.CALL_ACCEPT,
            0x82 to ClusterSwitchAction.CALL_REJECT,
            0x23 to ClusterSwitchAction.CALL_REJECT_SMS,
            0x84 to ClusterSwitchAction.VOICE_ASSIST,
        )
        cases.forEach { (byteVal, expectedAction) ->
            val f = raw.copyOf().apply { this[12] = byteVal.toByte() }
            val parsed = JupiterTelemetryDecoder.decode(f, JupiterTelemetryState()) as InboundEvent.TelemetryUpdated
            assertEquals("Expected ignitionOn for 0x${byteVal.toString(16)}", true, parsed.state.ignitionOn)
            assertEquals(expectedAction, parsed.switchAction)
        }
    }

    @Test
    fun `decoder handles 0x11 Jupiter model 163, blink codes, and captureScreenshot edge trigger`() {
        val raw = ByteArray(20)
        raw[0] = 0x5A
        raw[1] = 0x11
        raw[4] = 2
        raw[6] = 0x88.toByte() // issActive bit 7 + state2
        raw[7] = 1
        raw[8] = 12 // MIL blink code
        raw[9] = 163.toByte()
        raw[10] = 0x04 // MIL bit 2 ON
        raw[11] = 3 // ISG blink code
        raw[14] = 2
        raw[17] = 1 // captureScreenshot
        raw[19] = 0xFF.toByte()

        val evt = JupiterTelemetryDecoder.decode(raw, JupiterTelemetryState()) as? InboundEvent.TelemetryUpdated
        assertNotNull(evt)
        assertEquals(163, evt!!.state.vehicleModelId)
        assertEquals(1, evt.state.speedoSwVersion)
        assertFalse(evt.state.serviceReminderDue)
        assertTrue(evt.state.issActive)
        assertTrue(evt.state.milCheckEngineOn)
        assertEquals(12, evt.state.milBlinkCode)
        assertEquals(3, evt.state.isgBlinkCode)
        assertEquals(1, evt.state.captureScreenshotFlag)
        assertTrue(evt.screenshotRequested)

        // Holding byte 17 = 1 on next frame should not re-trigger repeatedly
        val evtRepeat = JupiterTelemetryDecoder.decode(raw, evt.state) as? InboundEvent.TelemetryUpdated
        assertFalse(evtRepeat!!.screenshotRequested)

        // Byte 4 == 1 indicates an active Service Due reminder
        val dueRaw = raw.copyOf().apply { this[4] = 1 }
        val evtDue = JupiterTelemetryDecoder.decode(dueRaw, evt.state) as? InboundEvent.TelemetryUpdated
        assertTrue(evtDue!!.state.serviceReminderDue)
    }

    @Test
    fun `decoder parses 0x18 ECU engine telemetry and 0x19 iSS economy frame`() {
        val f18 = ByteArray(20)
        f18[0] = 0x5A
        f18[1] = 0x18
        f18[2] = 18 // engineLoad
        f18[3] = 0x01
        f18[4] = 0x9C.toByte() // accumInj = 412
        f18[5] = 42 // MAP
        f18[6] = 101 // baro
        f18[7] = 95 // intake raw = 95 (55C)
        f18[8] = 131.toByte() // engine raw = 131 (91C)
        f18[9] = 0x05
        f18[10] = 0x00 // 1280 us = 1.280 ms
        f18[11] = 139.toByte() // 13.9 V
        f18[12] = 0x01
        f18[13] = 0xA4.toByte() // running time = 420 s
        f18[14] = 0x00
        f18[15] = 11 // ecu dist = 11
        f18[16] = 0x01
        f18[17] = 0x40 // vol = 320
        f18[19] = 0xFF.toByte()

        val u18 = JupiterTelemetryDecoder.decode(f18, JupiterTelemetryState()) as InboundEvent.TelemetryUpdated
        assertEquals(18, u18.state.engineLoad)
        assertEquals(412, u18.state.accumulatedFuelInjectionTime)
        assertEquals(42, u18.state.manifoldAirPressure)
        assertEquals(55, u18.state.intakeAirTempC)
        assertEquals(95, u18.state.intakeAirTempRaw)
        assertEquals(91, u18.state.engineTempC)
        assertEquals(131, u18.state.engineTempRaw)
        assertEquals(1280, u18.state.fuelInjectionTimeUs)
        assertEquals(1.28, u18.state.fuelInjectionTimeMs!!, 0.001)
        assertEquals(13.9, u18.state.batteryVoltage!!, 0.01)
        assertEquals(420, u18.state.engineRunningTime)
        assertEquals(320, u18.state.fuelInjectionVolume)

        val f19 = ByteArray(20)
        f19[0] = 0x5A
        f19[1] = 0x19
        f19[4] = 92
        f19[5] = 2
        f19[8] = 52
        f19[9] = 58
        f19[12] = 165.toByte()
        f19[17] = 4
        f19[19] = 0xFF.toByte()

        val u19 = JupiterTelemetryDecoder.decode(f19, u18.state) as InboundEvent.TelemetryUpdated
        assertEquals(92, u19.state.issDurationRaw)
        assertEquals(2, u19.state.otaStatus)
        assertEquals(52, u19.state.averageFuelEconomyKmpl)
        assertEquals(58, u19.state.instantFuelEconomyKmpl)
        assertEquals(165, u19.state.distanceToEmptyKm)
        assertEquals(4, u19.state.issCount)
    }

    @Test
    fun `keepalive 0x4A encodes configurable overspeed limit at byte 3`() {
        val frame = JupiterFrameBuilder.keepalive0x4A(overspeedLimitKph = 65)
        assertEquals(65, frame[3].toInt() and 0xFF)
    }

    @Test
    fun `calibration 0x5B 0x73 follow-me headlamp produces exact U566 frames and checksums`() {
        val cases = listOf(
            10 to Triple(0x27, 0x10, 0xAB),
            20 to Triple(0x4E, 0x20, 0x74),
            30 to Triple(0x75, 0x30, 0x3D),
        )
        cases.forEach { (sec, expected) ->
            val f = JupiterFrameBuilder.followMeHeadlamp0x73(sec)
            assertEquals(20, f.size)
            assertEquals(0x5B, f[0].toInt() and 0xFF)
            assertEquals(0x73, f[1].toInt() and 0xFF)
            assertEquals(0x0A, f[2].toInt() and 0xFF)
            assertEquals(0x12, f[3].toInt() and 0xFF)
            assertEquals(0x02, f[4].toInt() and 0xFF)
            assertEquals(0x00, f[5].toInt() and 0xFF)
            assertEquals(0x00, f[6].toInt() and 0xFF)
            assertEquals(expected.first, f[7].toInt() and 0xFF)
            assertEquals(expected.second, f[8].toInt() and 0xFF)
            assertEquals(expected.third, f[9].toInt() and 0xFF)
            assertEquals(0xFF, f[19].toInt() and 0xFF)
        }
    }

    @Test
    fun `calibration read and generic write 0x5B 0x73 encode id, data, checksum, and decode 0x5A 0x37`() {
        val read = JupiterFrameBuilder.calibrationRead0x73(JupiterFrameBuilder.CALIBRATION_ID_ISS_WAIT)
        assertEquals(0x5B, read[0].toInt() and 0xFF)
        assertEquals(0x73, read[1].toInt() and 0xFF)
        assertEquals(0x05, read[2].toInt() and 0xFF)
        assertEquals(9, read[3].toInt() and 0xFF)
        assertEquals(0xFF, read[19].toInt() and 0xFF)

        val tslWrite = JupiterFrameBuilder.calibrationUpdate0x73(
            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_TSL_AUTO_CANCEL,
            value = 1,
        )
        assertEquals(0x0A, tslWrite[2].toInt() and 0xFF)
        assertEquals(23, tslWrite[3].toInt() and 0xFF)
        assertEquals(1, tslWrite[4].toInt() and 0xFF)
        assertEquals(1, tslWrite[8].toInt() and 0xFF)
        assertEquals((-(0x0A + 23 + 1 + 1)) and 0xFF, tslWrite[9].toInt() and 0xFF)

        val reply = ByteArray(20)
        reply[0] = 0x5A
        reply[1] = 0x37
        reply[2] = 0x05
        reply[3] = 0x12
        reply[4] = 0x02
        reply[7] = 0x4E
        reply[8] = 0x20 // 20000 ms
        reply[9] = 0x79
        reply[19] = 0xFF.toByte()
        val decoded = JupiterTelemetryDecoder.decode(reply, JupiterTelemetryState())
        assertTrue(decoded is InboundEvent.CalibrationResponse)
        val cal = decoded as InboundEvent.CalibrationResponse
        assertEquals(5, cal.command)
        assertEquals(18, cal.calibrationId)
        assertEquals(20_000, cal.valueBe16)
    }

    @Test
    fun `calibrationUpdate0x73 encodes multi-byte unsigned big-endian right-aligned values without byte reversal`() {
        val large = JupiterFrameBuilder.calibrationUpdate0x73(
            calibrationId = JupiterFrameBuilder.CALIBRATION_ID_ISS_WAIT,
            value = 131_072, // 0x020000 -> len=3, data4=[0x00, 0x02, 0x00, 0x00]
        )
        assertEquals(0x0A, large[2].toInt() and 0xFF)
        assertEquals(9, large[3].toInt() and 0xFF)
        assertEquals(3, large[4].toInt() and 0xFF)
        assertEquals(0x00, large[5].toInt() and 0xFF)
        assertEquals(0x02, large[6].toInt() and 0xFF)
        assertEquals(0x00, large[7].toInt() and 0xFF)
        assertEquals(0x00, large[8].toInt() and 0xFF)
        val expectedChecksum = (-(0x0A + 9 + 3 + 0x02)) and 0xFF
        assertEquals(expectedChecksum, large[9].toInt() and 0xFF)
        assertEquals(0xFF, large[19].toInt() and 0xFF)
    }

    @Test
    fun `opt-in location 0x5C and weather 0x5D encode 20-byte ASCII cluster frames`() {
        val loc = JupiterFrameBuilder.clusterLocation0x5C("Bengaluru")
        assertEquals(20, loc.size)
        assertEquals(0x5B, loc[0].toInt() and 0xFF)
        assertEquals(0x5C, loc[1].toInt() and 0xFF)
        assertEquals("Bengaluru", String(loc, 2, 9, Charsets.UTF_8))
        assertEquals(0xFF, loc[19].toInt() and 0xFF)

        val weather = JupiterFrameBuilder.clusterWeather0x5D(26, "Clear")
        assertEquals(20, weather.size)
        assertEquals(0x5B, weather[0].toInt() and 0xFF)
        assertEquals(0x5D, weather[1].toInt() and 0xFF)
        assertEquals("26C Clear", String(weather, 2, 9, Charsets.UTF_8))
        assertEquals(0xFF, weather[19].toInt() and 0xFF)
    }
}
