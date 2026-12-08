package de.stufenwecker.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.schedule.Planner
import de.stufenwecker.app.schedule.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Der Ablauf eines Weckers im Vordergrund: Sonnenaufgang (Hue), dann Klingeln mit lauter werdendem Ton, bis
 * ausgeschaltet, geschlummert oder nach ringTimeoutMin Minuten automatisch beendet wird.
 */
class WakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: ActiveSession? = null
    /** Weitere Wecker, die während dieses Ablaufs fällig wurden: werden mit erledigt. */
    private val overlapping = LinkedHashSet<Pair<Int, Long>>()
    private var tickJob: Job? = null
    private var sunriseJob: Job? = null
    private var timeoutJob: Job? = null
    private var sound: AlarmSound? = null
    /** Lampen, die im Sonnenaufgang laufen; beim Ende wird ihr Licht festgelegt. */
    private var sunriseLights: List<String> = emptyList()
    private var finishingLights = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var foregroundId = 0
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Stufenwecker:Ablauf")
                ?.apply { setReferenceCounted(false); acquire(3 * 60 * 60 * 1000L) }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Stufenwecker:Hue")
                ?.apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }

    private fun foreground(id: Int, notification: android.app.Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        else startForeground(id, notification)
        foregroundId = id
        true
    } catch (e: Exception) {
        Log.e("WakeService", "startForeground fehlgeschlagen", e)
        false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val action = intent?.action
        val phase = Phase.of(intent?.getStringExtra("phase"))
        val alarmId = intent?.getIntExtra("alarmId", -1) ?: -1
        val wake = intent?.getLongExtra("wake", 0L) ?: 0L
        val started = foregroundId != 0 || foreground(Notifications.ID_STATUS,
            Notifications.status(this, "Stufenwecker", "Wecker wird vorbereitet …", false))
        if (!started) {
            if (action == ACTION_PHASE && phase == Phase.RING) Notifications.backup(this, alarmId, wake)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val redelivery = (flags and START_FLAG_REDELIVERY) != 0
        when (action) {
            ACTION_PHASE -> if (phase != null) onPhase(alarmId, wake, phase)
            ACTION_SNOOZE -> if (!redelivery) onSnooze()
            ACTION_DISMISS -> if (!redelivery) end(EndReason.DISMISSED)
            ACTION_TEST -> if (!redelivery && session == null) startTest()
        }
        stopIfIdle()
        return START_REDELIVER_INTENT
    }

    private fun onPhase(alarmId: Int, wake: Long, phase: Phase) {
        val alarm = AlarmStore.get(alarmId) ?: return
        if (!alarm.enabled || wake <= alarm.lastHandled) return
        if (phase == Phase.RING && alarm.snoozeUntil > 0) {
            AlarmStore.update(alarmId) { it.copy(snoozeUntil = 0L, snoozeWake = 0L) }
            Notifications.cancel(this, Notifications.ID_SNOOZE)
        }
        Notifications.cancel(this, Notifications.ID_BACKUP)
        val current = session
        if (current == null) {
            val settings = SettingsStore.current
            session = ActiveSession(alarmId, wake, alarm.label, Phase.NONE, false,
                Planner.plan(alarm, wake, settings.hue.isReady, null).lightAt)
            acquireLocks()
            // Neustart des Dienstes mitten im Sonnenaufgang: Licht weiterlaufen lassen
            if (phase > Phase.SUNRISE && SessionState.prefs.getString("sunriseRunning", null) == "$alarmId@$wake") startSunrise()
        } else if (current.alarmId != alarmId || current.wake != wake) {
            overlapping += alarmId to wake
        }
        advance(phase)
        startTicker()
    }

    private fun startTest() {
        val now = System.currentTimeMillis()
        val withHue = SettingsStore.current.hue.isReady
        session = ActiveSession(-1, now + if (withHue) 60_000L else 10_000L, "Probelauf", Phase.NONE, true,
            if (withHue) now else null)
        acquireLocks()
        publish()
        startTicker()
    }

    /** Prüft jede Sekunde, ob die nächste Phase dran ist (wichtig für den Probelauf, der ohne Alarme läuft). */
    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (true) {
                val s = session ?: break
                val now = System.currentTimeMillis()
                when {
                    now >= s.wake -> advance(Phase.RING)
                    s.lightAt != null && now >= s.lightAt -> advance(Phase.SUNRISE)
                }
                delay(1000)
            }
        }
    }

    private fun advance(phase: Phase) {
        val s = session ?: return
        if (phase <= s.phase) return
        session = s.copy(phase = phase)
        when (phase) {
            Phase.SUNRISE -> startSunrise()
            Phase.RING -> startRinging()
            Phase.NONE -> Unit
        }
        publish()
    }

    private fun startSunrise() {
        val s = session ?: return
        val lightAt = s.lightAt ?: return
        if (sunriseJob != null) return
        val settings = SettingsStore.current
        if (!settings.hue.isReady) return
        if (!s.isTest) SessionState.prefs.edit().putString("sunriseRunning", "${s.alarmId}@${s.wake}").apply()
        sunriseLights = settings.hue.lights.map { it.id }
        sunriseJob = scope.launch {
            val result = HueActions.runSunrise(applicationContext, settings, lightAt, s.wake)
            SessionState.setHueResult((if (s.isTest) "Test: " else "") + result)
        }
    }

    private fun startRinging() {
        val s = session ?: return
        if (sound == null) {
            sound = AlarmSound(this, SettingsStore.current).also { it.start(scope) }
        }
        val title = if (s.isTest) "Probelauf: Wecker" else "Wecker " + TimeFormat.clock(s.wake)
        foreground(Notifications.ID_RING, Notifications.ring(this, title, s.label.ifBlank { "Zeit aufzustehen!" }))
        Notifications.cancel(this, Notifications.ID_STATUS)
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(SettingsStore.current.ringTimeoutMin.coerceAtLeast(1) * 60_000L)
            end(EndReason.TIMEOUT)
        }
    }

    /** Status für Oberfläche und Mitteilung. */
    private fun publish() {
        val s = session ?: return
        SessionState.active.value = s
        if (s.phase == Phase.RING) return
        val (title, text) = if (s.phase == Phase.SUNRISE) {
            "Sonnenaufgang läuft" to "Handy klingelt um " + TimeFormat.clock(s.wake)
        } else {
            "Wecker " + TimeFormat.clock(s.wake) to "Wird vorbereitet …"
        }
        Notifications.post(this, Notifications.ID_STATUS,
            Notifications.status(this, if (s.isTest) "Probelauf: $title" else title, text, true))
    }

    private fun stopAll() {
        tickJob?.cancel(); tickJob = null
        sunriseJob?.cancel(); sunriseJob = null
        timeoutJob?.cancel(); timeoutJob = null
        sound?.stop(); sound = null
    }

    private fun markHandled(alarmId: Int, wake: Long) {
        AlarmStore.update(alarmId) { a ->
            // einmalige Wecker gehen nach dem Klingeln aus
            a.copy(lastHandled = maxOf(a.lastHandled, wake), enabled = a.enabled && a.days != 0)
        }
    }

    private fun onSnooze() {
        val s = session ?: return
        if (s.phase != Phase.RING) return
        if (s.isTest) { end(EndReason.DISMISSED); return }
        val until = System.currentTimeMillis() + SettingsStore.current.snoozeMin.coerceAtLeast(1) * 60_000L
        session = null
        stopAll()
        SessionState.active.value = null
        SessionState.prefs.edit().remove("sunriseRunning").apply()
        sunriseLights = emptyList()
        overlapping.forEach { (id, w) -> markHandled(id, w) }
        overlapping.clear()
        AlarmStore.update(s.alarmId) { it.copy(lastHandled = maxOf(it.lastHandled, s.wake), snoozeUntil = until, snoozeWake = s.wake) }
        Scheduler.rescheduleAll(this)
        Notifications.snoozed(this, until, s.wake, s.label)
    }

    private fun end(reason: EndReason) {
        val s = session ?: return
        session = null
        val sunrise = sunriseJob
        sunriseJob = null
        tickJob?.cancel(); tickJob = null
        timeoutJob?.cancel(); timeoutJob = null
        sound?.stop(); sound = null
        SessionState.active.value = null
        if (!s.isTest) {
            markHandled(s.alarmId, s.wake)
            SessionState.prefs.edit().remove("sunriseRunning").apply()
        }
        overlapping.forEach { (id, w) -> markHandled(id, w) }
        overlapping.clear()
        val lights = sunriseLights
        sunriseLights = emptyList()
        val timedOut = reason == EndReason.TIMEOUT
        if (timedOut && !s.isTest) {
            val minutes = SettingsStore.current.ringTimeoutMin
            Notifications.info(this, "Wecker ${TimeFormat.clock(s.wake)} ohne Reaktion beendet",
                "Nach $minutes Minuten Klingeln automatisch ausgeschaltet." +
                    if (lights.isNotEmpty()) " Die Lampen wurden ausgeschaltet." else "")
        }
        Scheduler.rescheduleAll(this)
        if (lights.isNotEmpty()) {
            // Ausgeschaltet: das Licht springt auf den Endzustand und bleibt so. Ohne Reaktion: Lampen aus.
            finishingLights = true
            val settings = SettingsStore.current
            scope.launch {
                sunrise?.cancel()
                sunrise?.join()
                if (timedOut) HueActions.lightsOff(applicationContext, settings, 2000L)
                else HueActions.applyEnd(applicationContext, settings)
                finishingLights = false
                stopIfIdle()
            }
        } else {
            sunrise?.cancel()
        }
        stopIfIdle()
    }

    private fun stopIfIdle() {
        if (session != null || finishingLights) return
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundId = 0
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        stopAll()
        if (session != null) SessionState.active.value = null
        releaseLocks()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PHASE = "de.stufenwecker.app.service.PHASE"
        const val ACTION_SNOOZE = "de.stufenwecker.app.service.SNOOZE"
        const val ACTION_DISMISS = "de.stufenwecker.app.service.DISMISS"
        const val ACTION_TEST = "de.stufenwecker.app.service.TEST_SEQUENCE"

        fun phase(context: Context, alarmId: Int, wake: Long, phase: Phase) {
            val intent = Intent(context, WakeService::class.java).setAction(ACTION_PHASE)
                .putExtra("alarmId", alarmId).putExtra("wake", wake).putExtra("phase", phase.name)
            try {
                context.startForegroundService(intent)
            } catch (e: Exception) {
                Log.e("WakeService", "Dienst ließ sich nicht starten", e)
                if (phase == Phase.RING) Notifications.backup(context, alarmId, wake)
            }
        }

        fun command(context: Context, action: String) {
            runCatching { context.startForegroundService(Intent(context, WakeService::class.java).setAction(action)) }
        }

        fun dismiss(context: Context) {
            Notifications.cancel(context, Notifications.ID_BACKUP)
            Notifications.cancel(context, Notifications.ID_SNOOZE)
            // geschlummerte Wecker: Schlummern aufheben
            val snoozed = AlarmStore.alarms.value.filter { it.snoozeUntil > 0 }
            snoozed.forEach { a -> AlarmStore.update(a.id) { it.copy(snoozeUntil = 0L, snoozeWake = 0L) } }
            if (snoozed.isNotEmpty()) Scheduler.rescheduleAll(context)
            if (SessionState.active.value != null) command(context, ACTION_DISMISS)
        }
    }
}
