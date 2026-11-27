package dev.jupiter.xonnect.bridges

import dev.jupiter.xonnect.protocol.ManeuverResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
