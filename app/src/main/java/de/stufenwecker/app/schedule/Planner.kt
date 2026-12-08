package de.stufenwecker.app.schedule

import de.stufenwecker.app.data.Alarm
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Nächstes Klingeln und wann davor Licht und Heizung starten. */
data class Plan(val wake: Long, val lightAt: Long?, val heatAt: Long?)

object Planner {
    val dayNames = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    /** Uhrzeit minus Minuten, über Mitternacht hinweg. */
    fun minus(hour: Int, minute: Int, minutes: Int): Pair<Int, Int> {
        val t = (((hour * 60 + minute - minutes) % 1440) + 1440) % 1440
        return t / 60 to t % 60
    }

    /** "Einmalig", "Täglich", "Mo–Fr", "Sa, So", … */
    fun daysLabel(days: Int): String {
        val mask = days and 127
        if (mask == 0) return "Einmalig"
        if (mask == 127) return "Täglich"
        val parts = mutableListOf<String>()
        var i = 0
        while (i < 7) {
            if (((1 shl i) and mask) == 0) { i++; continue }
            var end = i
            while (end + 1 < 7 && ((1 shl (end + 1)) and mask) != 0) end++
            parts += when (end - i) {
                0 -> dayNames[i]
                1 -> "${dayNames[i]}, ${dayNames[end]}"
                else -> "${dayNames[i]}–${dayNames[end]}"
            }
            i = end + 1
        }
        return parts.joinToString(", ")
    }

    /** Nächste Weckzeit nach now (und nach dem zuletzt erledigten Klingeln). */
    fun nextWake(alarm: Alarm, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val from = maxOf(now, alarm.lastHandled)
        val time = LocalTime.of(alarm.hour, alarm.minute)
        var date = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        repeat(9) {
            val bit = 1 shl (date.dayOfWeek.value - 1)
            if (alarm.days == 0 || (bit and alarm.days) != 0) {
                val at = ZonedDateTime.of(date, time, zone).toInstant().toEpochMilli()
                if (at > from) return at
            }
            date = date.plusDays(1)
        }
        error("Keine Weckzeit gefunden")
    }

    fun plan(alarm: Alarm, wake: Long, hueReady: Boolean, heatLeadMin: Int?): Plan = Plan(
        wake = wake,
        lightAt = if (alarm.lightEnabled && hueReady) wake - alarm.lightLeadMin * 60_000L else null,
        heatAt = if (alarm.heatEnabled && heatLeadMin != null) wake - heatLeadMin * 60_000L else null,
    )
}
