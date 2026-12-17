package dev.jupiter.xonnect.nav

import dev.jupiter.xonnect.protocol.ManeuverResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class NavNotificationParserTest {

    @Test
    fun `parses Google Maps distance-in-title notification format`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "550 m",
            text = "Turn left onto MG Road",
            bigText = "",
            subText = "12 min · 4.2 km · 6:45 PM ETA",
        )
        assertNotNull(step)
        assertEquals(550, step!!.distanceToTurnMeters)
        assertEquals(12, step.etaMinutes)
        assertEquals(4200, step.remainingMeters)
        assertEquals(ManeuverResolver.LEFT, step.pictogramId)
    }

    @Test
    fun `parses Google Maps 26x icon-only notification using bitmap maneuver icon`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "40 m",
            text = "Mohan Khoper Rd",
            bigText = "",
            subText = "17 min · 7.8 km · 11:27 PM ETA",
            iconPictogramId = ManeuverResolver.LEFT,
            iconSource = "maps_icon:0.99",
        )
        assertNotNull(step)
        assertEquals(40, step!!.distanceToTurnMeters)
        assertEquals(17, step.etaMinutes)
        assertEquals(7800, step.remainingMeters)
        assertEquals(ManeuverResolver.LEFT, step.pictogramId)
        assertEquals("maps_icon:0.99", step.maneuverSource)
        assertTrue(step.clusterLine.startsWith("LFT "))
    }

    @Test
    fun `parses Google Maps arrival notification without mistaking 1 min for 1 mile`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Arrive at 11:41 AM",
            text = "Drive 1 min (450 m) to Home",
            bigText = "",
            subText = "1 min · 450 m",
        )
        assertNotNull(step)
        assertEquals(450, step!!.distanceToTurnMeters)
        assertEquals(1, step.etaMinutes)
        assertEquals(ManeuverResolver.ARRIVED, step.pictogramId)
    }

    @Test
    fun `parses Google Maps NBSP units, plural mins, hours, and prefixed turn distance`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "250\u00A0m · Turn right onto Outer Ring Rd",
            text = "Keep right toward Silk Board",
            bigText = "",
            subText = "\u200E1\u00A0h 12\u00A0mins · 18.4\u00A0km · 11:40 PM ETA",
        )
        assertNotNull(step)
        assertEquals(250, step!!.distanceToTurnMeters)
        assertEquals(72, step.etaMinutes)
        assertEquals(18400, step.remainingMeters)
        assertEquals(ManeuverResolver.RIGHT, step.pictogramId)
    }

    @Test
    fun `extracts total distance and ETA from extraLines when subText is blank`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Turn left",
            text = "100 Feet Rd",
            bigText = "",
            subText = "",
            extraLines = listOf("400\u202Fm", "14 mins · 4.6\u00A0km"),
        )
        assertNotNull(step)
        assertEquals(400, step!!.distanceToTurnMeters)
        assertEquals(14, step.etaMinutes)
        assertEquals(4600, step.remainingMeters)
        assertEquals(ManeuverResolver.LEFT, step.pictogramId)
    }

    @Test
    fun `ignores non-navigation background notifications from Google Maps`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Offline maps",
            text = "Downloading Bengaluru area",
            bigText = "",
            subText = "",
        )
        assertNull(step)
    }

    @Test
    fun `synthesized split ETA and total distance prevents 100 Ft Rd or total from replacing turn`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Turn right onto Indiranagar 100 Ft Rd",
            text = "Keep right toward Old Airport Rd",
            bigText = "",
            subText = "18 min · 6.4 km",
            extraLines = listOf("250\u00A0m", "18 min", "6.4 km"),
        )
        assertNotNull(step)
        assertEquals(250, step!!.distanceToTurnMeters)
        assertEquals(18, step.etaMinutes)
        assertEquals(6400, step.remainingMeters)
        assertTrue(step.clusterLine.startsWith("RGT Indiranagar"))
        assertTrue(step.clusterLine.contains("twd Old Airport Rd"))
    }

    @Test
    fun `clusterLine combines roundabout exit, road name, and follow-up cue cleanly`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "300 m · At the roundabout, take the 2nd exit onto Outer Ring Rd",
            text = "Then turn left in 150 m",
            bigText = "",
            subText = "22 min · 9.4 km left",
        )
        assertNotNull(step)
        assertEquals(300, step!!.distanceToTurnMeters)
        assertEquals(22, step.etaMinutes)
        assertEquals(9400, step.remainingMeters)
        assertEquals(ManeuverResolver.ROUNDABOUT_STRAIGHT, step.pictogramId)
        assertEquals("LFT", step.thenHint)
        assertTrue(step.clusterLine.startsWith("RDBT Ex2 Outer Ring Rd"))
        assertTrue(step.clusterLine.endsWith("nx LFT"))
    }

    @Test
    fun `split RemoteViews with clock line between duration and total distance still extracts total distance`() {
        val step = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Turn right onto Indiranagar 100 Ft Rd",
            text = "250 m",
            bigText = "",
            subText = "",
            extraLines = listOf("Turn right onto Indiranagar 100 Ft Rd", "250 m", "18 min", "6:45\u202FPM ETA", "6.4 km"),
        )
        assertNotNull(step)
        assertEquals(250, step!!.distanceToTurnMeters)
        assertEquals(18, step.etaMinutes)
        assertEquals(6400, step.remainingMeters)
    }

    @Test
    fun `parses arrival clock ETA and handles midnight rollover`() {
        val lateNight = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 23, 50, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val midnightEta = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "300 m",
            text = "Continue straight",
            bigText = "",
            subText = "12:15 AM ETA · 8.5 km",
            nowMs = lateNight,
        )
        assertNotNull(midnightEta)
        assertEquals(25, midnightEta!!.etaMinutes)
        assertEquals(8500, midnightEta.remainingMeters)
    }

    @Test
    fun `NavRouteTracker anchors ProgressStyle distance countdown and handles Rerouting`() {
        val tracker = NavRouteTracker()
        val raw1 = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "60 m · Turn right onto Someshwar Wadi Rd",
            text = "",
            bigText = "",
            subText = "28 min",
            progress = 235,
            progressMax = 19787,
        )
        val step1 = tracker.update(raw1, progress = 235, progressMax = 19787, hasTurnIcon = true)
        assertNotNull(step1)
        assertEquals(60, step1!!.distanceToTurnMeters)
        assertEquals(19552, step1.remainingMeters)

        // Maps drops distance prefix near junction: tracker counts down cleanly from turnAt=295 -> 45m left!
        val raw2 = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "Turn right onto Someshwar Wadi Rd",
            text = "",
            bigText = "",
            subText = "28 min",
            progress = 250,
            progressMax = 19787,
        )
        val step2 = tracker.update(raw2, progress = 250, progressMax = 19787, hasTurnIcon = true)
        assertNotNull(step2)
        assertEquals(45, step2!!.distanceToTurnMeters)
        assertEquals(19537, step2.remainingMeters)

        // Rerouting (no turn icon, progress 0)
        val reroute = tracker.update(null, progress = 0, progressMax = 20141, hasTurnIcon = false)
        assertNotNull(reroute)
        assertTrue(reroute!!.isRerouting)
        assertEquals("Rerouting", reroute.clusterLine)
    }

    @Test
    fun `NavIconClassifier classifies synthetic straight, left, and roundabout bitmaps`() {
        val size = 24
        fun blank() = IntArray(size * size)
        fun set(buf: IntArray, x: Int, y: Int) {
            if (x in 0 until size && y in 0 until size) {
                buf[y * size + x] = 0xFFFFFFFF.toInt()
            }
        }

        // Straight arrow (vertical shaft at x=12, arrowhead at top y=2..6)
        val straight = blank()
        for (y in 4..20) {
            set(straight, 11, y)
            set(straight, 12, y)
        }
        for (dx in -4..4) {
            val yHead = 3 + kotlin.math.abs(dx)
            set(straight, 12 + dx, yHead)
            set(straight, 12 + dx, yHead + 1)
        }
        assertEquals(ManeuverResolver.STRAIGHT, NavIconClassifier.classifyShapeFromArgb(straight, size, size))

        // Left turn arrow (stem at bottom center x=14..15, top horizontal bar going left x=4..15)
        val left = blank()
        for (y in 9..20) {
            set(left, 14, y); set(left, 15, y)
        }
        for (x in 4..15) {
            set(left, x, 7); set(left, x, 8); set(left, x, 9)
        }
        set(left, 5, 5); set(left, 5, 6); set(left, 4, 7); set(left, 5, 10); set(left, 5, 11)
        assertEquals(ManeuverResolver.LEFT, NavIconClassifier.classifyShapeFromArgb(left, size, size))

        // Closed roundabout ring
        val ring = blank()
        for (y in 4..18) {
            for (x in 4..18) {
                val dx = x - 11
                val dy = y - 11
                val d2 = dx * dx + dy * dy
                if (d2 in 20..49) set(ring, x, y)
            }
        }
        assertEquals(ManeuverResolver.ROUNDABOUT_STRAIGHT, NavIconClassifier.classifyShapeFromArgb(ring, size, size))
    }

    @Test
    fun `preserves previous remaining distance when collapsed update omits it`() {
        val t0 = 1_796_000_000_000L
        val first = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "550 m",
            text = "Turn left onto MG Road",
            bigText = "",
            subText = "12 min · 4.2 km · 6:45 PM ETA",
            nowMs = t0,
        )!!
        val second = NavNotificationParser.parse(
            packageName = "com.google.android.apps.maps",
            title = "150 m",
            text = "Turn left, then turn right in 80 m",
            bigText = "",
            subText = "11 min",
            previousStep = first,
            nowMs = t0 + 10_000L,
        )
        assertNotNull(second)
        assertEquals(150, second!!.distanceToTurnMeters)
        assertEquals(11, second.etaMinutes)
        assertEquals(4200, second.remainingMeters)
    }
}
