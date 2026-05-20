package dev.zihowl.dog.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.prefs.ReminderPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Programa alarmas locales para recordar vencimientos de tareas según los offsets
 * configurados en [ReminderPreferences]. 100% offline; funciona en modo invitado.
 */
object TaskReminderScheduler {

    private const val REQUEST_BASE = 300_000

    fun rescheduleAll(context: Context) {
        val prefs = ReminderPreferences(context)
        if (!prefs.taskRemindersEnabled) return
        val app = context.applicationContext as DogApplication
        CoroutineScope(Dispatchers.IO).launch {
            val tasks = app.repository().getAllTasksList()
            for (t in tasks) scheduleForTask(context, t)
        }
    }

    fun scheduleForTask(context: Context, task: Task) {
        val prefs = ReminderPreferences(context)
        val due = task.dueDate ?: return
        cancelForTask(context, task.id)
        if (!prefs.taskRemindersEnabled) return
        if (task.status != Task.STATUS_PENDING) return

        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        for (offsetMin in prefs.taskOffsetsMinutes) {
            val trigger = due.time - offsetMin * 60_000L
            if (trigger <= now) continue
            val reqId = REQUEST_BASE + ((task.id * 1009 + offsetMin) and 0x7FFFFF)
            val intent = Intent(context, TaskAlarmReceiver::class.java).apply {
                putExtra("taskId", task.id)
                putExtra("title", task.title)
                putExtra("minutesBefore", offsetMin)
            }
            val pi = PendingIntent.getBroadcast(
                context, reqId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            scheduleAlarm(am, trigger, pi)
        }
    }

    fun cancelForTask(context: Context, taskId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val prefs = ReminderPreferences(context)
        // Cancela todos los offsets potenciales (los actuales + algunos por compatibilidad).
        val offsets = (prefs.taskOffsetsMinutes + listOf(15, 30, 60, 120, 360, 720, 1440, 2880)).distinct()
        for (offsetMin in offsets) {
            val reqId = REQUEST_BASE + ((taskId * 1009 + offsetMin) and 0x7FFFFF)
            val intent = Intent(context, TaskAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, reqId, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: continue
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun scheduleAlarm(am: AlarmManager, trigger: Long, pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, trigger, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
        }
    }
}
