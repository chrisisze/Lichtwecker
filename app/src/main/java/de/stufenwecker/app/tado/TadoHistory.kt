package de.stufenwecker.app.tado

import org.json.JSONObject
import java.time.Instant

/** Ein Messpunkt: Zeit in Millisekunden, Wert in °C oder Prozent. */
data class Point(val t: Long, val v: Double)

data class History(val temp: List<Point>, val humidity: List<Point>) {
    fun isEmpty() = temp.isEmpty() && humidity.isEmpty()

    operator fun plus(o: History) =
        History((temp + o.temp).sortedBy { it.t }.distinctBy { it.t }, (humidity + o.humidity).sortedBy { it.t }.distinctBy { it.t })

    fun since(from: Long) = History(temp.filter { it.t >= from }, humidity.filter { it.t >= from })

    /** Kompakt für den Zwischenspeicher: "t:v;t:v|t:v;t:v". */
    fun encode(): String = listOf(temp, humidity).joinToString("|") { list -> list.joinToString(";") { "${it.t}:${it.v}" } }

    companion object {
        val EMPTY = History(emptyList(), emptyList())

        fun decode(s: String?): History {
            if (s.isNullOrEmpty()) return EMPTY
            val parts = s.split("|")
            fun list(p: String?) = p.orEmpty().split(";").mapNotNull { e ->
                val (t, v) = e.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
                val tl = t.toLongOrNull(); val vd = v.toDoubleOrNull()
                if (tl == null || vd == null) null else Point(tl, vd)
            }
            return History(list(parts.getOrNull(0)), list(parts.getOrNull(1)))
        }

        /** Liest den Tado-dayReport: measuredData.insideTemperature und measuredData.humidity. */
        fun parseDayReport(json: String): History {
            val m = JSONObject(json).optJSONObject("measuredData") ?: return EMPTY
            val temp = points(m.optJSONObject("insideTemperature")) { v ->
                when (v) {
                    is JSONObject -> v.optDouble("celsius")
                    is Number -> v.toDouble()
                    else -> Double.NaN
                }
            }
            val hum = points(m.optJSONObject("humidity")) { v ->
                val x = when (v) {
                    is Number -> v.toDouble()
                    is JSONObject -> v.optDouble("percentage")
                    else -> Double.NaN
                }
                // Tado liefert die Feuchte als Anteil (0,55), angezeigt wird Prozent
                if (x <= 1.0) x * 100 else x
            }
            return History(temp, hum)
        }

        private fun points(series: JSONObject?, value: (Any?) -> Double): List<Point> {
            val arr = series?.optJSONArray("dataPoints") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val t = try { Instant.parse(o.optString("timestamp")).toEpochMilli() } catch (_: Exception) { return@mapNotNull null }
                val v = value(o.opt("value"))
                if (v.isNaN()) null else Point(t, v)
            }.sortedBy { it.t }
        }
    }
}
