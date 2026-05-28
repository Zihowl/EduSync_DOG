package dev.zihowl.dog.ui.tasks

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.launch
import java.util.Date

class TasksViewModel(private val repository: DogRepository) : ViewModel() {

    val allTasks: LiveData<List<Task>> = repository.allTasks

    /**
     * Ids de tareas compartidas con relación viva. `null` mientras no se haya
     * sincronizado con el servidor: en ese caso el badge se muestra según el
     * estado local de la tarea para no parpadear cuando estamos offline.
     */
    val activeSharedTaskIds: LiveData<Set<String>?> = repository.activeSharedTaskIds

    val pendingTasks: LiveData<List<Task>> = MutableLiveData()
    val completedTasks: LiveData<List<Task>> = MutableLiveData()
    val notCompletedTasks: LiveData<List<Task>> = MutableLiveData()

    private val _isSelectionMode = MutableLiveData(false)
    val isSelectionMode: LiveData<Boolean> = _isSelectionMode

    private val _selectedTasks = MutableLiveData<Set<Task>>(emptySet())
    val selectedTasks: LiveData<Set<Task>> = _selectedTasks

    private val _isPendingExpanded = MutableLiveData(true)
    val isPendingExpanded: LiveData<Boolean> = _isPendingExpanded

    private val _isCompletedExpanded = MutableLiveData(true)
    val isCompletedExpanded: LiveData<Boolean> = _isCompletedExpanded

    private val _isNotCompletedExpanded = MutableLiveData(true)
    val isNotCompletedExpanded: LiveData<Boolean> = _isNotCompletedExpanded

    init {
        allTasks.observeForever { tasks ->
            val sorted = tasks?.sortedWith(compareBy(
                { when (it.priority) {
                    Task.PRIORITY_HIGH -> 0
                    Task.PRIORITY_MEDIUM -> 1
                    Task.PRIORITY_LOW -> 2
                    else -> 3
                }},
                { it.dueDate ?: Date(Long.MAX_VALUE) }
            )) ?: emptyList()
            (pendingTasks as MutableLiveData).value = sorted.filter { it.status == Task.STATUS_PENDING }
            (notCompletedTasks as MutableLiveData).value = sorted.filter { it.status == Task.STATUS_NOT_COMPLETED }
            (completedTasks as MutableLiveData).value = sorted.filter { it.status == Task.STATUS_COMPLETED }
        }
    }

    fun addTask(task: Task, context: Context, owner: String = "") {
        viewModelScope.launch {
            val saved = repository.addTask(task.copy(owner = owner))
            dev.zihowl.dog.notifications.TaskReminderScheduler.scheduleForTask(context, saved)
            Toast.makeText(context, "Tarea '${task.title}' añadida", Toast.LENGTH_SHORT).show()
        }
    }

    fun updateTask(task: Task, context: Context) {
        viewModelScope.launch {
            repository.updateTask(task)
            dev.zihowl.dog.notifications.TaskReminderScheduler.scheduleForTask(context, task)
            Toast.makeText(context, "Tarea actualizada", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleTaskCompletion(task: Task, context: Context? = null) {
        viewModelScope.launch {
            val newStatus = when (task.status) {
                Task.STATUS_PENDING -> Task.STATUS_COMPLETED
                Task.STATUS_COMPLETED -> Task.STATUS_PENDING
                else -> Task.STATUS_PENDING
            }
            val completed = newStatus == Task.STATUS_COMPLETED
            val newSubState = when {
                task.sharedTaskId() == null -> task.sharedSubState
                completed -> Task.SUB_STATE_COMPLETED
                // Si la copia estaba cerrada como "sin hacer", desmarcarla la
                // reabre limpiamente a OPEN (no preservar DISMISSED_DONE).
                else -> Task.SUB_STATE_OPEN
            }
            repository.updateTask(task.copy(status = newStatus, sharedSubState = newSubState))

            // Propaga al backend cuando la tarea proviene de una tarea
            // compartida aceptada o yo la compartí (modelo viral).
            val sharedId = task.sharedTaskId() ?: return@launch
            val ctx = context ?: return@launch
            val session = SessionManager(ctx)
            val baseUrl = session.serverBaseUrl ?: return@launch
            val accessToken = session.accessToken ?: return@launch
            if (session.isGuestMode) return@launch
            val client = CollaborationClient()
            // SetSharedTaskSubState es la API viral; markSharedTaskCompleted se
            // mantiene como retrocompatibilidad pero el sub_state es la fuente
            // de verdad. Enviamos solo uno para evitar dobles eventos.
            client.setSharedTaskSubState(baseUrl, accessToken, sharedId, newSubState ?: Task.SUB_STATE_OPEN)
        }
    }

    fun deleteSelectedTasks(context: Context) {
        val selected = _selectedTasks.value ?: return
        viewModelScope.launch {
            selected.forEach { dev.zihowl.dog.notifications.TaskReminderScheduler.cancelForTask(context, it.id) }
            // Borrar duro una copia compartida equivale a desvincularse: avisa
            // al servidor para que el resto vea que ya no participo y, si
            // quedo único, los demás reciban SHARED_TASK_ORPHANED.
            val sharedIds = selected.mapNotNull { it.sharedTaskId() }
            if (sharedIds.isNotEmpty()) {
                val session = SessionManager(context)
                val baseUrl = session.serverBaseUrl
                val token = session.accessToken
                if (!session.isGuestMode && !baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    val client = CollaborationClient()
                    for (sid in sharedIds) {
                        runCatching { client.unlinkSharedTask(baseUrl, token, sid) }
                    }
                }
            }
            repository.deleteTasks(selected.toList())
            finishSelectionMode()
            val count = selected.size
            Toast.makeText(
                context,
                "$count ${if (count > 1) " tareas eliminadas" else " tarea eliminada"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    /** Reemplaza el conjunto seleccionado (útil para acotar acciones masivas). */
    fun replaceSelection(tasks: Set<Task>) {
        _selectedTasks.value = tasks
        _isSelectionMode.value = tasks.isNotEmpty()
    }

    fun toggleSelection(task: Task) {
        val current = _selectedTasks.value?.toMutableSet() ?: mutableSetOf()
        if (current.contains(task)) {
            current.remove(task)
        } else {
            current.add(task)
        }
        _selectedTasks.value = current

        if (current.isEmpty() && _isSelectionMode.value == true) {
            finishSelectionMode()
        } else if (current.isNotEmpty() && _isSelectionMode.value != true) {
            _isSelectionMode.value = true
        }
    }

    fun finishSelectionMode() {
        _selectedTasks.value = emptySet()
        _isSelectionMode.value = false
    }

    fun togglePendingExpansion() {
        _isPendingExpanded.value = _isPendingExpanded.value != true
    }

    fun toggleCompletedExpansion() {
        _isCompletedExpanded.value = _isCompletedExpanded.value != true
    }

    fun toggleNotCompletedExpansion() {
        _isNotCompletedExpanded.value = _isNotCompletedExpanded.value != true
    }

    /**
     * Marca localmente la tarea como compartida tras un envío exitoso, para
     * que aparezca el badge "Compartida" y la opción de toques sin tener que
     * consultar el outbox en cada refresco.
     */
    fun markTaskAsSharedOut(task: Task, sharedTaskId: String) {
        viewModelScope.launch {
            repository.updateTask(task.copy(sharedOutTaskId = sharedTaskId))
        }
    }

    fun markSelectedAsNotCompleted(context: Context) {
        val selected = _selectedTasks.value ?: return
        viewModelScope.launch {
            selected.forEach { task ->
                repository.updateTask(task.copy(status = Task.STATUS_NOT_COMPLETED))
            }
            finishSelectionMode()
            val count = selected.size
            Toast.makeText(
                context,
                "$count ${if (count > 1) "tareas marcadas como no completadas" else "tarea marcada como no completada"}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCleared() {
        super.onCleared()
        allTasks.removeObserver { }
    }
}
