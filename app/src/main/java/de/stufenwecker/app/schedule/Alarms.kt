package de.stufenwecker.app.schedule

import android.content.Context
import android.app.NotificationManager
import de.stufenwecker.app.StufenweckerApp
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.Alarm
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.AppSettings
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.service.SessionState
import de.stufenwecker.app.service.WakeService
import kotlinx.coroutines.launch
import java.time.ZoneId

/** Was beim Stellen, Ändern und Löschen eines Weckers passiert. */
object Alarms {
    /** Lampen langsam ausschalten, wenn ein Wecker gestellt wird ("Gute Nacht"). */
    fun shouldDimOnSet(settings: AppSettings) =
        settings.lightsOffOnSet && settings.hue.isReady && SessionState.active.value == null

    fun dimLightsIfWanted(context: Context) {
        val settings = SettingsStore.current
        if (!shouldDimOnSet(settings)) return
        val app = context.applicationContext
        StufenweckerApp.scope.launch { HueActions.lightsOff(app, settings, 10_000L) }
    }

    /** Speichert einen Wecker, beendet einen laufenden Ablauf dazu und nimmt das Schlummern weg. */
    fun save(context: Context, alarm: Alarm): Alarm {
        if (SessionState.active.value?.alarmId == alarm.id) WakeService.dismiss(context)
        if (alarm.snoozeUntil > 0) context.getSystemService(NotificationManager::class.java)?.cancel(3)
        val lastHandled = AlarmStore.get(alarm.id)?.lastHandled ?: alarm.lastHandled
        val stored = AlarmStore.save(alarm.copy(lastHandled = lastHandled, snoozeUntil = 0L, snoozeWake = 0L))
        Scheduler.rescheduleAll(context)
        if (stored.enabled) dimLightsIfWanted(context)
        return stored
    }

    fun setEnabled(context: Context, alarm: Alarm, enabled: Boolean) = save(context, alarm.copy(enabled = enabled))

    fun delete(context: Context, alarm: Alarm) {
        if (SessionState.active.value?.alarmId == alarm.id) WakeService.dismiss(context)
        Scheduler.cancel(context, alarm.id)
        AlarmStore.delete(alarm.id)
        Scheduler.rescheduleAll(context)
    }

    /** "💡 06:30 · 🔥 06:30 · 📱 07:00 – in 7 Std." */
    fun summary(context: Context, alarm: Alarm, settings: AppSettings, goodNight: Boolean): String {
        val now = System.currentTimeMillis()
        val wake = Planner.nextWake(alarm, now, ZoneId.systemDefault())
        val plan = Planner.plan(alarm, wake, settings.hue.isReady, Scheduler.heatLeadMin(context))
        val parts = buildList {
            plan.lightAt?.let { add("💡 " + TimeFormat.clock(it)) }
            plan.heatAt?.let { add("🔥 " + TimeFormat.clock(it)) }
            add("📱 " + TimeFormat.clock(wake))
        }
        val text = parts.joinToString(" · ") + " – " + TimeFormat.until(now, wake)
        return if (goodNight) "$text. Gute Nacht, das Licht geht aus." else text
    }
}
