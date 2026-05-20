package dev.zihowl.dog.util

import java.text.SimpleDateFormat
import java.util.Locale

object ScheduleFormatter {

    private const val EMPTY_LABEL = "Sin horario"

    fun format(schedule24h: String?, fallbackClassroom: String? = null): String {
        if (schedule24h.isNullOrBlank()) {
            val fb = formatClassroom(fallbackClassroom)
            return if (!fb.isNullOrBlank()) "$EMPTY_LABEL → $fb" else EMPTY_LABEL
        }
        val fallback = fallbackClassroom?.trim()?.takeIf { it.isNotEmpty() }
        val out = StringBuilder()
        for (rawLine in schedule24h.split("\n")) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val atIdx = line.indexOf('@')
            val lineClassroom = if (atIdx >= 0) line.substring(atIdx + 1).trim().ifEmpty { null } else null
            val headPart = if (atIdx >= 0) line.substring(0, atIdx).trim() else line
            val classroom = lineClassroom ?: fallback
            val displayClassroom = formatClassroom(classroom)

            val formatted = tryFormatBlock(headPart, displayClassroom)
                ?: buildString {
                    append(headPart)
                    if (!displayClassroom.isNullOrBlank()) append(" → ").append(displayClassroom)
                }
            out.append(formatted).append('\n')
        }
        return out.toString().trimEnd('\n').ifEmpty { EMPTY_LABEL }
    }

    /**
     * Convierte el salón crudo ("F:S-101") al formato de presentación ("F: S-101").
     * Si no contiene edificio (no hay ':'), se devuelve tal cual.
     */
    fun formatClassroomForDisplay(raw: String?): String? = formatClassroom(raw)

    private fun formatClassroom(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val idx = s.indexOf(':')
        if (idx <= 0 || idx == s.length - 1) return s
        val building = s.substring(0, idx).trim()
        val room = s.substring(idx + 1).trim()
        if (building.isEmpty() || room.isEmpty()) return s
        return "$building: $room"
    }

    private fun tryFormatBlock(head: String, classroom: String?): String? {
        val firstSpace = head.indexOf(' ')
        if (firstSpace <= 0) return null
        val day = head.substring(0, firstSpace)
        val rest = head.substring(firstSpace + 1).trim()
        val times = rest.split(" - ")
        if (times.size != 2) return null
        val start = formatTo12Hour(times[0].trim()) ?: return null
        val end = formatTo12Hour(times[1].trim()) ?: return null
        return buildString {
            append(day).append(' ').append(start).append(" - ").append(end)
            if (!classroom.isNullOrBlank()) append(" → ").append(classroom)
        }
    }

    fun formatTo12Hour(time24h: String?): String? {
        if (time24h.isNullOrBlank()) return null
        return try {
            val sdf24 = SimpleDateFormat("HH:mm", Locale.getDefault()).apply { isLenient = false }
            val sdf12 = SimpleDateFormat("hh:mm a", Locale.getDefault())
            val parsed = sdf24.parse(time24h) ?: return null
            sdf12.format(parsed)
        } catch (_: Exception) {
            null
        }
    }
}
