package de.stufenwecker.app.tado

import android.content.Context
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.service.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

/** Schaltet die Heizung zum Wecker ein: einmal, mit bis zu drei Versuchen, falls das WLAN noch schläft. */
object TadoHeater {
    suspend fun heatForAlarm(context: Context, alarmId: Int, wake: Long) {
        val alarm = AlarmStore.get(alarmId) ?: return
        if (!alarm.enabled || !alarm.heatEnabled || wake <= alarm.lastHandled) return
        heatNow(context, "Wecker ${TimeFormat.clock(wake)}")
    }

    /** Gibt die Meldung zurück, die auch unter "Zuletzt" steht. */
    suspend fun heatNow(context: Context, reason: String): String {
        val cfg = SettingsStore.current.tado
        val client = TadoClient(context)
        if (!client.isConnected || !cfg.hasZone) return "Tado ist nicht eingerichtet".also(SessionState::setTadoResult)
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                client.heat(cfg.zoneId, cfg.celsius, cfg.durationMin)
                val text = "$reason: ${cfg.zoneName} auf ${format(cfg.celsius)} um ${TimeFormat.clock(System.currentTimeMillis())}"
                SessionState.setTadoResult(text)
                return text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) delay(8_000L)
            }
        }
        val text = "$reason: Heizung nicht erreicht (${lastError?.message})"
        SessionState.setTadoResult(text)
        return text
    }

    fun format(celsius: Double) = String.format(Locale.GERMAN, "%.1f °C", celsius)
}
