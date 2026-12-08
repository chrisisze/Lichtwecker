package de.stufenwecker.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import de.stufenwecker.app.R
import de.stufenwecker.app.schedule.ActionReceiver

/** Mini-Widget: ein Tipp schaltet die Aufwach-Lampen an oder aus. */
class LightWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val toggle = PendingIntent.getBroadcast(context, 110,
            Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_TOGGLE_LIGHTS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val views = RemoteViews(context.packageName, R.layout.widget_light).apply {
            setOnClickPendingIntent(R.id.widget_root, toggle)
        }
        appWidgetManager.updateAppWidget(appWidgetIds, views)
    }
}
