package de.stufenwecker.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ein Wecker. hour/minute ist die Zeit, zu der das Handy klingelt; days ist eine Bitmaske Mo=1 … So=64
 * (0 heißt einmalig). Der Sonnenaufgang beginnt lightLeadMin Minuten vorher, die Heizung heatLeadMin Minuten vorher.
 */
data class Alarm(
    val id: Int = 0,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Int = 0,
    val enabled: Boolean = true,
    val label: String = "",
    val lightEnabled: Boolean = true,
    val lightLeadMin: Int = 30,
    val lastHandled: Long = 0L,
    val snoozeUntil: Long = 0L,
    val snoozeWake: Long = 0L,
    val heatEnabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("hour", hour).put("minute", minute).put("days", days).put("enabled", enabled)
        .put("label", label).put("lightEnabled", lightEnabled).put("lightLeadMin", lightLeadMin)
        .put("lastHandled", lastHandled).put("snoozeUntil", snoozeUntil).put("snoozeWake", snoozeWake)
        .put("heatEnabled", heatEnabled)

    companion object {
        fun fromJson(o: JSONObject) = Alarm(
            id = o.getInt("id"),
            hour = o.optInt("hour", 7),
            minute = o.optInt("minute", 0),
            days = o.optInt("days", 0),
            enabled = o.optBoolean("enabled", true),
            label = o.optString("label", ""),
            lightEnabled = o.optBoolean("lightEnabled", true),
            lightLeadMin = o.optInt("lightLeadMin", 30),
            lastHandled = o.optLong("lastHandled", 0L),
            snoozeUntil = o.optLong("snoozeUntil", 0L),
            snoozeWake = o.optLong("snoozeWake", 0L),
            heatEnabled = o.optBoolean("heatEnabled", true),
        )
    }
}

/** Licht am Ende des Sonnenaufgangs, wie die gleichnamigen Hue-Szenen (Mired und Helligkeit in %). */
enum class EndScene(val key: String, val title: String, val mirek: Int, val brightness: Int) {
    READ("read", "Lesen", 346, 100),
    BRIGHT("bright", "Hell", 366, 100),
    CONCENTRATE("concentrate", "Konzentrieren", 233, 100),
    ENERGIZE("energize", "Energie tanken", 156, 100),
    CUSTOM("custom", "Eigene", 0, 0);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: READ
    }
}

data class HueLightRef(val id: String, val name: String)

data class HueConfig(
    val bridgeIp: String = "",
    val bridgeId: String = "",
    val bridgeName: String = "",
    val appKey: String = "",
    val certFingerprint: String = "",
    val lights: List<HueLightRef> = emptyList(),
) {
    val isPaired get() = bridgeIp.isNotBlank() && appKey.isNotBlank()
    val isReady get() = isPaired && lights.isNotEmpty()

    fun toJson(): JSONObject = JSONObject()
        .put("bridgeIp", bridgeIp).put("bridgeId", bridgeId).put("bridgeName", bridgeName)
        .put("appKey", appKey).put("certFingerprint", certFingerprint)
        .put("lights", JSONArray(lights.map { JSONObject().put("id", it.id).put("name", it.name) }))

    companion object {
        fun fromJson(o: JSONObject?): HueConfig {
            if (o == null) return HueConfig()
            val arr = o.optJSONArray("lights") ?: JSONArray()
            val lights = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { HueLightRef(it.optString("id"), it.optString("name")) }
            }
            return HueConfig(
                o.optString("bridgeIp"), o.optString("bridgeId"), o.optString("bridgeName"),
                o.optString("appKey"), o.optString("certFingerprint"), lights,
            )
        }
    }
}

/**
 * Tado (ältere Generation, V3+): welcher Raum wie warm wird und wie lange vor dem Klingeln.
 * Nach durationMin Minuten übernimmt wieder der normale Tado-Zeitplan. Die Anmeldedaten liegen getrennt (TadoClient).
 */
data class TadoConfig(
    val enabled: Boolean = false,
    val zoneId: Int = -1,
    val zoneName: String = "",
    val celsius: Double = 21.0,
    val leadMin: Int = 30,
    val durationMin: Int = 90,
) {
    val hasZone get() = zoneId >= 0

    fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled).put("zoneId", zoneId).put("zoneName", zoneName)
        .put("celsius", celsius).put("leadMin", leadMin).put("durationMin", durationMin)

    companion object {
        fun fromJson(o: JSONObject?): TadoConfig {
            if (o == null) return TadoConfig()
            return TadoConfig(
                o.optBoolean("enabled", false), o.optInt("zoneId", -1), o.optString("zoneName", ""),
                o.optDouble("celsius", 21.0), o.optInt("leadMin", 30), o.optInt("durationMin", 90),
            )
        }
    }
}

data class AppSettings(
    val lightLeadMin: Int = 30,
    val endScene: EndScene = EndScene.READ,
    val endBrightness: Int = 100,
    val endKelvin: Int = 4000,
    val lightsOffOnSet: Boolean = true,
    val ringtoneUri: String = "",
    val ringtoneTitle: String = "",
    val crescendoSec: Int = 60,
    val vibrate: Boolean = true,
    val snoozeMin: Int = 9,
    val ringTimeoutMin: Int = 20,
    val hue: HueConfig = HueConfig(),
    val tado: TadoConfig = TadoConfig(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("lightLeadMin", lightLeadMin).put("endScene", endScene.key).put("endBrightness", endBrightness)
        .put("endKelvin", endKelvin).put("lightsOffOnSet", lightsOffOnSet).put("ringtoneUri", ringtoneUri)
        .put("ringtoneTitle", ringtoneTitle).put("crescendoSec", crescendoSec).put("vibrate", vibrate)
        .put("snoozeMin", snoozeMin).put("ringTimeoutMin", ringTimeoutMin).put("hue", hue.toJson())
        .put("tado", tado.toJson())

    /** Helligkeit (%) und Mired am Ende des Sonnenaufgangs. */
    val endBrightnessPct: Double get() = if (endScene == EndScene.CUSTOM) endBrightness.toDouble() else endScene.brightness.toDouble()
    val endMirek: Int get() = if (endScene == EndScene.CUSTOM) Math.round(1_000_000.0 / endKelvin).toInt() else endScene.mirek

    companion object {
        fun fromJson(o: JSONObject): AppSettings {
            val d = AppSettings()
            return AppSettings(
                lightLeadMin = o.optInt("lightLeadMin", d.lightLeadMin),
                endScene = EndScene.of(o.optString("endScene", d.endScene.key)),
                endBrightness = o.optInt("endBrightness", d.endBrightness),
                endKelvin = o.optInt("endKelvin", d.endKelvin),
                lightsOffOnSet = o.optBoolean("lightsOffOnSet", d.lightsOffOnSet),
                ringtoneUri = o.optString("ringtoneUri", ""),
                ringtoneTitle = o.optString("ringtoneTitle", ""),
                crescendoSec = o.optInt("crescendoSec", d.crescendoSec),
                vibrate = o.optBoolean("vibrate", d.vibrate),
                snoozeMin = o.optInt("snoozeMin", d.snoozeMin),
                ringTimeoutMin = o.optInt("ringTimeoutMin", d.ringTimeoutMin),
                hue = HueConfig.fromJson(o.optJSONObject("hue")),
                tado = TadoConfig.fromJson(o.optJSONObject("tado")),
            )
        }
    }
}
