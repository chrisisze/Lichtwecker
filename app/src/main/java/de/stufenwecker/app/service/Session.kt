package de.stufenwecker.app.service

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Phase { NONE, SUNRISE, RING;
    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } }
}

enum class EndReason { DISMISSED, TIMEOUT }

/** Der laufende Ablauf eines Weckers: alarmId -1 ist der Probelauf. */
data class ActiveSession(
    val alarmId: Int,
    val wake: Long,
    val label: String,
    val phase: Phase,
    val isTest: Boolean,
    val lightAt: Long?,
)

/** Was die Oberfläche über den Ablauf wissen muss, und die letzten Ergebnisse von Hue und Tado. */
object SessionState {
    lateinit var prefs: SharedPreferences
    val active = MutableStateFlow<ActiveSession?>(null)
    private val _lastHue = MutableStateFlow("")
    val lastHueResult: StateFlow<String> = _lastHue.asStateFlow()
    private val _lastTado = MutableStateFlow("")
    val lastTadoResult: StateFlow<String> = _lastTado.asStateFlow()
    /** true, solange die Lampen per Knopf geschaltet werden. */
    val lightsBusy = MutableStateFlow(false)

    fun init(p: SharedPreferences) {
        prefs = p
        active.value = null
        lightsBusy.value = false
        _lastHue.value = p.getString("lastHueResult", "") ?: ""
        _lastTado.value = p.getString("lastTadoResult", "") ?: ""
    }

    fun setHueResult(text: String) {
        _lastHue.value = text
        prefs.edit().putString("lastHueResult", text).apply()
    }

    fun setTadoResult(text: String) {
        _lastTado.value = text
        prefs.edit().putString("lastTadoResult", text).apply()
    }
}
