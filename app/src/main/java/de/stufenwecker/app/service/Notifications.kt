package de.stufenwecker.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import de.stufenwecker.app.R
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.schedule.ActionReceiver
import de.stufenwecker.app.ui.AlarmActivity
import de.stufenwecker.app.ui.MainActivity

object Notifications {
    const val ID_STATUS = 1
    const val ID_RING = 2
    const val ID_SNOOZE = 3
    const val ID_INFO = 4
    const val ID_BACKUP = 5
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.deleteNotificationChannel("watch")
        val alarmAudio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val ring = NotificationChannel("ring", "Wecker klingelt", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Vollbild-Wecker. Den Ton spielt die App selbst ab."
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val status = NotificationChannel("status", "Ablauf-Status", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Zeigt an, dass gerade der Sonnenaufgang läuft."
            setShowBadge(false)
        }
        val info = NotificationChannel("info", "Hinweise", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Verpasste Wecker und Probleme."
        }
        val backup = NotificationChannel("backup", "Notfall-Wecker", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Nur falls der normale Wecker nicht starten konnte."
            setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, alarmAudio)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannels(listOf(ring, status, info, backup))
    }

    fun dismissIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 101,
        Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_DISMISS), FLAGS)

    fun snoozeIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(context, 102,
        Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_SNOOZE), FLAGS)

    fun alarmScreen(context: Context): PendingIntent = PendingIntent.getActivity(context, 100,
        Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION), FLAGS)

    fun mainScreen(context: Context): PendingIntent = PendingIntent.getActivity(context, 104,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), FLAGS)

    fun post(context: Context, id: Int, notification: Notification) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(id, notification)
        } catch (e: SecurityException) {
            Log.w("Notifications", "Benachrichtigung nicht erlaubt", e)
        }
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    fun status(context: Context, title: String, text: String, withDismiss: Boolean): Notification {
        val b = NotificationCompat.Builder(context, "status")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(alarmScreen(context))
        if (withDismiss) b.addAction(0, "Ausschalten", dismissIntent(context))
        return b.build()
    }

    fun ring(context: Context, title: String, text: String): Notification {
        val screen = alarmScreen(context)
        return NotificationCompat.Builder(context, "ring")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .addAction(0, "Schlummern", snoozeIntent(context))
            .addAction(0, "Ausschalten", dismissIntent(context))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build().apply { flags = flags or Notification.FLAG_INSISTENT }
    }

    /** Falls der Dienst nicht starten durfte: ein lauter Notfall-Wecker über den Kanal mit Ton. */
    fun backup(context: Context, alarmId: Int, wake: Long) {
        val open = PendingIntent.getActivity(context, 103,
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("alarmId", alarmId).putExtra("wake", wake), FLAGS)
        val n = NotificationCompat.Builder(context, "backup")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Wecker " + TimeFormat.clock(wake))
            .setContentText("Tippen, um den Wecker zu öffnen")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, "Ausschalten", dismissIntent(context))
            .build().apply { flags = flags or Notification.FLAG_INSISTENT }
        post(context, ID_BACKUP, n)
    }

    fun info(context: Context, title: String, text: String) {
        val n = NotificationCompat.Builder(context, "info")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(mainScreen(context))
            .build()
        post(context, ID_INFO, n)
    }

    fun snoozed(context: Context, until: Long, wake: Long, label: String) {
        val suffix = label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
        val n = NotificationCompat.Builder(context, "status")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Schlummern bis " + TimeFormat.clock(until))
            .setContentText("Wecker " + TimeFormat.clock(wake) + suffix)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainScreen(context))
            .addAction(0, "Ausschalten", dismissIntent(context))
            .build()
        post(context, ID_SNOOZE, n)
    }
}
