package de.stufenwecker.app

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TimeFormat {
    private val hm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMAN)

    fun hm(hour: Int, minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

    fun clock(millis: Long): String = hm.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

    /** "in 7 Std. 12 Min." */
    fun until(now: Long, target: Long): String {
        val minutes = ((target - now) + 59_999) / 60_000
        val h = minutes / 60
        val m = minutes % 60
        val text = when {
            minutes < 1 -> "weniger als 1 Min."
            h == 0L -> "$m Min."
            m == 0L -> "$h Std."
            else -> "$h Std. $m Min."
        }
        return "in $text"
    }
}
