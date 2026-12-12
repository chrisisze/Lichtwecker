package de.stufenwecker.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import de.stufenwecker.app.R
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.tado.History
import de.stufenwecker.app.tado.TadoClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * Widget mit Temperatur- und Feuchteverlauf der letzten 24 Stunden aus Tado, für den Raum aus den Tado-Einstellungen.
 * Tado erlaubt nur rund 100 Anfragen am Tag (geteilt mit anderen Diensten), darum sparsam: höchstens alle zwei Stunden
 * ein dayReport für heute, der Vortag einmal am Tag, alles zwischengespeichert. Ein Tipp lädt neu, aber nicht öfter als
 * alle 10 Minuten.
 */
class TadoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refreshAsync(context, force = false)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        // Größe geändert: nur neu zeichnen, nichts abrufen
        render(context, manager, intArrayOf(id), Cache(context), busy = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) refreshAsync(context, force = true) else super.onReceive(context, intent)
    }

    private fun refreshAsync(context: Context, force: Boolean) {
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(50_000L) { refresh(context.applicationContext, force) }
            } finally {
                pending.finish()
            }
        }
    }

    /** Hält die zwischengespeicherten Messwerte, damit das Widget Neustarts und Größenänderungen ohne Abruf übersteht. */
    private class Cache(context: Context) {
        val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("tado_widget", Context.MODE_PRIVATE)
        val zoneId get() = prefs.getInt("zone", -1)
        val fetchedAt get() = prefs.getLong("fetchedAt", 0L)
        val attemptAt get() = prefs.getLong("attemptAt", 0L)
        val day get() = prefs.getString("day", null)
        val today get() = History.decode(prefs.getString("today", null))
        val yesterdayDay get() = prefs.getString("yDay", null)
        val yesterday get() = History.decode(prefs.getString("yesterday", null))
        val status get() = prefs.getString("status", null)
    }

    companion object {
        const val ACTION_REFRESH = "de.stufenwecker.app.TADO_WIDGET_REFRESH"
        private const val MIN_AUTO_MS = 100 * 60_000L
        private const val MIN_TAP_MS = 10 * 60_000L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val lock = Mutex()

        /** Aus der App aufrufen, z. B. wenn ein anderer Raum gewählt wurde. */
        fun requestUpdate(context: Context) {
            context.sendBroadcast(Intent(context, TadoWidget::class.java).setAction(ACTION_REFRESH))
        }

        private fun ids(context: Context, m: AppWidgetManager) = m.getAppWidgetIds(ComponentName(context, TadoWidget::class.java))

        suspend fun refresh(context: Context, force: Boolean) = lock.withLock {
            val manager = AppWidgetManager.getInstance(context)
            val ids = ids(context, manager)
            if (ids.isEmpty()) return@withLock
            val cache = Cache(context)
            val cfg = SettingsStore.current.tado
            val client = TadoClient(context)
            val now = System.currentTimeMillis()

            val problem = when {
                !client.isConnected -> "Tado im Lichtwecker verbinden"
                !cfg.hasZone -> "Raum im Lichtwecker unter Tado wählen"
                else -> null
            }
            if (problem != null) {
                cache.prefs.edit().putString("status", problem).commit()
                render(context, manager, ids, cache, busy = false)
                return@withLock
            }

            val sameZone = cache.zoneId == cfg.zoneId
            val wait = if (force) MIN_TAP_MS else MIN_AUTO_MS
            if (sameZone && now - cache.attemptAt < wait) {
                render(context, manager, ids, cache, busy = false)
                return@withLock
            }

            render(context, manager, ids, cache, busy = true)
            val e = cache.prefs.edit().putLong("attemptAt", now)
            if (!sameZone) e.clear().putLong("attemptAt", now).putInt("zone", cfg.zoneId)
            e.commit()

            val today = LocalDate.now().toString()
            val yDay = LocalDate.now().minusDays(1).toString()
            try {
                val todayH = History.parseDayReport(client.dayReport(cfg.zoneId, today))
                val edit = cache.prefs.edit()
                    .putString("day", today).putString("today", todayH.encode())
                    .putLong("fetchedAt", now).putString("status", null)
                if (cache.yesterdayDay != yDay) {
                    // Vortag einmal am Tag vollständig holen
                    val yH = History.parseDayReport(client.dayReport(cfg.zoneId, yDay))
                    edit.putString("yDay", yDay).putString("yesterday", yH.encode())
                }
                edit.commit()
            } catch (ex: Exception) {
                cache.prefs.edit().putString("status", ex.message ?: "Tado nicht erreicht").commit()
            }
            render(context, manager, ids, cache, busy = false)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray, cache: Cache, busy: Boolean) {
            val now = System.currentTimeMillis()
            val from = now - 24 * 60 * 60_000L
            val cfg = SettingsStore.current.tado
            val sameZone = cache.zoneId == cfg.zoneId
            val today = LocalDate.now().toString()
            val yDay = LocalDate.now().minusDays(1).toString()
            var h = History.EMPTY
            if (sameZone) {
                // der zwischengespeicherte "heute" ist nach Mitternacht der gestrige Tag
                if (cache.day == today || cache.day == yDay) h += cache.today
                if (cache.yesterdayDay == yDay || cache.yesterdayDay == today) h += cache.yesterday
            }
            h = h.since(from)

            val tap = PendingIntent.getBroadcast(context, 120,
                Intent(context, TadoWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val density = context.resources.displayMetrics.density
            val stamp = cache.fetchedAt.takeIf { it > 0 && sameZone }?.let { "Stand ${TimeFormat.clock(it)}" }
            val status = listOfNotNull(if (busy) "Lädt …" else stamp, cache.status.takeIf { !busy }).joinToString(" · ")

            ids.forEach { id ->
                val opts = manager.getAppWidgetOptions(id)
                val wDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 250
                val hDp = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 120
                // Rand 10 dp, Kopfzeile und Fußzeile zusammen etwa 38 dp
                val chartW = ((wDp - 20) * density).toInt()
                val chartH = ((hDp - 20 - 38) * density).toInt()
                val views = RemoteViews(context.packageName, R.layout.widget_tado).apply {
                    setOnClickPendingIntent(R.id.tado_root, tap)
                    setTextViewText(R.id.tado_room, cfg.zoneName.ifBlank { "Tado" })
                    val t = h.temp.lastOrNull()
                    val hu = h.humidity.lastOrNull()
                    setTextViewText(R.id.tado_temp, t?.let { TadoChart.num(it.v) + " °C" } ?: "")
                    setTextViewText(R.id.tado_hum, hu?.let { TadoChart.num(it.v, 0) + " %" } ?: "")
                    setTextViewText(R.id.tado_status, status)
                    setViewVisibility(R.id.tado_status, if (status.isEmpty()) View.GONE else View.VISIBLE)
                    setImageViewBitmap(R.id.tado_chart, TadoChart.draw(chartW, chartH, density, h, from, now))
                }
                manager.updateAppWidget(id, views)
            }
        }
    }
}
