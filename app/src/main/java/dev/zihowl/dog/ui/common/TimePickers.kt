package dev.zihowl.dog.ui.common

import androidx.fragment.app.FragmentManager
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat

fun showAppTimePicker(
    fragmentManager: FragmentManager,
    initialHour: Int,
    initialMinute: Int,
    tag: String = "app_time_picker",
    onTimeSelected: (hour: Int, minute: Int) -> Unit,
) {
    val picker = MaterialTimePicker.Builder()
        .setTimeFormat(TimeFormat.CLOCK_12H)
        .setInputMode(MaterialTimePicker.INPUT_MODE_KEYBOARD)
        .setHour(initialHour)
        .setMinute(initialMinute)
        .setTitleText("")
        .build()
    picker.addOnPositiveButtonClickListener {
        onTimeSelected(picker.hour, picker.minute)
    }
    picker.show(fragmentManager, tag)
}
