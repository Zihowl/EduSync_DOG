package dev.zihowl.dog.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zihowl.dog.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ClassAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val subject = intent.getStringExtra("subjectName") ?: "Clase"
        val classroom = intent.getStringExtra("classroom")?.takeIf { it.isNotBlank() }
        val minutesBefore = intent.getIntExtra("minutesBefore", 5)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val timeText = formatMinutes(minutesBefore)
                val baseText = "En $timeText comienza $subject"
                val fullText = if (classroom != null) "$baseText · Salón $classroom" else baseText
                val builder = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Próxima clase")
                    .setContentText(fullText)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)

                val notifId = (subject.hashCode() xor minutesBefore) and 0x7FFFFFFF
                NotificationManagerCompat.from(context).notify(notifId, builder.build())
                ClassNotificationScheduler.scheduleNextClass(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun formatMinutes(min: Int): String = when {
        min >= 60 && min % 60 == 0 -> {
            val h = min / 60
            if (h == 1) "1 hora" else "$h horas"
        }
        else -> if (min == 1) "1 minuto" else "$min minutos"
    }
}
