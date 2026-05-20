package dev.zihowl.dog.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zihowl.dog.R

class TaskAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "Tarea próxima a vencer"
        val taskId = intent.getIntExtra("taskId", 0)
        val minutesBefore = intent.getIntExtra("minutesBefore", 60)

        val builder = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Entrega próxima")
            .setContentText("$title vence en ${formatOffset(minutesBefore)}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        val notifId = (3_000_000 + taskId).coerceAtLeast(0)
        NotificationManagerCompat.from(context).notify(notifId, builder.build())
    }

    private fun formatOffset(min: Int): String = when {
        min >= 1440 && min % 1440 == 0 -> {
            val d = min / 1440
            if (d == 1) "1 día" else "$d días"
        }
        min >= 60 && min % 60 == 0 -> {
            val h = min / 60
            if (h == 1) "1 hora" else "$h horas"
        }
        else -> if (min == 1) "1 minuto" else "$min minutos"
    }
}
