package dev.zihowl.dog.data.prefs

import android.content.Context
import android.content.SharedPreferences

/**
 * Configuración local de recordatorios. 100% offline: aplica también a modo invitado.
 *
 * Offsets se guardan como CSV de minutos antes del evento.
 */
class ReminderPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var classRemindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLASS_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_CLASS_ENABLED, value).apply() }

    var classOffsetsMinutes: List<Int>
        get() = readCsv(KEY_CLASS_OFFSETS, DEFAULT_CLASS_OFFSETS)
        set(value) { writeCsv(KEY_CLASS_OFFSETS, value) }

    var taskRemindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_TASK_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_TASK_ENABLED, value).apply() }

    /** Offsets en minutos antes del vencimiento. */
    var taskOffsetsMinutes: List<Int>
        get() = readCsv(KEY_TASK_OFFSETS, DEFAULT_TASK_OFFSETS)
        set(value) { writeCsv(KEY_TASK_OFFSETS, value) }

    var eventRemindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_EVENT_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_EVENT_ENABLED, value).apply() }

    var eventOffsetsMinutes: List<Int>
        get() = readCsv(KEY_EVENT_OFFSETS, DEFAULT_EVENT_OFFSETS)
        set(value) { writeCsv(KEY_EVENT_OFFSETS, value) }

    var dailySummaryEnabled: Boolean
        get() = prefs.getBoolean(KEY_DAILY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_DAILY_ENABLED, value).apply() }

    var dailySummaryHour: Int
        get() = prefs.getInt(KEY_DAILY_HOUR, 7)
        set(value) { prefs.edit().putInt(KEY_DAILY_HOUR, value).apply() }

    var dailySummaryMinute: Int
        get() = prefs.getInt(KEY_DAILY_MINUTE, 0)
        set(value) { prefs.edit().putInt(KEY_DAILY_MINUTE, value).apply() }

    private fun readCsv(key: String, default: List<Int>): List<Int> {
        val raw = prefs.getString(key, null) ?: return default
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
    }

    private fun writeCsv(key: String, values: List<Int>) {
        val csv = values.distinct().sorted().joinToString(",")
        prefs.edit().putString(key, csv).apply()
    }

    companion object {
        private const val PREFS_NAME = "reminder_prefs"
        private const val KEY_CLASS_ENABLED = "class_enabled"
        private const val KEY_CLASS_OFFSETS = "class_offsets"
        private const val KEY_TASK_ENABLED = "task_enabled"
        private const val KEY_TASK_OFFSETS = "task_offsets"
        private const val KEY_EVENT_ENABLED = "event_enabled"
        private const val KEY_EVENT_OFFSETS = "event_offsets"
        private const val KEY_DAILY_ENABLED = "daily_enabled"
        private const val KEY_DAILY_HOUR = "daily_hour"
        private const val KEY_DAILY_MINUTE = "daily_minute"

        private val DEFAULT_CLASS_OFFSETS = listOf(10, 30)
        private val DEFAULT_TASK_OFFSETS = listOf(60, 360, 1440) // 1h, 6h, 1d
        private val DEFAULT_EVENT_OFFSETS = listOf(30)
    }
}
