package dev.zihowl.dog.ui.subjects

import android.app.Dialog
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Subject
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.ui.common.showAppTimePicker
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class AddSubjectDialogFragment : DialogFragment() {

    companion object {
        private const val KEY_SUBJECT = "subject"

        fun newInstance(subject: Subject): AddSubjectDialogFragment {
            return AddSubjectDialogFragment().apply {
                arguments = Bundle().apply {
                    putSerializable(KEY_SUBJECT, subject)
                }
            }
        }
    }

    private lateinit var viewModel: SubjectsViewModel
    private lateinit var editTextName: TextInputEditText
    private lateinit var editTextProfessorName: TextInputEditText
    private lateinit var editTextGroupLabel: TextInputEditText
    private lateinit var containerScheduleBlocks: LinearLayout
    private var isEditing = false
    private var originalSubject: Subject? = null
    private var isTeacher = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(requireActivity())[SubjectsViewModel::class.java]
        arguments?.let {
            originalSubject = it.getSerializable(KEY_SUBJECT) as? Subject
            isEditing = originalSubject != null
        }
    }

    override fun onStart() {
        super.onStart()
        // En Pixel 10 emulator el dim del window a veces no se libera al cerrar
        // el diálogo, dejando un tinte gris pegado al fragment. Lo eliminamos
        // explícitamente — el diálogo Material ya destaca por elevación.
        dialog?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireActivity())
        val inflater = requireActivity().layoutInflater
        val view = inflater.inflate(R.layout.dialog_add_subject, null)

        editTextName = view.findViewById(R.id.editTextSubjectName)
        editTextProfessorName = view.findViewById(R.id.editTextProfessorName)
        editTextGroupLabel = view.findViewById(R.id.editTextGroupLabel)
        val professorLayout = view.findViewById<TextInputLayout>(R.id.textInputLayoutProfessorName)
        val groupLayout = view.findViewById<TextInputLayout>(R.id.textInputLayoutGroupLabel)
        containerScheduleBlocks = view.findViewById(R.id.containerScheduleBlocks)
        val buttonAddBlock = view.findViewById<Button>(R.id.buttonAddBlock)
        buttonAddBlock.setOnClickListener { addScheduleBlock(null, null, null, null, null) }

        isTeacher = SessionManager(requireContext()).role == SessionManager.ROLE_DOCENTE
        if (isTeacher) {
            professorLayout.visibility = View.GONE
            groupLayout.visibility = View.VISIBLE
        } else {
            professorLayout.visibility = View.VISIBLE
            groupLayout.visibility = View.GONE
        }

        val dialogTitle = if (isEditing) "Editar Materia" else "Nueva Materia"

        originalSubject?.let { subject ->
            editTextName.setText(subject.name)
            editTextProfessorName.setText(subject.professorName)
            editTextGroupLabel.setText(subject.groupLabel)
            populateScheduleBlocksFromString(subject.schedule)
        }

        builder.setView(view)
            .setTitle(dialogTitle)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar") { _, _ -> dismiss() }

        val dialog = builder.create()
        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener { saveSubject() }
        }

        return dialog
    }

    private fun addScheduleBlock(
        day: String?,
        startTime24h: String?,
        endTime24h: String?,
        classroom: String?,
        building: String?
    ) {
        val blockView = layoutInflater.inflate(R.layout.item_schedule_block, containerScheduleBlocks, false)

        val spinnerDay = blockView.findViewById<AutoCompleteTextView>(R.id.spinnerDay)
        val textViewStartTime = blockView.findViewById<TextView>(R.id.textViewStartTime)
        val textViewEndTime = blockView.findViewById<TextView>(R.id.textViewEndTime)
        val editTextClassroom = blockView.findViewById<TextInputEditText>(R.id.editTextClassroom)
        val editTextBuilding = blockView.findViewById<TextInputEditText>(R.id.editTextBuilding)
        val buttonRemoveBlock = blockView.findViewById<ImageButton>(R.id.buttonRemoveBlock)
        if (!classroom.isNullOrBlank()) editTextClassroom.setText(classroom)
        if (!building.isNullOrBlank()) editTextBuilding.setText(building)

        textViewStartTime.setOnClickListener { showTimePicker(textViewStartTime) }
        textViewEndTime.setOnClickListener { showTimePicker(textViewEndTime) }
        buttonRemoveBlock.setOnClickListener { containerScheduleBlocks.removeView(blockView) }

        val daysArray = resources.getStringArray(R.array.week_days)
        val dayAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, daysArray)
        spinnerDay.setAdapter(dayAdapter)

        if (day != null) {
            for (d in daysArray) {
                if (d.equals(day, ignoreCase = true)) {
                    spinnerDay.setText(d, false)
                    break
                }
            }
        } else {
            spinnerDay.setText(daysArray[0], false)
        }

        if (startTime24h != null) {
            textViewStartTime.text = formatTo12Hour(startTime24h)
            textViewStartTime.tag = startTime24h
        }
        if (endTime24h != null) {
            textViewEndTime.text = formatTo12Hour(endTime24h)
            textViewEndTime.tag = endTime24h
        }

        containerScheduleBlocks.addView(blockView)
    }

    private fun showTimePicker(timeTextView: TextView) {
        val existingTime24h = (timeTextView.tag as? String) ?: "12:00"
        val timeParts = existingTime24h.split(":")
        showAppTimePicker(
            fragmentManager = parentFragmentManager,
            initialHour = timeParts[0].toInt(),
            initialMinute = timeParts[1].toInt(),
            tag = "SubjectTimePicker",
        ) { hour, minute ->
            val time24h = String.format(Locale.getDefault(), "%02d:%02d", hour, minute)
            timeTextView.text = formatTo12Hour(time24h)
            timeTextView.tag = time24h
        }
    }

    private fun saveSubject() {
        val name = editTextName.text?.toString()?.trim() ?: ""
        if (TextUtils.isEmpty(name)) {
            editTextName.error = "El nombre no puede estar vacío"
            return
        }

        val professorName = if (isTeacher) "" else (editTextProfessorName.text?.toString()?.trim() ?: "")
        val groupLabel = if (isTeacher) {
            editTextGroupLabel.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            originalSubject?.groupLabel
        }
        val scheduleString = buildScheduleString()

        if (scheduleString == null) return

        val sessionManager = SessionManager(requireContext())
        val owner = sessionManager.currentOwner()
        if (isEditing && originalSubject != null) {
            viewModel.updateSubject(originalSubject!!, name, professorName, scheduleString, groupLabel)
            Toast.makeText(context, "Materia '$name' actualizada", Toast.LENGTH_SHORT).show()
        } else {
            viewModel.addSubject(name, professorName, scheduleString, requireContext(), owner, groupLabel)
        }

        viewModel.finishSelectionMode()
        dismiss()
    }

    private fun buildScheduleString(): String? {
        val scheduleBuilder = StringBuilder()
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())

        for (i in 0 until containerScheduleBlocks.childCount) {
            val blockView = containerScheduleBlocks.getChildAt(i)
            val tvStart = blockView.findViewById<TextView>(R.id.textViewStartTime)
            val tvEnd = blockView.findViewById<TextView>(R.id.textViewEndTime)
            val startTimeStr = tvStart.tag as? String
            val endTimeStr = tvEnd.tag as? String

            if (startTimeStr == null || endTimeStr == null) {
                Toast.makeText(context, "Define hora de inicio y fin para todos los bloques.", Toast.LENGTH_SHORT).show()
                return null
            }

            try {
                val startTime = sdf.parse(startTimeStr)
                val endTime = sdf.parse(endTimeStr)
                if (startTime != null && endTime != null && startTime.after(endTime)) {
                    Toast.makeText(context, "La hora de fin no puede ser anterior a la de inicio.", Toast.LENGTH_LONG).show()
                    return null
                }
            } catch (_: Exception) {
                Toast.makeText(context, "Formato de hora inválido.", Toast.LENGTH_SHORT).show()
                return null
            }

            val spinnerDay = blockView.findViewById<AutoCompleteTextView>(R.id.spinnerDay)
            val dayStr = spinnerDay.text?.toString()?.trim().orEmpty()
            if (dayStr.isEmpty()) {
                Toast.makeText(context, "Selecciona el día para todos los bloques.", Toast.LENGTH_SHORT).show()
                return null
            }
            scheduleBuilder.append(dayStr).append(" ")
                .append(startTimeStr).append(" - ").append(endTimeStr)
            val classroomStr = blockView.findViewById<TextInputEditText>(R.id.editTextClassroom)
                ?.text?.toString()?.trim().orEmpty()
            val buildingStr = blockView.findViewById<TextInputEditText>(R.id.editTextBuilding)
                ?.text?.toString()?.trim().orEmpty()
            if (classroomStr.isNotEmpty() || buildingStr.isNotEmpty()) {
                scheduleBuilder.append(" @")
                if (buildingStr.isNotEmpty() && classroomStr.isNotEmpty()) {
                    scheduleBuilder.append(buildingStr).append(':').append(classroomStr)
                } else {
                    scheduleBuilder.append(if (classroomStr.isNotEmpty()) classroomStr else buildingStr)
                }
            }
            if (i < containerScheduleBlocks.childCount - 1) {
                scheduleBuilder.append("\n")
            }
        }
        return scheduleBuilder.toString()
    }

    private fun populateScheduleBlocksFromString(schedule: String?) {
        if (schedule.isNullOrEmpty()) return
        containerScheduleBlocks.removeAllViews()
        for (line in schedule.split("\n")) {
            try {
                val parsed = parseScheduleLine(line) ?: continue
                addScheduleBlock(parsed.day, parsed.start, parsed.end, parsed.classroom, parsed.building)
            } catch (_: Exception) {
            }
        }
    }

    private data class ParsedBlock(
        val day: String,
        val start: String,
        val end: String,
        val classroom: String?,
        val building: String?
    )

    private fun parseScheduleLine(rawLine: String): ParsedBlock? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null
        val atIdx = line.indexOf('@')
        val main = if (atIdx >= 0) line.substring(0, atIdx).trim() else line
        val rawClassroom = if (atIdx >= 0) line.substring(atIdx + 1).trim() else null
        val (building, classroom) = splitBuildingClassroom(rawClassroom)
        val parts = main.split(" ")
        if (parts.size < 2) return null
        val day = parts[0]
        val times = main.substring(day.length).trim().split(" - ")
        if (times.size != 2) return null
        return ParsedBlock(day, times[0].trim(), times[1].trim(), classroom, building)
    }

    private fun splitBuildingClassroom(raw: String?): Pair<String?, String?> {
        val s = raw?.takeIf { it.isNotEmpty() } ?: return null to null
        val idx = s.indexOf(':')
        if (idx <= 0 || idx == s.length - 1) return null to s
        val b = s.substring(0, idx).trim().ifEmpty { null }
        val c = s.substring(idx + 1).trim().ifEmpty { null }
        return b to (c ?: s)
    }

    private fun formatTo12Hour(time24h: String?): String {
        if (time24h.isNullOrEmpty()) return "Hora"
        return try {
            val sdf24 = SimpleDateFormat("HH:mm", Locale.getDefault())
            val sdf12 = SimpleDateFormat("hh:mm a", Locale.getDefault())
            sdf12.format(sdf24.parse(time24h)!!)
        } catch (_: Exception) {
            "Hora"
        }
    }
}
