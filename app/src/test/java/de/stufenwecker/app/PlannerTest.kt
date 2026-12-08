package de.stufenwecker.app

import de.stufenwecker.app.data.Alarm
import de.stufenwecker.app.hue.HueLight
import de.stufenwecker.app.hue.SunriseCurve
import de.stufenwecker.app.schedule.Planner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class PlannerTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun daysLabel() {
        assertEquals("Einmalig", Planner.daysLabel(0))
        assertEquals("Täglich", Planner.daysLabel(127))
        assertEquals("Mo–Fr", Planner.daysLabel(31))
        assertEquals("Sa, So", Planner.daysLabel(96))
        assertEquals("Mo, Mi", Planner.daysLabel(5))
    }

    @Test fun minusWrapsMidnight() {
        assertEquals(23 to 45, Planner.minus(0, 15, 30))
    }

    @Test fun nextWakeSkipsWeekend() {
        // Freitag, 11.12.2026, 08:00: nächster Werktags-Wecker 07:00 ist Montag
        val alarm = Alarm(id = 1, hour = 7, minute = 0, days = 31)
        assertEquals(at(2026, 12, 14, 7, 0), Planner.nextWake(alarm, at(2026, 12, 11, 8, 0), zone))
    }

    @Test fun planHeatAndLight() {
        val alarm = Alarm(id = 1, hour = 7, minute = 0, lightLeadMin = 30)
        val wake = at(2026, 12, 9, 7, 0)
        val plan = Planner.plan(alarm, wake, hueReady = true, heatLeadMin = 45)
        assertEquals(at(2026, 12, 9, 6, 30), plan.lightAt)
        assertEquals(at(2026, 12, 9, 6, 15), plan.heatAt)
        assertNull(Planner.plan(alarm.copy(heatEnabled = false), wake, true, 45).heatAt)
        assertNull(Planner.plan(alarm, wake, true, null).heatAt)
    }

    @Test fun sunriseStartsDimRedEndsAtScene() {
        val color = HueLight("a", "A", "d", true, true, true, 153, 500, false)
        val start = SunriseCurve.state(color, 0.0, 100.0, 346)!!
        assertEquals(1.0, start.brightness!!, 1e-9)
        assertEquals(0.66, start.x!!, 1e-9)
        val end = SunriseCurve.state(color, 1.0, 100.0, 346)!!
        assertEquals(346, end.mirek)
        assertEquals(100.0, end.brightness!!, 1e-9)
    }
}
