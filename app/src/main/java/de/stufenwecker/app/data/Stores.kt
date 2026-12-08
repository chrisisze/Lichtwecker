package de.stufenwecker.app.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Alle Wecker, sortiert nach Uhrzeit, gespeichert als JSON in den Einstellungen (geräteverschlüsselter Speicher). */
object AlarmStore {
    private lateinit var prefs: SharedPreferences
    private val _alarms = MutableStateFlow<List<Alarm>>(emptyList())
    val alarms: StateFlow<List<Alarm>> = _alarms.asStateFlow()

    fun init(p: SharedPreferences) {
        prefs = p
        _alarms.value = try {
            val arr = JSONArray(p.getString("alarms", "[]"))
            (0 until arr.length()).map { Alarm.fromJson(arr.getJSONObject(it)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun get(id: Int): Alarm? = _alarms.value.firstOrNull { it.id == id }

    private fun write(list: List<Alarm>) {
        val sorted = list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
        _alarms.value = sorted
        prefs.edit().putString("alarms", JSONArray(sorted.map { it.toJson() }).toString()).commit()
    }

    /** Speichert einen Wecker; id 0 bekommt die nächste freie Nummer. */
    @Synchronized
    fun save(alarm: Alarm): Alarm {
        val list = _alarms.value
        val stored = if (alarm.id == 0) alarm.copy(id = (list.maxOfOrNull { it.id } ?: 0) + 1) else alarm
        write(list.filter { it.id != stored.id } + stored)
        return stored
    }

    @Synchronized
    fun update(id: Int, change: (Alarm) -> Alarm) {
        val current = get(id) ?: return
        val changed = change(current)
        write(_alarms.value.map { if (it.id == id) changed else it })
    }

    @Synchronized
    fun delete(id: Int) = write(_alarms.value.filter { it.id != id })
}

object SettingsStore {
    private lateinit var prefs: SharedPreferences
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun init(p: SharedPreferences) {
        prefs = p
        _settings.value = try {
            p.getString("settings", null)?.let { AppSettings.fromJson(org.json.JSONObject(it)) } ?: AppSettings()
        } catch (_: Exception) {
            AppSettings()
        }
    }

    val current: AppSettings get() = _settings.value

    @Synchronized
    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_settings.value)
        if (next == _settings.value) return
        _settings.value = next
        prefs.edit().putString("settings", next.toJson().toString()).commit()
    }
}
