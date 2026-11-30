package dev.jupiter.xonnect.bridges

import dev.jupiter.xonnect.protocol.ManeuverResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `extracts total distance and ETA from RemoteViews extra lines when subText is blank`() {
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
    fun `synthesized split ETA and total distance prevents total distance from replacing next turn`() {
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
    fun `clusterLine combines roundabout exit, road name, and follow-up cue cleanly without km left false turn`() {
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
}
