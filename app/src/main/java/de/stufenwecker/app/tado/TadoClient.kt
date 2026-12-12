package de.stufenwecker.app.tado

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Tado der älteren Generation (V3+, my.tado.com) mit der Anmeldung per Gerätecode, die Tado seit 2025 verlangt.
 * Ohne Auto-Assist erlaubt Tado rund 100 Anfragen am Tag; ein Vorheizen braucht eine, mit erneuertem Token zwei.
 * Das Refresh-Token dreht sich bei jeder Erneuerung und wird sofort gespeichert.
 */
class TadoClient(context: Context) {
    private val prefs = context.applicationContext.createDeviceProtectedStorageContext()
        .getSharedPreferences("tado", Context.MODE_PRIVATE)

    data class DeviceLogin(val deviceCode: String, val url: String, val userCode: String?, val intervalSec: Int, val expiresInSec: Int)
    data class Zone(val id: Int, val name: String)
    data class Home(val id: Int, val name: String)

    class HttpError(val status: Int, val body: String) : IOException("Tado meldet Fehler $status")

    val isConnected: Boolean get() = prefs.getString(REFRESH, null) != null && homeId >= 0
    val isLoggedIn: Boolean get() = prefs.getString(REFRESH, null) != null
    val homeId: Int get() = prefs.getInt(HOME, -1)
    val homeName: String get() = prefs.getString(HOME_NAME, "") ?: ""

    suspend fun startLogin(): DeviceLogin {
        val a = form("device_authorize", mapOf("client_id" to CLIENT_ID, "scope" to "offline_access"))
        return DeviceLogin(
            a.getString("device_code"), a.getString("verification_uri_complete"),
            a.optString("user_code").ifBlank { null }, a.optInt("interval", 5), a.optInt("expires_in", 300),
        )
    }

    /** true, sobald zugestimmt wurde; false, solange Tado noch auf die Zustimmung wartet. */
    suspend fun pollLogin(deviceCode: String): Boolean {
        val a = try {
            form("token", mapOf("client_id" to CLIENT_ID, "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))
        } catch (e: HttpError) {
            if (e.body.contains("authorization_pending") || e.body.contains("slow_down")) return false
            throw IOException("Anmeldung abgelaufen oder abgelehnt, bitte nochmal von vorn")
        }
        store(a)
        val home = homes().firstOrNull() ?: throw IOException("Kein Zuhause im Tado-Konto")
        selectHome(home)
        return true
    }

    /** Alle Zuhause des Tado-Kontos. */
    suspend fun homes(): List<Home> {
        val arr = JSONObject(call("GET", "$API/me", null, null, bearer())).optJSONArray("homes") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .map { Home(it.getInt("id"), it.optString("name").ifBlank { "Zuhause ${it.getInt("id")}" }) }
    }

    fun selectHome(home: Home) {
        prefs.edit().putInt(HOME, home.id).putString(HOME_NAME, home.name).commit()
    }

    fun disconnect() {
        prefs.edit().clear().commit()
    }

    suspend fun zones(): List<Zone> {
        val arr = JSONArray(call("GET", "$API/homes/$homeId/zones", null, null, bearer()))
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("type") == "HEATING" }
            .map { Zone(it.getInt("id"), it.optString("name")) }
    }

    /** Zieltemperatur für minutes Minuten; danach übernimmt wieder der Tado-Zeitplan. */
    suspend fun heat(zoneId: Int, celsius: Double, minutes: Int) {
        val body = JSONObject()
            .put("setting", JSONObject().put("type", "HEATING").put("power", "ON")
                .put("temperature", JSONObject().put("celsius", celsius)))
            .put("termination", JSONObject().put("type", "TIMER").put("durationInSeconds", minutes * 60))
        call("PUT", "$API/homes/$homeId/zones/$zoneId/overlay", body.toString(), "application/json", bearer())
    }

    /** Hebt eine manuelle Einstellung auf, der Zeitplan gilt wieder. */
    suspend fun resume(zoneId: Int) {
        call("DELETE", "$API/homes/$homeId/zones/$zoneId/overlay", null, null, bearer())
    }

    /** Messwerte eines Tages (yyyy-MM-dd): Raumtemperatur und Luftfeuchtigkeit etwa alle 15 Minuten, eine Anfrage. */
    suspend fun dayReport(zoneId: Int, date: String): String =
        call("GET", "$API/homes/$homeId/zones/$zoneId/dayReport?date=$date", null, null, bearer())

    private suspend fun bearer(): String {
        if (System.currentTimeMillis() > prefs.getLong(EXPIRES, 0L) - 60_000L) {
            val refresh = prefs.getString(REFRESH, null) ?: throw IOException("Tado ist nicht verbunden")
            val a = try {
                form("token", mapOf("client_id" to CLIENT_ID, "grant_type" to "refresh_token", "refresh_token" to refresh))
            } catch (e: HttpError) {
                if (e.status in 400..403) throw IOException("Tado-Anmeldung abgelaufen, bitte neu verbinden")
                throw e
            }
            store(a)
        }
        return prefs.getString(ACCESS, null) ?: throw IOException("Tado ist nicht verbunden")
    }

    private fun store(a: JSONObject) {
        prefs.edit()
            .putString(ACCESS, a.getString("access_token"))
            .putString(REFRESH, a.getString("refresh_token"))
            .putLong(EXPIRES, System.currentTimeMillis() + a.optInt("expires_in", 600) * 1000L)
            .commit()
    }

    private suspend fun form(path: String, data: Map<String, String>): JSONObject {
        val body = data.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        return JSONObject(call("POST", "$LOGIN/$path", body, "application/x-www-form-urlencoded", null))
    }

    private suspend fun call(method: String, url: String, body: String?, type: String?, token: String?): String =
        withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000
                c.readTimeout = 15_000
                c.setRequestProperty("Accept", "application/json")
                token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", type)
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val status = c.responseCode
                val text = (if (status < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (status >= 400) throw HttpError(status, text)
                text
            } finally {
                c.disconnect()
            }
        }

    companion object {
        private const val LOGIN = "https://login.tado.com/oauth2"
        private const val API = "https://my.tado.com/api/v2"
        // die öffentliche Client-ID der Tado-App für die Anmeldung mit Gerätecode
        private const val CLIENT_ID = "1bb50063-6b0c-4d11-bd99-387f4a91cc46"
        private const val ACCESS = "access"
        private const val REFRESH = "refresh"
        private const val EXPIRES = "expires"
        private const val HOME = "home"
        private const val HOME_NAME = "homeName"
    }
}
