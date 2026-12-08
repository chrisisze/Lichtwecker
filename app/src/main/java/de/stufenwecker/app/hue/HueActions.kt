package de.stufenwecker.app.hue

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import de.stufenwecker.app.data.AppSettings
import de.stufenwecker.app.data.HueConfig
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.service.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

object HueActions {
    fun client(cfg: HueConfig) = HueClient(
        cfg.bridgeIp, cfg.appKey, cfg.bridgeId.ifBlank { null }, cfg.certFingerprint.ifBlank { null },
    ) { fingerprint ->
        SettingsStore.update { s ->
            if (s.hue.certFingerprint == fingerprint) s else s.copy(hue = s.hue.copy(certFingerprint = fingerprint))
        }
    }

    /** Bridges im WLAN per mDNS (_hue._tcp), höchstens timeoutMs lang. */
    suspend fun discover(context: Context, timeoutMs: Long = 6000L): List<FoundBridge> {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) { found.trySend(serviceInfo) }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { found.close() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        val result = mutableListOf<FoundBridge>()
        nsd.discoverServices("_hue._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            withTimeoutOrNull(timeoutMs) {
                for (service in found) {
                    val resolved = resolve(nsd, service) ?: continue
                    val ip = hostOf(resolved) ?: continue
                    val id = resolved.attributes["bridgeid"]?.let { String(it) }
                    if (result.none { it.ip == ip }) result += FoundBridge(ip, id, resolved.serviceName)
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun hostOf(info: NsdServiceInfo): String? =
        if (Build.VERSION.SDK_INT >= 34) info.hostAddresses.firstOrNull()?.hostAddress else info.host?.hostAddress

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? {
        val done = CompletableDeferred<NsdServiceInfo?>()
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { done.complete(null) }
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) { done.complete(serviceInfo) }
        }
        return try {
            if (Build.VERSION.SDK_INT >= 34) nsd.resolveService(service, Executors.newSingleThreadExecutor(), listener)
            else nsd.resolveService(service, listener)
            withTimeoutOrNull(3000L) { done.await() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Verbindung zur gekoppelten Bridge. Antwortet sie unter der alten IP nicht, wird sie per mDNS anhand ihrer ID
     * neu gesucht und die neue IP gespeichert.
     */
    suspend fun connect(context: Context, settings: AppSettings): HueClient {
        val cfg = settings.hue
        val first = client(cfg)
        val error = try {
            first.config(); return first
        } catch (e: CancellationException) {
            throw e
        } catch (e: HueException) {
            throw e
        } catch (e: Exception) {
            e
        }
        val match = discover(context).firstOrNull { it.id != null && it.id.equals(cfg.bridgeId, ignoreCase = true) }
            ?: throw HueException("Bridge nicht erreichbar (${error.message})")
        SettingsStore.update { it.copy(hue = it.hue.copy(bridgeIp = match.ip)) }
        return client(SettingsStore.current.hue)
    }

    private suspend fun selectedLights(client: HueClient, cfg: HueConfig): List<HueLight> {
        val ids = cfg.lights.map { it.id }.toSet()
        return client.lights().filter { it.id in ids }
    }

    /** Setzt alle Lampen auf den Stand bei p; true, wenn alle Anfragen geklappt haben. */
    suspend fun applyProgress(client: HueClient, lights: List<HueLight>, p: Double, settings: AppSettings, durationMs: Long): Boolean {
        var allOk = true
        for (light in lights) {
            val state = SunriseCurve.state(light, p, settings.endBrightnessPct, settings.endMirek) ?: continue
            try {
                client.put(light.id, HueClient.stateJson(state, durationMs))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                allOk = false
            }
            delay(120)
        }
        return allOk
    }

    /**
     * Der Sonnenaufgang von lightAt bis wake. Schritte alle (Dauer/90), mindestens 5 und höchstens 30 Sekunden, jeweils
     * mit weichem Übergang bis zum nächsten Schritt. Gibt eine kurze Meldung für "Zuletzt" zurück.
     */
    suspend fun runSunrise(context: Context, settings: AppSettings, lightAt: Long, wake: Long): String {
        var client = try {
            connect(context, settings)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Bridge nicht erreichbar (${e.message})"
        }
        val lights = try {
            selectedLights(client, settings.hue)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Lampen konnten nicht geladen werden (${e.message})"
        }
        if (lights.isEmpty()) return "Die ausgewählten Lampen gibt es nicht mehr – bitte neu auswählen"
        val span = wake - lightAt
        val step = (span / 90).coerceIn(5_000L, 30_000L)
        fun progressAt(t: Long) = if (wake <= lightAt) 1.0 else ((t - lightAt).toDouble() / span).coerceIn(0.0, 1.0)

        var hadGap = !applyProgress(client, lights, progressAt(System.currentTimeMillis()), settings, 1500L)
        var failures = 0
        delay(1500L)
        while (true) {
            val now = System.currentTimeMillis()
            if (now >= wake) break
            val next = minOf(now + step, wake)
            val ok = applyProgress(client, lights, progressAt(next), settings, next - now)
            if (ok) failures = 0 else { failures++; hadGap = true }
            if (failures >= 3) {
                failures = 0
                runCatching { client = connect(context, SettingsStore.current) }
            }
            delay((next - System.currentTimeMillis()).coerceAtLeast(0L))
        }
        if (!applyProgress(client, lights, 1.0, settings, 1000L)) hadGap = true
        val count = if (lights.size == 1) "1 Lampe" else "${lights.size} Lampen"
        return "Sonnenaufgang mit $count" + if (hadGap) ", zeitweise ohne Verbindung" else ""
    }

    /** Das Licht wie am Ende des Sonnenaufgangs. */
    suspend fun applyEnd(context: Context, settings: AppSettings) {
        runCatching {
            val client = connect(context, settings)
            applyProgress(client, selectedLights(client, settings.hue), 1.0, settings, 2000L)
        }
    }

    suspend fun lightsOff(context: Context, settings: AppSettings, durationMs: Long = 2000L): Boolean = try {
        val client = connect(context, settings)
        var ok = true
        for (light in settings.hue.lights) {
            try { client.setOn(light.id, false, durationMs) } catch (e: CancellationException) { throw e } catch (_: Exception) { ok = false }
            delay(120)
        }
        ok
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Widget und Knopf: brennt eine der Lampen, gehen alle aus, sonst alle an (Licht wie am Ende). */
    suspend fun toggle(context: Context) {
        val settings = SettingsStore.current
        if (!settings.hue.isReady || SessionState.lightsBusy.value) return
        SessionState.lightsBusy.value = true
        try {
            val client = connect(context, settings)
            val lights = selectedLights(client, settings.hue)
            if (lights.any { it.isOn }) {
                for (l in lights) { runCatching { client.setOn(l.id, false, 400L) }; delay(120) }
            } else {
                applyProgress(client, lights, 1.0, settings, 400L)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SessionState.setHueResult("Licht schalten: ${e.message}")
        } finally {
            SessionState.lightsBusy.value = false
        }
    }
}
