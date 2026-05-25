package dev.zihowl.dog.notifications

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.ManualEvent
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.ui.main.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class DailySummaryAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                buildAndNotify(appContext)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to build daily summary", t)
            } finally {
                DailySummaryScheduler.scheduleNext(appContext)
                pending.finish()
            }
        }
    }

    private suspend fun buildAndNotify(context: Context) {
        val app = context as DogApplication
        val repo = app.repository()
        NotificationHelper.createNotificationChannel(context)

        val now = Calendar.getInstance()
        val todayStart = startOfDay(now)
        val todayEnd = endOfDay(now)
        val tomorrowCal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val tomorrowStart = startOfDay(tomorrowCal)
        val tomorrowEnd = endOfDay(tomorrowCal)

        val subjects = repo.getAllSubjectsList()
        val todayDow = now.get(Calendar.DAY_OF_WEEK)
        val classesToday = mutableListOf<Pair<String, String>>()
        for (s in subjects) {
            val schedule = s.schedule ?: continue
            for (line in schedule.split("\n")) {
                val parsed = ScheduleParser.parseLine(line) ?: continue
                if (ScheduleParser.DAYS[parsed.day] != todayDow) continue
                val classroom = parsed.classroom ?: s.classroom
                val label = if (!classroom.isNullOrBlank()) "${s.name} @ $classroom" else s.name
                classesToday.add(parsed.startTime to label)
            }
        }
        classesToday.sortBy { it.first }

        val eventsToday = (repo.getManualEventsByDate(Date(todayStart)) +
            repo.getManualEventsByDayOfWeek(now.get(Calendar.DAY_OF_WEEK)))
            .filter { it.deletedAt == null }
            .distinctBy { it.id }
            .sortedBy { it.startTime }

        val allTasks = repo.getAllTasksList()
        val tasksToday = allTasks.filter {
            it.status == Task.STATUS_PENDING &&
                it.deletedAt == null &&
                it.dueDate != null &&
                it.dueDate.time in todayStart..todayEnd
        }
        val tasksTomorrow = allTasks.filter {
            it.status == Task.STATUS_PENDING &&
                it.deletedAt == null &&
                it.dueDate != null &&
                it.dueDate.time in tomorrowStart..tomorrowEnd
        }

        if (classesToday.isEmpty() && eventsToday.isEmpty() &&
            tasksToday.isEmpty() && tasksTomorrow.isEmpty()) {
            Log.i(TAG, "Daily summary skipped: nothing scheduled for today/tomorrow")
            return
        }

        val body = buildBody(classesToday, eventsToday, tasksToday, tasksTomorrow)
        val dateLabel = SimpleDateFormat("d MMM", Locale.getDefault()).format(now.time)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SCHEDULE)
        }
        val pi = PendingIntent.getActivity(
            context, 0, tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_DAILY_SUMMARY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Resumen del día — $dateLabel")
            .setContentText("Toca para ver tu jornada")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID, builder.build())
        } catch (e: SecurityException) {
            Log.e(TAG, "POST_NOTIFICATIONS missing", e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to display daily summary", e)
        }
    }

    private fun buildBody(
        classes: List<Pair<String, String>>,
        events: List<ManualEvent>,
        tasksToday: List<Task>,
        tasksTomorrow: List<Task>
    ): String {
        val sb = StringBuilder()
        sb.append("Hoy")
        if (classes.isEmpty() && events.isEmpty() && tasksToday.isEmpty()) {
            sb.append("\n• Sin clases, eventos ni entregas")
        } else {
            for ((time, label) in classes) sb.append("\n• ").append(time).append("  ").append(label)
            for (e in events) {
                sb.append("\n• ").append(e.startTime).append("-").append(e.endTime)
                    .append("  ").append(e.title)
            }
            for (t in tasksToday) sb.append("\n• Entrega: ").append(t.title)
        }
        if (tasksTomorrow.isNotEmpty()) {
            sb.append("\n\nMañana")
            for (t in tasksTomorrow) sb.append("\n• Entrega: ").append(t.title)
        }
        return sb.toString()
    }

    private fun startOfDay(cal: Calendar): Long {
        val c = cal.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun endOfDay(cal: Calendar): Long {
        val c = cal.clone() as Calendar
        c.set(Calendar.HOUR_OF_DAY, 23)
        c.set(Calendar.MINUTE, 59)
        c.set(Calendar.SECOND, 59)
        c.set(Calendar.MILLISECOND, 999)
        return c.timeInMillis
    }

    companion object {
        private const val TAG = "DailySummaryReceiver"
        private const val NOTIF_ID = 4_000_000
    }
}
