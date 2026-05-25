package dev.zihowl.dog.ui.notifications

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import dev.zihowl.dog.R
import dev.zihowl.dog.data.prefs.ReminderPreferences
import dev.zihowl.dog.notifications.ClassNotificationScheduler
import dev.zihowl.dog.notifications.DailySummaryScheduler
import dev.zihowl.dog.notifications.TaskReminderScheduler

/**
 * Pantalla de configuración de recordatorios locales. Los cambios se persisten
 * en [ReminderPreferences] y disparan una reprogramación inmediata de alarmas.
 */
class ReminderSettingsFragment : Fragment() {

    private lateinit var prefs: ReminderPreferences

    private val classOptions = listOf(5, 10, 15, 30, 60)
    private val classLabels = listOf("5 min", "10 min", "15 min", "30 min", "1 h")

    private val taskOptions = listOf(30, 60, 180, 360, 720, 1440, 2880)
    private val taskLabels = listOf("30 min", "1 h", "3 h", "6 h", "12 h", "1 día", "2 días")

    private val eventOptions = listOf(10, 15, 30, 60, 180)
    private val eventLabels = listOf("10 min", "15 min", "30 min", "1 h", "3 h")

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        prefs = ReminderPreferences(requireContext())
        return inflater.inflate(R.layout.fragment_reminder_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val switchClass = view.findViewById<MaterialSwitch>(R.id.switchClass)
        val switchTask = view.findViewById<MaterialSwitch>(R.id.switchTask)
        val switchEvent = view.findViewById<MaterialSwitch>(R.id.switchEvent)
        val switchDaily = view.findViewById<MaterialSwitch>(R.id.switchDaily)
        val chipsClass = view.findViewById<ChipGroup>(R.id.chipsClass)
        val chipsTask = view.findViewById<ChipGroup>(R.id.chipsTask)
        val chipsEvent = view.findViewById<ChipGroup>(R.id.chipsEvent)
        val buttonDailyTime = view.findViewById<MaterialButton>(R.id.buttonDailyTime)

        switchClass.isChecked = prefs.classRemindersEnabled
        switchTask.isChecked = prefs.taskRemindersEnabled
        switchEvent.isChecked = prefs.eventRemindersEnabled
        switchDaily.isChecked = prefs.dailySummaryEnabled

        populateChips(chipsClass, classOptions, classLabels, prefs.classOffsetsMinutes.toSet()) {
            prefs.classOffsetsMinutes = currentOffsets(chipsClass)
            ClassNotificationScheduler.scheduleNextClass(requireContext())
        }
        populateChips(chipsTask, taskOptions, taskLabels, prefs.taskOffsetsMinutes.toSet()) {
            prefs.taskOffsetsMinutes = currentOffsets(chipsTask)
            TaskReminderScheduler.rescheduleAll(requireContext())
        }
        populateChips(chipsEvent, eventOptions, eventLabels, prefs.eventOffsetsMinutes.toSet()) {
            prefs.eventOffsetsMinutes = currentOffsets(chipsEvent)
        }

        switchClass.setOnCheckedChangeListener { _, v ->
            prefs.classRemindersEnabled = v
            ClassNotificationScheduler.scheduleNextClass(requireContext())
        }
        switchTask.setOnCheckedChangeListener { _, v ->
            prefs.taskRemindersEnabled = v
            TaskReminderScheduler.rescheduleAll(requireContext())
        }
        switchEvent.setOnCheckedChangeListener { _, v -> prefs.eventRemindersEnabled = v }
        switchDaily.setOnCheckedChangeListener { _, v ->
            prefs.dailySummaryEnabled = v
            DailySummaryScheduler.scheduleNext(requireContext())
        }

        buttonDailyTime.text = format12Hour(prefs.dailySummaryHour, prefs.dailySummaryMinute)
        buttonDailyTime.setOnClickListener {
            val picker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_12H)
                .setHour(prefs.dailySummaryHour)
                .setMinute(prefs.dailySummaryMinute)
                .setTitleText("Hora del resumen diario")
                .build()
            picker.addOnPositiveButtonClickListener {
                prefs.dailySummaryHour = picker.hour
                prefs.dailySummaryMinute = picker.minute
                buttonDailyTime.text = format12Hour(picker.hour, picker.minute)
                DailySummaryScheduler.scheduleNext(requireContext())
            }
            picker.show(parentFragmentManager, "DailyTimePicker")
        }
    }

    private fun populateChips(
        group: ChipGroup,
        values: List<Int>,
        labels: List<String>,
        selected: Set<Int>,
        onChange: () -> Unit
    ) {
        group.removeAllViews()
        for ((i, v) in values.withIndex()) {
            val chip = Chip(requireContext()).apply {
                text = labels[i]
                isCheckable = true
                isChecked = selected.contains(v)
                tag = v
            }
            chip.setOnCheckedChangeListener { _, _ -> onChange() }
            group.addView(chip)
        }
    }

    private fun format12Hour(hour: Int, minute: Int): String {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, minute)
        }
        return java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(cal.time)
    }

    private fun currentOffsets(group: ChipGroup): List<Int> {
        val out = mutableListOf<Int>()
        for (i in 0 until group.childCount) {
            val chip = group.getChildAt(i) as? Chip ?: continue
            if (chip.isChecked) (chip.tag as? Int)?.let { out.add(it) }
        }
        return out
    }
}
