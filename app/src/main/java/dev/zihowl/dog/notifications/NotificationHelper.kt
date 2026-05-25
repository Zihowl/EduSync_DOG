package dev.zihowl.dog.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.ui.main.MainActivity

object NotificationHelper {
    const val CHANNEL_ID = "class_channel"
    const val CHANNEL_CHANGES = "schedule_changes_channel"
    const val CHANNEL_DAILY_SUMMARY = "daily_summary_channel"

    /** Base de IDs para las notificaciones de cambios de horario. */
    private const val CHANGE_NOTIFICATION_BASE = 2000

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)

            val classChannel = NotificationChannel(
                CHANNEL_ID,
                "Recordatorios de clases",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifica 5 minutos antes de cada clase"
            }
            manager?.createNotificationChannel(classChannel)

            val changesChannel = NotificationChannel(
                CHANNEL_CHANGES,
                "Cambios en tu horario",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Avisa cuando cambia el salón, horario, docente o grupo de tus materias"
            }
            manager?.createNotificationChannel(changesChannel)

            val dailyChannel = NotificationChannel(
                CHANNEL_DAILY_SUMMARY,
                "Resumen diario",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Resumen matutino de clases, eventos y tareas del día"
            }
            manager?.createNotificationChannel(dailyChannel)
        }
    }

    /**
     * Muestra una notificación del sistema para un cambio detectado en el
     * horario oficial (RQF-APP-27/28/29). Al tocarla abre la bandeja in-app.
     */
    fun notifyScheduleChange(context: Context, notification: Notification) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Cambios de salón / horario / docente / reemplazo de materia
            // llevan al usuario directamente al horario con un hint del bloque
            // que cambió; el resto sigue abriendo la bandeja in-app.
            val openSchedule = notification.blockKey.isNotEmpty() && notification.type in setOf(
                Notification.TYPE_ROOM,
                Notification.TYPE_SCHEDULE,
                Notification.TYPE_TEACHER,
                Notification.TYPE_GROUP,
                Notification.TYPE_SUBJECT_REPLACED
            )
            if (openSchedule) {
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SCHEDULE)
                putExtra(MainActivity.EXTRA_HIGHLIGHT_BLOCK_KEY, notification.blockKey)
                putExtra(MainActivity.EXTRA_HIGHLIGHT_BLOCK_LABEL, notification.body)
            } else {
                putExtra(MainActivity.EXTRA_OPEN_NOTIFICATIONS, true)
            }
        }
        // ID único por notificación para que dos avisos pendientes lleven cada
        // uno a su propio bloque (PendingIntent.FLAG_UPDATE_CURRENT mantiene
        // un PendingIntent por requestCode).
        val pendingRequestCode = CHANGE_NOTIFICATION_BASE +
            (notification.blockKey.hashCode() and 0x7FFFFFFF)
        val pendingIntent = PendingIntent.getActivity(
            context,
            pendingRequestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_CHANGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        // Ensure the notification channel exists (vital if app process was killed and channel lost)
        createNotificationChannel(context)

        // Avoid ID collisions by using up to 31 bits instead of 16 bits
        val id = CHANGE_NOTIFICATION_BASE +
            ((notification.subjectName + notification.type + notification.blockKey).hashCode() and 0x7FFFFFFF)
        
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
            Log.i("NotificationHelper", "Successfully displayed system notification: ${notification.title}")
        } catch (e: SecurityException) {
            Log.e("NotificationHelper", "SecurityException: Missing POST_NOTIFICATIONS permission", e)
        } catch (e: Exception) {
            Log.e("NotificationHelper", "Failed to display notification: ${e.message}", e)
        }
    }
}
