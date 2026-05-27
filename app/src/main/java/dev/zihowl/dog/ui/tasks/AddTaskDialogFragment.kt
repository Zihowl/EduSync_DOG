package dev.zihowl.dog.ui.tasks

import android.app.DatePickerDialog
import android.app.Dialog
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.textfield.TextInputEditText
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.ui.common.showAppTimePicker
import java.util.Calendar
import java.util.Date

class AddTaskDialogFragment : DialogFragment() {

    companion object {
        private const val KEY_TASK = "task"

        fun newInstance(): AddTaskDialogFragment = AddTaskDialogFragment()

        fun newInstance(task: Task): AddTaskDialogFragment {
            return AddTaskDialogFragment().apply {
                arguments = Bundle().apply {
                    putSerializable(KEY_TASK, task)
                }
            }
        }
    }

    private lateinit var viewModel: TasksViewModel
    private lateinit var subjectsViewModel: dev.zihowl.dog.ui.subjects.SubjectsViewModel
    private lateinit var editTextTitle: TextInputEditText
    private lateinit var editTextDescription: TextInputEditText
    private lateinit var spinnerSubject: AutoCompleteTextView
    private lateinit var spinnerPriority: AutoCompleteTextView
    private lateinit var textViewTaskDueDate: TextInputEditText
    private lateinit var dueDateInputLayout: com.google.android.material.textfield.TextInputLayout
    private lateinit var textViewTaskDueTime: TextInputEditText
    private lateinit var dueTimeInputLayout: com.google.android.material.textfield.TextInputLayout
    private var selectedDueDate: Date? = null
    private var selectedTimeHour: Int? = null
    private var selectedTimeMinute: Int? = null
    private var isEditing = false
    private var originalTask: Task? = null
    private var subjectInitialized = false

    private val priorityOptions = listOf("Alta", "Media", "Baja")
    private val priorityValues = listOf(Task.PRIORITY_HIGH, Task.PRIORITY_MEDIUM, Task.PRIORITY_LOW)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(requireActivity())[TasksViewModel::class.java]
        subjectsViewModel = ViewModelProvider(requireActivity())[dev.zihowl.dog.ui.subjects.SubjectsViewModel::class.java]
        arguments?.let {
            originalTask = it.getSerializable(KEY_TASK) as? Task
            isEditing = originalTask != null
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
        val view = requireActivity().layoutInflater.inflate(R.layout.dialog_add_task, null)

        editTextTitle = view.findViewById(R.id.editTextTaskTitle)
        editTextDescription = view.findViewById(R.id.editTextTaskDescription)
        spinnerSubject = view.findViewById(R.id.spinnerSubjectForTask)
        spinnerPriority = view.findViewById(R.id.spinnerPriority)
        textViewTaskDueDate = view.findViewById(R.id.textViewTaskDueDate)
        dueDateInputLayout = view.findViewById(R.id.dueDateInputLayout)
        textViewTaskDueTime = view.findViewById(R.id.textViewTaskDueTime)
        dueTimeInputLayout = view.findViewById(R.id.dueTimeInputLayout)

        val priorityAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, priorityOptions)
        spinnerPriority.setAdapter(priorityAdapter)
        spinnerPriority.setText(priorityOptions[priorityValues.indexOf(Task.PRIORITY_MEDIUM)], false)

        val subjectNames = mutableListOf("Ninguna")
        subjectsViewModel.subjects.observe(this) { subjects ->
            subjectNames.clear()
            subjectNames.add("Ninguna")
            subjects?.let { subjectNames.addAll(it.map { s -> s.name }) }
            val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, subjectNames)
            spinnerSubject.setAdapter(adapter)
            if (!subjectInitialized) {
                val initial = originalTask?.subjectName
                val text = if (!initial.isNullOrEmpty() && subjectNames.contains(initial)) initial else "Ninguna"
                spinnerSubject.setText(text, false)
                subjectInitialized = true
            }
        }

        originalTask?.let { task ->
            editTextTitle.setText(task.title)
            editTextDescription.setText(task.description)
            setDueDate(task.dueDate)
            task.dueDate?.let { d ->
                val cal = Calendar.getInstance().apply { time = d }
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val m = cal.get(Calendar.MINUTE)
                // Tareas existentes sin hora explícita quedan en 23:59: lo tomamos como "sin hora".
                if (!(h == 23 && m == 59)) setDueTime(h, m)
            }
            val pIndex = priorityValues.indexOf(task.priority)
            if (pIndex >= 0) spinnerPriority.setText(priorityOptions[pIndex], false)
        } ?: setDueDate(null)

        textViewTaskDueDate.setOnClickListener { showDatePicker() }
        dueDateInputLayout.setEndIconOnClickListener {
            setDueDate(null); setDueTime(null, null)
        }
        textViewTaskDueTime.setOnClickListener { showTimePicker() }
        dueTimeInputLayout.setEndIconOnClickListener { setDueTime(null, null) }

        builder.setView(view)
            .setTitle(if (isEditing) "Editar Tarea" else "Nueva Tarea")
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar") { _, _ -> dismiss() }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { saveTask() }
        }
        return dialog
    }

    private fun showDatePicker() {
        val calendar = Calendar.getInstance()
        selectedDueDate?.let { calendar.time = it }
        DatePickerDialog(
            requireContext(),
            { _, year, month, dayOfMonth ->
                calendar.set(year, month, dayOfMonth)
                if (selectedTimeHour == null) {
                    calendar.set(Calendar.HOUR_OF_DAY, 23)
                    calendar.set(Calendar.MINUTE, 59)
                    calendar.set(Calendar.SECOND, 0)
                    calendar.set(Calendar.MILLISECOND, 0)
                }
                setDueDate(calendar.time)
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun saveTask() {
        val title = editTextTitle.text?.toString()?.trim() ?: ""
        if (TextUtils.isEmpty(title)) {
            editTextTitle.error = "El título no puede estar vacío"
            return
        }
        if (title.length > 100) {
            editTextTitle.error = "El título no puede exceder 100 caracteres"
            return
        }
        val description = editTextDescription.text?.toString()?.trim()
        val subjectName = spinnerSubject.text?.toString()?.let {
            if (it == "Ninguna" || it.isEmpty()) null else it
        }
        val priorityStr = spinnerPriority.text?.toString() ?: ""
        val pIndex = priorityOptions.indexOf(priorityStr)
        val priority = if (pIndex >= 0) priorityValues[pIndex] else Task.PRIORITY_MEDIUM
        val sessionManager = SessionManager(requireContext())
        val owner = sessionManager.currentOwner()

        if (isEditing && originalTask != null) {
            val updated = originalTask!!.copy(
                title = title,
                description = description,
                dueDate = selectedDueDate,
                subjectName = subjectName,
                priority = priority,
                status = originalTask!!.status,
                owner = owner
            )
            viewModel.updateTask(updated, requireContext())
            viewModel.finishSelectionMode()
        } else {
            val task = Task(
                title = title,
                description = description,
                dueDate = selectedDueDate,
                subjectName = subjectName,
                priority = priority,
                owner = owner
            )
            viewModel.addTask(task, requireContext(), owner)
        }
        dismiss()
    }

    private fun setDueDate(date: Date?) {
        if (date == null) {
            selectedDueDate = null
            textViewTaskDueDate.setText("")
            dueDateInputLayout.isEndIconVisible = false
            return
        }
        // Si ya había hora seleccionada, mantenerla al cambiar de fecha.
        val cal = Calendar.getInstance().apply { time = date }
        selectedTimeHour?.let { cal.set(Calendar.HOUR_OF_DAY, it) }
        selectedTimeMinute?.let { cal.set(Calendar.MINUTE, it) }
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        selectedDueDate = cal.time
        textViewTaskDueDate.setText(formatDate(cal.time))
        dueDateInputLayout.isEndIconVisible = true
    }

    private fun showTimePicker() {
        val cal = Calendar.getInstance()
        selectedDueDate?.let { cal.time = it }
        val initHour = selectedTimeHour ?: cal.get(Calendar.HOUR_OF_DAY)
        val initMin = selectedTimeMinute ?: cal.get(Calendar.MINUTE)
        showAppTimePicker(
            fragmentManager = parentFragmentManager,
            initialHour = initHour,
            initialMinute = initMin,
            tag = "TaskDueTimePicker",
        ) { hour, minute -> setDueTime(hour, minute) }
    }

    private fun setDueTime(hour: Int?, minute: Int?) {
        selectedTimeHour = hour
        selectedTimeMinute = minute
        if (hour == null || minute == null) {
            textViewTaskDueTime.setText("")
            dueTimeInputLayout.isEndIconVisible = false
            // Si quitamos la hora, la fecha conserva su día pero a 23:59 por defecto (manejado en save).
            selectedDueDate?.let { d ->
                val cal = Calendar.getInstance().apply { time = d }
                cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                selectedDueDate = cal.time
            }
            return
        }
        val cal12 = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
        }
        textViewTaskDueTime.setText(java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(cal12.time))
        dueTimeInputLayout.isEndIconVisible = true
        selectedDueDate?.let { d ->
            val cal = Calendar.getInstance().apply { time = d }
            cal.set(Calendar.HOUR_OF_DAY, hour); cal.set(Calendar.MINUTE, minute)
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            selectedDueDate = cal.time
        }
    }

    private fun formatDate(date: Date): String {
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
        return sdf.format(date)
    }
}
