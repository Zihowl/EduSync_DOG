package dev.zihowl.dog.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.data.prefs.ReminderPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.absoluteValue

object ClassNotificationScheduler {

    private val DAYS = mapOf(
        "Lunes" to Calendar.MONDAY,
        "Martes" to Calendar.TUESDAY,
        "Miércoles" to Calendar.WEDNESDAY,
        "Miercoles" to Calendar.WEDNESDAY,
        "Jueves" to Calendar.THURSDAY,
        "Viernes" to Calendar.FRIDAY,
        "Sábado" to Calendar.SATURDAY,
        "Sabado" to Calendar.SATURDAY,
        "Domingo" to Calendar.SUNDAY
    )

    private const val REQUEST_BASE = 100_000

    fun scheduleNextClass(context: Context) {
        val app = context.applicationContext as DogApplication
        val prefs = ReminderPreferences(context)
        if (!prefs.classRemindersEnabled) return

        CoroutineScope(Dispatchers.IO).launch {
            val subjects = app.repository().getAllSubjectsList()
            if (subjects.isEmpty()) return@launch

            val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
            val now = Calendar.getInstance()
            val nowMillis = now.timeInMillis
            val offsets = prefs.classOffsetsMinutes
            if (offsets.isEmpty()) return@launch

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            for (s in subjects) {
                val schedule = s.schedule ?: continue
                for (line in schedule.split("\n")) {
                    val parsed = parseLine(line) ?: continue
                    val day = DAYS[parsed.day] ?: continue
                    val start = try { sdf.parse(parsed.startTime) } catch (_: Exception) { null } ?: continue
                    val cal = Calendar.getInstance().apply {
                        set(Calendar.DAY_OF_WEEK, day)
                        @Suppress("DEPRECATION")
                        set(Calendar.HOUR_OF_DAY, start.hours)
                        @Suppress("DEPRECATION")
                        set(Calendar.MINUTE, start.minutes)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    if (cal.timeInMillis <= nowMillis) {
                        cal.add(Calendar.WEEK_OF_YEAR, 1)
                    }
                    val classroom = parsed.classroom ?: s.classroom
                    for (offsetMin in offsets) {
                        val trigger = cal.timeInMillis - offsetMin * 60_000L
                        if (trigger <= nowMillis) continue
                        val reqId = REQUEST_BASE +
                            ("${s.name}|${parsed.day}|${parsed.startTime}|$offsetMin".hashCode().absoluteValue % 800_000)
                        val intent = Intent(context, ClassAlarmReceiver::class.java).apply {
                            putExtra("subjectName", s.name)
                            putExtra("classroom", classroom)
                            putExtra("minutesBefore", offsetMin)
                        }
                        val pi = PendingIntent.getBroadcast(
                            context, reqId, intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        scheduleAlarm(am, trigger, pi)
                    }
                }
            }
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

    private data class ParsedLine(val day: String, val startTime: String, val classroom: String?)

    private fun parseLine(rawLine: String): ParsedLine? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null
        val atIdx = line.indexOf('@')
        val main = if (atIdx >= 0) line.substring(0, atIdx).trim() else line
        val classroom = if (atIdx >= 0) line.substring(atIdx + 1).trim().ifBlank { null } else null
        val parts = main.split(" ", limit = 2)
        if (parts.size < 2) return null
        val times = parts[1].trim().split(" - ")
        if (times.size != 2) return null
        return ParsedLine(parts[0], times[0].trim(), classroom)
    }
}
