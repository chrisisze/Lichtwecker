package de.stufenwecker.app.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.stufenwecker.app.StufenweckerApp
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.service.Phase
import de.stufenwecker.app.service.SessionState
import de.stufenwecker.app.service.WakeService
import de.stufenwecker.app.tado.TadoHeater
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getIntExtra("alarmId", -1)
        val wake = intent.getLongExtra("wake", 0L)
        when (intent.action) {
            Scheduler.ACTION_PHASE -> {
                val phase = Phase.of(intent.getStringExtra("phase")) ?: return
                if (alarmId >= 0) WakeService.phase(context, alarmId, wake, phase)
            }
            Scheduler.ACTION_HEAT -> {
                if (alarmId < 0) return
                val pending = goAsync()
                StufenweckerApp.scope.launch {
                    try {
                        TadoHeater.heatForAlarm(context.applicationContext, alarmId, wake)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DISMISS -> WakeService.dismiss(context)
            ACTION_SNOOZE -> if (SessionState.active.value?.phase == Phase.RING) {
                WakeService.command(context, WakeService.ACTION_SNOOZE)
            }
            ACTION_TOGGLE_LIGHTS -> {
                val pending = goAsync()
                StufenweckerApp.scope.launch {
                    try {
                        HueActions.toggle(context.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_DISMISS = "de.stufenwecker.app.action.DISMISS"
        const val ACTION_SNOOZE = "de.stufenwecker.app.action.SNOOZE"
        const val ACTION_TOGGLE_LIGHTS = "de.stufenwecker.app.action.TOGGLE_LIGHTS"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> Scheduler.rescheduleAll(context)
        }
    }
}
