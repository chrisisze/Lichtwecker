package de.stufenwecker.app.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.service.Phase
import de.stufenwecker.app.tado.TadoClient
import de.stufenwecker.app.ui.MainActivity

/**
 * Stellt für jeden Wecker die genauen Alarme: Platz 0 Sonnenaufgang, 1 Heizung, 2 Klingeln (als Wecker, der in der
 * Statusleiste erscheint), 3 Klingeln nach dem Schlummern.
 */
object Scheduler {
    const val ACTION_PHASE = "de.stufenwecker.app.action.PHASE"
    const val ACTION_HEAT = "de.stufenwecker.app.action.HEAT"
    private const val SLOT_SUNRISE = 0
    private const val SLOT_HEAT = 1
    private const val SLOT_RING = 2
    private const val SLOT_SNOOZE = 3

    fun canExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    private fun phaseIntent(context: Context, alarmId: Int, slot: Int, wake: Long, phase: Phase): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_PHASE)
            .putExtra("alarmId", alarmId).putExtra("wake", wake).putExtra("phase", phase.name)
        return PendingIntent.getBroadcast(context, alarmId * 4 + slot, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun heatIntent(context: Context, alarmId: Int, wake: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_HEAT)
            .putExtra("alarmId", alarmId).putExtra("wake", wake)
        return PendingIntent.getBroadcast(context, alarmId * 4 + SLOT_HEAT, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun exact(context: Context, at: Long, pending: PendingIntent) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        if (canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    private fun ring(context: Context, alarmId: Int, slot: Int, at: Long, wake: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = phaseIntent(context, alarmId, slot, wake, Phase.RING)
        if (canExact(context)) {
            val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    fun cancel(context: Context, alarmId: Int) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        for (slot in 0..3) {
            val action = if (slot == SLOT_HEAT) ACTION_HEAT else ACTION_PHASE
            val intent = Intent(context, AlarmReceiver::class.java).setAction(action)
            val pending = PendingIntent.getBroadcast(context, alarmId * 4 + slot, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: continue
            am.cancel(pending)
            pending.cancel()
        }
    }

    /** Heizt die Heizung zu diesem Wecker vor? */
    fun heatLeadMin(context: Context): Int? {
        val tado = SettingsStore.current.tado
        return if (tado.enabled && tado.hasZone && TadoClient(context).isConnected) tado.leadMin else null
    }

    /** Alle Alarme neu stellen, nach jeder Änderung an Weckern oder Einstellungen. */
    fun rescheduleAll(context: Context) {
        val app = context.applicationContext
        val hueReady = SettingsStore.current.hue.isReady
        val heatLead = heatLeadMin(app)
        val now = System.currentTimeMillis()
        for (alarm in AlarmStore.alarms.value) {
            cancel(app, alarm.id)
            if (!alarm.enabled) continue
            val plan = Planner.plan(alarm, Planner.nextWake(alarm, now), hueReady, heatLead)
            plan.lightAt?.takeIf { it > now }?.let { exact(app, it, phaseIntent(app, alarm.id, SLOT_SUNRISE, plan.wake, Phase.SUNRISE)) }
            plan.heatAt?.takeIf { it > now }?.let { exact(app, it, heatIntent(app, alarm.id, plan.wake)) }
            ring(app, alarm.id, SLOT_RING, plan.wake, plan.wake)
            if (alarm.snoozeUntil > now) ring(app, alarm.id, SLOT_SNOOZE, alarm.snoozeUntil, alarm.snoozeWake)
        }
    }
}
