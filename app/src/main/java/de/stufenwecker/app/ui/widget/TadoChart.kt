package de.stufenwecker.app.ui.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import de.stufenwecker.app.tado.History
import de.stufenwecker.app.tado.Point
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Zeichnet Temperatur (orange, Achse links) und Luftfeuchtigkeit (blau, Achse rechts) der letzten 24 Stunden. */
object TadoChart {
    const val TEMP_COLOR = 0xFFFFB067.toInt()
    const val HUM_COLOR = 0xFF6FB7FF.toInt()
    private const val GRID = 0x33FFFFFF
    private const val LABEL = 0xB3FFFFFF.toInt()

    fun draw(widthPx: Int, heightPx: Int, density: Float, h: History, from: Long, to: Long): Bitmap {
        val w = max(widthPx, 120)
        val ht = max(heightPx, 60)
        val bmp = Bitmap.createBitmap(w, ht, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * density; color = LABEL }
        val left = 30 * density
        val right = w - 28 * density
        val top = 6 * density
        val bottom = ht - 15 * density
        if (right <= left || bottom <= top) return bmp

        fun x(t: Long) = left + (right - left) * ((t - from).toFloat() / (to - from))

        // Skalen: Temperatur auf halbe Grad, Feuchte auf 5 % gerundet, mit etwas Luft
        val (tMin, tMax) = range(h.temp, 0.5, 2.0, 18.0, 22.0)
        val (hMin, hMax) = range(h.humidity, 5.0, 10.0, 40.0, 60.0)
        fun yT(v: Double) = (bottom - (bottom - top) * ((v - tMin) / (tMax - tMin))).toFloat()
        fun yH(v: Double) = (bottom - (bottom - top) * ((v - hMin) / (hMax - hMin))).toFloat()

        val grid = Paint().apply { color = GRID; strokeWidth = 1 * density }
        for (i in 0..2) {
            val y = bottom - (bottom - top) * i / 2f
            c.drawLine(left, y, right, y, grid)
            text.color = TEMP_COLOR
            text.textAlign = Paint.Align.RIGHT
            c.drawText(num(tMin + (tMax - tMin) * i / 2) + "°", left - 4 * density, y + 3.5f * density, text)
            text.color = HUM_COLOR
            text.textAlign = Paint.Align.LEFT
            c.drawText(num(hMin + (hMax - hMin) * i / 2, 0) + "%", right + 4 * density, y + 3.5f * density, text)
        }

        // Stundenmarken alle 6 Stunden
        text.color = LABEL
        text.textAlign = Paint.Align.CENTER
        val zone = ZoneId.systemDefault()
        var mark = Instant.ofEpochMilli(from).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        while (mark.hour % 6 != 0) mark = mark.plusHours(1)
        while (mark.toInstant().toEpochMilli() < to) {
            val xm = x(mark.toInstant().toEpochMilli())
            c.drawLine(xm, top, xm, bottom, grid)
            c.drawText("%02d".format(mark.hour), xm, ht - 3 * density, text)
            mark = mark.plusHours(6)
        }

        if (h.isEmpty()) {
            text.textAlign = Paint.Align.CENTER
            c.drawText("Noch keine Messwerte", (left + right) / 2, (top + bottom) / 2, text)
            return bmp
        }

        // Feuchte gestrichelt, Temperatur durchgezogen mit Verlauf darunter
        line(h.humidity, ::x, ::yH)?.let {
            c.drawPath(it, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = HUM_COLOR; strokeWidth = 1.6f * density
                pathEffect = DashPathEffect(floatArrayOf(4 * density, 3 * density), 0f)
            })
        }
        line(h.temp, ::x, ::yT)?.let { path ->
            val fill = Path(path).apply {
                lineTo(x(h.temp.last().t), bottom); lineTo(x(h.temp.first().t), bottom); close()
            }
            c.drawPath(fill, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, top, 0f, bottom, 0x55FFB067, 0x00FFB067, Shader.TileMode.CLAMP)
            })
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = TEMP_COLOR; strokeWidth = 2.2f * density
                strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
            })
        }
        return bmp
    }

    private fun line(points: List<Point>, x: (Long) -> Float, y: (Double) -> Float): Path? {
        if (points.isEmpty()) return null
        val p = Path()
        var last: Point? = null
        points.forEach { pt ->
            // Lücke über einer Stunde (Thermostat offline) nicht überbrücken
            if (last == null || pt.t - last!!.t > 60 * 60_000L) p.moveTo(x(pt.t), y(pt.v)) else p.lineTo(x(pt.t), y(pt.v))
            last = pt
        }
        return p
    }

    private fun range(points: List<Point>, step: Double, minSpan: Double, defMin: Double, defMax: Double): Pair<Double, Double> {
        if (points.isEmpty()) return defMin to defMax
        var lo = floor(points.minOf { it.v } / step) * step
        var hi = ceil(points.maxOf { it.v } / step) * step
        if (hi - lo < minSpan) {
            val mid = (hi + lo) / 2
            lo = floor((mid - minSpan / 2) / step) * step
            hi = lo + ceil(minSpan / step) * step
        }
        return lo to hi
    }

    fun num(v: Double, decimals: Int = 1): String =
        String.format(java.util.Locale.GERMAN, "%.${decimals}f", v).let { if (decimals > 0) it.removeSuffix(",0") else it }
}
