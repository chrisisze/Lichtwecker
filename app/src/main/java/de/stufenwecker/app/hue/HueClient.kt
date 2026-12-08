package de.stufenwecker.app.hue

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class HueException(message: String, val linkButton: Boolean = false) : Exception(message)

data class BridgeConfig(val bridgeId: String, val name: String, val modelId: String)
data class FoundBridge(val ip: String, val id: String?, val name: String?)
data class HueLight(
    val id: String, val name: String, val ownerId: String, val dimmable: Boolean, val hasColor: Boolean,
    val hasColorTemp: Boolean, val mirekMin: Int, val mirekMax: Int, val isOn: Boolean,
)
data class HueRoom(val id: String, val name: String, val deviceIds: Set<String>)
data class LightState(val brightness: Double? = null, val x: Double? = null, val y: Double? = null, val mirek: Int? = null)

/**
 * Die Bridge prüft ein selbst signiertes Zertifikat. Beim ersten Kontakt muss sein CN zur Bridge-ID passen; danach
 * gilt nur noch genau dieser Fingerabdruck (SHA-256), der über onFingerprint gespeichert wird.
 */
private class PinningTrustManager(
    private val bridgeId: String?,
    @Volatile private var fingerprint: String?,
    private val onFingerprint: (String) -> Unit,
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Nicht unterstützt")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val cert = chain?.firstOrNull() ?: throw CertificateException("Kein Zertifikat")
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
        if (digest == fingerprint) return
        val cn = cert.subjectX500Principal.name.split(',').map { it.trim() }
            .firstOrNull { it.startsWith("CN=", ignoreCase = true) }?.substring(3)
        val matches = bridgeId != null && cn != null && cn.equals(bridgeId, ignoreCase = true)
        if (fingerprint != null && !matches) throw CertificateException("Das Zertifikat gehört nicht zur gekoppelten Bridge")
        fingerprint = digest
        onFingerprint(digest)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
}

class HueClient(ip: String, private val appKey: String, bridgeId: String?, fingerprint: String?, onFingerprint: (String) -> Unit) {
    private val base = "https://" + if (ip.contains(':')) "[$ip]" else ip
    private val http: OkHttpClient

    init {
        val trust = PinningTrustManager(bridgeId, fingerprint, onFingerprint)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        http = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun call(method: String, path: String, body: String?, auth: Boolean): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(base + path)
            .method(method, body?.toRequestBody(JSON))
        if (auth) builder.header("hue-application-key", appKey)
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string() ?: ""
            when (response.code) {
                401, 403 -> throw HueException("Die App ist nicht mehr bei der Bridge angemeldet. Bitte neu verbinden.")
                in 200..299 -> text
                else -> throw HueException("Die Bridge meldet Fehler ${response.code}")
            }
        }
    }

    suspend fun config(): BridgeConfig {
        val o = JSONObject(call("GET", "/api/0/config", null, false))
        return BridgeConfig(o.optString("bridgeid"), o.optString("name"), o.optString("modelid"))
    }

    /** Koppeln: braucht den gedrückten Link-Knopf der Bridge. Gibt den App-Schlüssel zurück. */
    suspend fun pair(deviceType: String): String {
        val body = JSONObject().put("devicetype", deviceType).put("generateclientkey", true).toString()
        val first = JSONArray(call("POST", "/api", body, false)).optJSONObject(0)
            ?: throw HueException("Unerwartete Antwort der Bridge")
        first.optJSONObject("success")?.optString("username")?.takeIf { it.isNotBlank() }?.let { return it }
        val error = first.optJSONObject("error")
        if (error?.optInt("type") == 101) throw HueException("Link-Knopf nicht gedrückt", linkButton = true)
        throw HueException(error?.optString("description")?.takeIf { it.isNotBlank() } ?: "Kopplung fehlgeschlagen")
    }

    private suspend fun resources(type: String): List<JSONObject> {
        val arr = JSONObject(call("GET", "/clip/v2/resource/$type", null, true)).optJSONArray("data") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    suspend fun lights(): List<HueLight> = resources("light").map { o ->
        val ct = o.optJSONObject("color_temperature")
        val schema = ct?.optJSONObject("mirek_schema")
        HueLight(
            id = o.optString("id"),
            name = o.optJSONObject("metadata")?.optString("name")?.takeIf { it.isNotBlank() } ?: "Lampe",
            ownerId = o.optJSONObject("owner")?.optString("rid") ?: "",
            dimmable = o.has("dimming"),
            hasColor = o.has("color"),
            hasColorTemp = ct != null,
            mirekMin = schema?.optInt("mirek_minimum", 153) ?: 153,
            mirekMax = schema?.optInt("mirek_maximum", 500) ?: 500,
            isOn = o.optJSONObject("on")?.optBoolean("on") ?: false,
        )
    }

    suspend fun rooms(): List<HueRoom> = resources("room").map { o ->
        val children = o.optJSONArray("children") ?: JSONArray()
        HueRoom(
            id = o.optString("id"),
            name = o.optJSONObject("metadata")?.optString("name")?.takeIf { it.isNotBlank() } ?: "Raum",
            deviceIds = (0 until children.length()).mapNotNull { children.optJSONObject(it)?.optString("rid") }.toSet(),
        )
    }

    suspend fun put(lightId: String, body: JSONObject) {
        call("PUT", "/clip/v2/resource/light/$lightId", body.toString(), true)
    }

    suspend fun identify(lightId: String) = put(lightId, JSONObject().put("identify", JSONObject().put("action", "identify")))

    suspend fun setOn(lightId: String, on: Boolean, durationMs: Long) = put(lightId, JSONObject()
        .put("on", JSONObject().put("on", on))
        .put("dynamics", JSONObject().put("duration", durationMs.coerceIn(0L, 600_000L))))

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Der Zustand einer Lampe als Anfrage, mit Übergangszeit in ms. */
        fun stateJson(state: LightState, durationMs: Long): JSONObject {
            val o = JSONObject().put("on", JSONObject().put("on", true))
            state.brightness?.let { o.put("dimming", JSONObject().put("brightness", Math.round(it * 100) / 100.0)) }
            if (state.x != null && state.y != null) {
                o.put("color", JSONObject().put("xy", JSONObject()
                    .put("x", Math.round(state.x * 10000) / 10000.0).put("y", Math.round(state.y * 10000) / 10000.0)))
            }
            state.mirek?.let { o.put("color_temperature", JSONObject().put("mirek", it)) }
            o.put("dynamics", JSONObject().put("duration", durationMs.coerceIn(0L, 600_000L)))
            return o
        }
    }
}
