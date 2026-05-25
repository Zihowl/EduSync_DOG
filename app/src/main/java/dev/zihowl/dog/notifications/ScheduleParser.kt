package dev.zihowl.dog.notifications

import java.util.Calendar

internal object ScheduleParser {

    val DAYS: Map<String, Int> = mapOf(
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

    data class ParsedLine(val day: String, val startTime: String, val endTime: String, val classroom: String?)

    fun parseLine(rawLine: String): ParsedLine? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null
        val atIdx = line.indexOf('@')
        val main = if (atIdx >= 0) line.substring(0, atIdx).trim() else line
        val classroom = if (atIdx >= 0) line.substring(atIdx + 1).trim().ifBlank { null } else null
        val parts = main.split(" ", limit = 2)
        if (parts.size < 2) return null
        val times = parts[1].trim().split(" - ")
        if (times.size != 2) return null
        return ParsedLine(parts[0], times[0].trim(), times[1].trim(), classroom)
    }
}
