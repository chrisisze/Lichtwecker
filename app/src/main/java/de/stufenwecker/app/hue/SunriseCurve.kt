package de.stufenwecker.app.hue

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Der Verlauf des Sonnenaufgangs über p = 0…1: erst tiefes Rot (bis 30 %), dann über warmes Orange zur Lichtfarbe
 * am Ende. Die Helligkeit steigt mit p^1,5 von 1 % auf die Endhelligkeit.
 */
object SunriseCurve {
    private const val WARM_MIREK = 1_000_000.0 / 1667.0

    fun brightness(p: Double, end: Double): Double = p.coerceIn(0.0, 1.0).pow(1.5) * (end - 1.0) + 1.0

    fun mirek(p: Double, endMirek: Double): Double {
        val q = p.coerceIn(0.0, 1.0)
        return if (q <= 0.3) WARM_MIREK else (endMirek - WARM_MIREK) * ((q - 0.3) / 0.7) + WARM_MIREK
    }

    /** CIE-xy einer Farbtemperatur (Kelvin), nach Kim et al. */
    fun xyOfKelvin(kelvin: Double): Pair<Double, Double> {
        val t = kelvin.coerceIn(1667.0, 25000.0)
        val x = if (t <= 4000.0) {
            -2.661239e8 / t.pow(3) - 234358.9 / t.pow(2) + 877.6956 / t + 0.17991
        } else {
            -3.0258469e9 / t.pow(3) + 2107037.9 / t.pow(2) + 222.6347 / t + 0.24039
        }
        val y = when {
            t <= 2222.0 -> -1.1063814 * x.pow(3) - 1.3481102 * x.pow(2) + 2.18555832 * x - 0.20219683
            t <= 4000.0 -> -0.9549476 * x.pow(3) - 1.37418593 * x.pow(2) + 2.09137015 * x - 0.16748867
            else -> 3.081758 * x.pow(3) - 5.8733867 * x.pow(2) + 3.75112997 * x - 0.37001483
        }
        return x to y
    }

    /** Zustand einer Lampe bei p; null, wenn eine reine An/Aus-Lampe noch aus bleibt. */
    fun state(light: HueLight, p: Double, endBrightness: Double, endMirek: Int): LightState? {
        val q = p.coerceIn(0.0, 1.0)
        val bri = brightness(q, endBrightness)
        if (light.hasColor && q < 1.0) {
            val xy = if (q < 0.3) {
                val (x, y) = xyOfKelvin(1667.0)
                val f = q / 0.3
                ((x - 0.66) * f + 0.66) to ((y - 0.325) * f + 0.325)
            } else {
                xyOfKelvin(1_000_000.0 / mirek(q, endMirek.toDouble()))
            }
            return LightState(brightness = bri, x = xy.first, y = xy.second)
        }
        if (light.hasColor || light.hasColorTemp) {
            val m = mirek(q, endMirek.toDouble()).roundToInt()
                .coerceIn(min(light.mirekMin, light.mirekMax), max(light.mirekMin, light.mirekMax))
            return LightState(brightness = bri, mirek = m)
        }
        if (light.dimmable) return LightState(brightness = bri)
        return if (q >= 1.0) LightState() else null
    }
}
