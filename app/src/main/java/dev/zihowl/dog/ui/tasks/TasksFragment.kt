package dev.zihowl.dog.ui.tasks

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.ui.main.MainActivity
import dev.zihowl.dog.ui.sharedtasks.SharedTaskCodec
import kotlinx.coroutines.launch

class TasksFragment : Fragment() {

    private lateinit var viewModel: TasksViewModel
    private lateinit var sharedTasksViewModel: dev.zihowl.dog.ui.sharedtasks.SharedTasksViewModel
    private lateinit var adapter: TasksAdapter
    private lateinit var backPressedCallback: OnBackPressedCallback
    private var emptyText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(requireActivity())[TasksViewModel::class.java]
        sharedTasksViewModel = ViewModelProvider(requireActivity())[
            dev.zihowl.dog.ui.sharedtasks.SharedTasksViewModel::class.java
        ]

        backPressedCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                viewModel.finishSelectionMode()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(this, backPressedCallback)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tasks, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupMenu()

        val recyclerView = view.findViewById<RecyclerView>(R.id.recyclerViewTasks)
        recyclerView.layoutManager = LinearLayoutManager(context)
        emptyText = view.findViewById(R.id.text_empty_tasks)

        adapter = TasksAdapter(
            onTaskStateChanged = { task -> viewModel.toggleTaskCompletion(task, requireContext()) },
            onItemClick = { task ->
                if (viewModel.isSelectionMode.value == true) {
                    viewModel.toggleSelection(task)
                } else {
                    handleEditAction(task)
                }
            },
            onItemLongClick = { task -> viewModel.toggleSelection(task) },
            onHeaderClick = { headerTitle ->
                when (headerTitle) {
                    HEADER_PENDING -> viewModel.togglePendingExpansion()
                    HEADER_NOT_COMPLETED -> viewModel.toggleNotCompletedExpansion()
                    HEADER_COMPLETED -> viewModel.toggleCompletedExpansion()
                }
            },
            onSharedBadgeClick = { task -> openNudgeSheet(task) }
        )
        recyclerView.adapter = adapter
        setupObservers()
        // Refresca el inbox/outbox para reevaluar qué tareas siguen compartidas
        // (badge en el adapter): elimina el badge cuando ya no hay invitación
        // pendiente ni compañero con copia.
        if (sharedTasksViewModel.canCollaborate()) {
            sharedTasksViewModel.refresh()
        }
    }

    private fun setupObservers() {
        viewModel.pendingTasks.observe(viewLifecycleOwner) { buildDisplayList() }
        viewModel.completedTasks.observe(viewLifecycleOwner) { buildDisplayList() }
        viewModel.notCompletedTasks.observe(viewLifecycleOwner) { buildDisplayList() }
        viewModel.isPendingExpanded.observe(viewLifecycleOwner) { buildDisplayList() }
        viewModel.isCompletedExpanded.observe(viewLifecycleOwner) { buildDisplayList() }
        viewModel.isNotCompletedExpanded.observe(viewLifecycleOwner) { buildDisplayList() }

        viewModel.isSelectionMode.observe(viewLifecycleOwner) { isSelection ->
            backPressedCallback.isEnabled = isSelection
            if (!isSelection) updateActionBarTitle("Tareas")
            requireActivity().invalidateOptionsMenu()
        }

        viewModel.activeSharedTaskIds.observe(viewLifecycleOwner) { ids ->
            adapter.setActiveSharedTaskIds(ids)
            // El menú "Enviar toque" depende del mismo gating que el badge:
            // forzamos a Android a re-evaluar la visibilidad cuando llega un
            // refresh con un conjunto nuevo.
            requireActivity().invalidateOptionsMenu()
        }

        viewModel.selectedTasks.observe(viewLifecycleOwner) { selectedTasks ->
            adapter.setSelectedItems(selectedTasks)
            if (viewModel.isSelectionMode.value == true) {
                val count = selectedTasks.size
                if (count == 0) {
                    viewModel.finishSelectionMode()
                } else {
                    updateActionBarTitle("$count seleccionadas")
                }
            }
            requireActivity().invalidateOptionsMenu()
        }
    }

    private fun buildDisplayList() {
        val displayList = mutableListOf<Any>()
        val pending = viewModel.pendingTasks.value
        val notCompleted = viewModel.notCompletedTasks.value
        val completed = viewModel.completedTasks.value

        if (!pending.isNullOrEmpty()) {
            val expanded = viewModel.isPendingExpanded.value == true
            displayList.add(TasksAdapter.SectionHeader(HEADER_PENDING, pending.size, expanded))
            if (expanded) displayList.addAll(pending)
        }

        if (!completed.isNullOrEmpty()) {
            val expanded = viewModel.isCompletedExpanded.value == true
            displayList.add(TasksAdapter.SectionHeader(HEADER_COMPLETED, completed.size, expanded))
            if (expanded) displayList.addAll(completed)
        }

        if (!notCompleted.isNullOrEmpty()) {
            val expanded = viewModel.isNotCompletedExpanded.value == true
            displayList.add(TasksAdapter.SectionHeader(HEADER_NOT_COMPLETED, notCompleted.size, expanded))
            if (expanded) displayList.addAll(notCompleted)
        }
        adapter.submitList(displayList)
        val empty = pending.isNullOrEmpty() && notCompleted.isNullOrEmpty() && completed.isNullOrEmpty()
        emptyText?.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun handleEditAction(taskToEdit: Task?) {
        val task = taskToEdit ?: run {
            val selected = viewModel.selectedTasks.value
            if (selected.isNullOrEmpty()) return
            selected.first()
        }
        AddTaskDialogFragment.newInstance(task).show(parentFragmentManager, "EditTaskDialog")
    }

    private fun setupMenu() {
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {}

            override fun onPrepareMenu(menu: Menu) {
                if (!isResumed || isNotCurrentFragment()) return
                if ((activity as? dev.zihowl.dog.ui.main.MainActivity)?.isPerformanceVisible() == true) return
                val isSelection = viewModel.isSelectionMode.value == true
                val selectedCount = viewModel.selectedTasks.value?.size ?: 0
                menu.findItem(R.id.action_add)?.isVisible = !isSelection
                menu.findItem(R.id.action_delete)?.isVisible = isSelection
                menu.findItem(R.id.action_edit)?.isVisible = isSelection && selectedCount == 1
                menu.findItem(R.id.action_mark_not_completed)?.isVisible = isSelection
                menu.findItem(R.id.action_share_task)?.isVisible = isSelection && selectedCount == 1
                val onlyOne = viewModel.selectedTasks.value?.takeIf { it.size == 1 }?.first()
                // Sólo mostramos "Enviar toque" si la tarea sigue siendo una
                // colaboración viva (mismo criterio que el badge del adapter):
                // si ya nadie tiene copia, no tiene sentido ofrecer la acción.
                // Offline (activeSharedTaskIds == null), confiamos en el flag
                // local para no parpadear.
                val activeIds = viewModel.activeSharedTaskIds.value
                val sid = onlyOne?.sharedTaskId()
                val stillLive = activeIds?.let { sid != null && sid in it }
                    ?: (onlyOne?.isShared() == true)
                menu.findItem(R.id.action_task_nudge)?.isVisible =
                    isSelection && onlyOne?.isShared() == true && stillLive

                // Acciones del modelo viral (overflow): solo para tareas
                // vinculadas vivas. "Cerrar sin hacer" no aplica si ya está
                // completada o cerrada; "Desvincular" se ofrece siempre que
                // haya vínculo activo.
                val isLinkedLive = isSelection && selectedCount == 1 &&
                    onlyOne?.isShared() == true && stillLive
                val notDoneYet = onlyOne?.status == Task.STATUS_PENDING &&
                    onlyOne.sharedSubState != Task.SUB_STATE_DISMISSED_DONE
                menu.findItem(R.id.action_task_dismiss_done)?.isVisible =
                    isLinkedLive && notDoneYet
                menu.findItem(R.id.action_task_unlink)?.isVisible = isLinkedLive
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (!isResumed || isNotCurrentFragment()) return false
                return when (menuItem.itemId) {
                    R.id.action_delete -> {
                        showDeleteConfirmationDialog()
                        true
                    }
                    R.id.action_edit -> {
                        handleEditAction(null)
                        true
                    }
                    R.id.action_mark_not_completed -> {
                        viewModel.markSelectedAsNotCompleted(requireContext())
                        true
                    }
                    R.id.action_share_task -> {
                        shareSelectedTask()
                        true
                    }
                    R.id.action_task_nudge -> {
                        openNudgeSheet()
                        true
                    }
                    R.id.action_task_dismiss_done -> {
                        dismissSelectedAsDone()
                        true
                    }
                    R.id.action_task_unlink -> {
                        confirmUnlinkSelected()
                        true
                    }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    /**
     * Comparte la tarea seleccionada con compañeros. Si la tarea ya está
     * vinculada (modelo viral), se reenvía con `ForwardSharedTask`; si no, se
     * crea una nueva colaboración con `ShareTask`.
     */
    private fun shareSelectedTask() {
        val task = viewModel.selectedTasks.value?.firstOrNull() ?: return
        val session = SessionManager(requireContext())
        if (session.isGuestMode || session.serverBaseUrl.isNullOrBlank() ||
            session.accessToken.isNullOrBlank()
        ) {
            Toast.makeText(
                requireContext(),
                "Compartir tareas requiere conexión con el servidor",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val baseUrl = session.serverBaseUrl!!
        val token = session.accessToken!!
        val client = CollaborationClient()

        val existingId = task.sharedTaskId()
        val dialog = if (existingId != null) {
            dev.zihowl.dog.ui.sharedtasks.ShareTaskDialogFragment
                .newInstanceForForward(task.title, existingId)
        } else {
            dev.zihowl.dog.ui.sharedtasks.ShareTaskDialogFragment.newInstance(task.title)
        }
        dialog.setListener(object : dev.zihowl.dog.ui.sharedtasks.ShareTaskDialogFragment.Listener {
            override fun onConfirm(
                recipients: List<CollaborationClient.ShareCandidate>,
                scope: String
            ) {
                if (recipients.isEmpty()) {
                    Toast.makeText(
                        requireContext(),
                        "Selecciona al menos un compañero",
                        Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                if (existingId != null) {
                    sharedTasksViewModel.forwardShare(existingId, recipients.map { it.userId })
                    viewModel.finishSelectionMode()
                } else {
                    sendSharedTask(client, baseUrl, token, task, recipients, scope)
                }
            }
        })
        dialog.show(parentFragmentManager, "ShareTaskDialog")
    }

    /** Cierra la tarea seleccionada como "sin hacer" (sub_state=DISMISSED_DONE). */
    private fun dismissSelectedAsDone() {
        val task = viewModel.selectedTasks.value?.singleOrNull() ?: return
        if (task.sharedTaskId() == null) return
        sharedTasksViewModel.dismissDone(task)
        viewModel.finishSelectionMode()
    }

    /** Pide confirmación y desvincula la tarea seleccionada del modelo viral. */
    private fun confirmUnlinkSelected() {
        val task = viewModel.selectedTasks.value?.singleOrNull() ?: return
        val sharedId = task.sharedTaskId() ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Desvincular tarea compartida")
            .setMessage("Tu copia se eliminará de tu listado. ¿Continuar?")
            .setPositiveButton("Desvincular") { _, _ ->
                sharedTasksViewModel.unlinkLocal(sharedId)
                viewModel.finishSelectionMode()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun sendSharedTask(
        client: CollaborationClient,
        baseUrl: String,
        token: String,
        task: Task,
        recipients: List<CollaborationClient.ShareCandidate>,
        scope: String
    ) {
        val encrypted = SharedTaskCodec.encrypt(task)
        if (encrypted == null) {
            Toast.makeText(
                requireContext(),
                "No se pudo cifrar la tarea para compartirla",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val result = client.shareTask(
                baseUrl, token,
                encrypted.ciphertext, encrypted.encKey, scope,
                task.title, recipients.map { it.userId }
            )
            val text = when (result) {
                is CollaborationClient.ShareResult.Success ->
                    "Tarea compartida con ${result.recipientCount} compañero(s)"
                is CollaborationClient.ShareResult.Error ->
                    result.message ?: "No se pudo compartir la tarea"
            }
            Toast.makeText(requireContext(), text, Toast.LENGTH_LONG).show()
            if (result is CollaborationClient.ShareResult.Success) {
                viewModel.markTaskAsSharedOut(task, result.sharedTaskId)
                viewModel.finishSelectionMode()
                // Badge "Compartida" al instante (optimista): el set se
                // reconcilia con el servidor en background para cubrir el caso
                // raro de invitación cancelada por el server entre el share y
                // el primer refresh.
                val app = requireContext().applicationContext as? dev.zihowl.dog.DogApplication
                if (app != null) {
                    val repo = app.repository()
                    repo.markSharedTaskActive(result.sharedTaskId)
                    val session = SessionManager(requireContext())
                    val baseUrl = session.serverBaseUrl
                    val accessToken = session.accessToken
                    val owner = session.currentOwner()
                    if (!session.isGuestMode && !baseUrl.isNullOrBlank() && !accessToken.isNullOrBlank()) {
                        repo.refreshSharedActiveSet(baseUrl, accessToken, owner)
                    }
                }
            }
        }
    }

    private fun openNudgeSheet() {
        val task = viewModel.selectedTasks.value?.singleOrNull() ?: return
        openNudgeSheet(task)
    }

    private fun openNudgeSheet(task: Task) {
        val sharedId = task.sharedTaskId() ?: return
        dev.zihowl.dog.ui.sharedtasks.NudgeParticipantsBottomSheet
            .newInstance(sharedId, isOwner = task.sharedOutTaskId != null)
            .show(parentFragmentManager, "NudgeParticipantsSheet")
    }

    private fun showDeleteConfirmationDialog() {
        val selected = viewModel.selectedTasks.value.orEmpty()
        // Si hay tareas vinculadas a una colaboración viva, eliminar local =
        // desvincular del lado servidor. Lo decimos explícitamente en la
        // confirmación (modelo viral) y derivamos al flujo `unlinkLocal`.
        val activeIds = viewModel.activeSharedTaskIds.value
        val linkedLive = selected.filter {
            val sid = it.sharedTaskId()
            sid != null && (activeIds?.contains(sid) ?: it.isShared())
        }
        val pureLocal = selected - linkedLive.toSet()
        val message = when {
            linkedLive.isNotEmpty() && pureLocal.isEmpty() ->
                "Tu copia se eliminará de tu listado y te desvincularás de la tarea compartida."
            linkedLive.isNotEmpty() ->
                "Algunas tareas están vinculadas: tu copia se eliminará y te desvincularás."
            else -> "¿Estás seguro de que quieres eliminar las tareas seleccionadas?"
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Confirmar Eliminación")
            .setMessage(message)
            .setPositiveButton("Eliminar") { _, _ ->
                if (pureLocal.isNotEmpty()) {
                    val target = pureLocal.toSet()
                    val orig = viewModel.selectedTasks.value.orEmpty().toSet()
                    val toRestore = orig - target
                    // deleteSelectedTasks borra todo lo seleccionado; restringimos
                    // el set a las tareas no vinculadas y restauramos selección
                    // para mantener compatibilidad con el ViewModel.
                    viewModel.replaceSelection(target)
                    viewModel.deleteSelectedTasks(requireContext())
                    viewModel.replaceSelection(toRestore)
                }
                linkedLive.forEach { t ->
                    val sid = t.sharedTaskId() ?: return@forEach
                    sharedTasksViewModel.unlinkLocal(sid)
                }
                viewModel.finishSelectionMode()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun updateActionBarTitle(title: String) {
        if (isNotCurrentFragment()) return
        (activity as? androidx.appcompat.app.AppCompatActivity)?.supportActionBar?.title = title
    }

    private fun isNotCurrentFragment(): Boolean {
        return (activity as? MainActivity)?.isCurrentTab(1) != true
    }

    companion object {
        private const val HEADER_PENDING = "Pendientes"
        private const val HEADER_NOT_COMPLETED = "No Completadas"
        private const val HEADER_COMPLETED = "Completadas"
    }
}
