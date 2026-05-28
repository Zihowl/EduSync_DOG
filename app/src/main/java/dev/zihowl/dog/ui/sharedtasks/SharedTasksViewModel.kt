package dev.zihowl.dog.ui.sharedtasks

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.data.model.InboxTab
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.model.Task
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Colaboración de tareas (RQF-APP-45/46/47 + entrega FCM):
 * - Inbox con preview descifrada localmente para que el destinatario decida
 *   antes de aceptar.
 * - Outbox con estado por destinatario incluyendo "completada" para bloquear
 *   futuros toques cuando el compañero ya terminó.
 * - Descartar tras una respuesta (sender o destinatario): borra la fila local
 *   y archiva en el servidor para que no reaparezca.
 */
class SharedTasksViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: DogRepository = runBlocking {
        (application as DogApplication).repository()
    }
    private val session = SessionManager(application)
    private val client = CollaborationClient()

    /** Bandeja de entrada local (espejo del servidor), reactiva por cuenta. */
    val inbox: LiveData<List<SharedTaskInbox>> = repository.sharedTaskInbox

    private val _outbox = MutableLiveData<List<CollaborationClient.OutboxItem>>(emptyList())
    val outbox: LiveData<List<CollaborationClient.OutboxItem>> = _outbox

    /** Previews descifradas por sharedTaskId; faltantes en el mapa = no descifradas. */
    private val _previews = MutableLiveData<Map<String, TaskPreview>>(emptyMap())
    val previews: LiveData<Map<String, TaskPreview>> = _previews

    private val _loading = MutableLiveData(false)
    val loading: LiveData<Boolean> = _loading

    private val _message = MutableLiveData<String?>(null)
    val message: LiveData<String?> = _message

    fun consumeMessage() {
        _message.value = null
    }

    fun canCollaborate(): Boolean =
        !session.isGuestMode && !session.serverBaseUrl.isNullOrBlank() &&
            !session.accessToken.isNullOrBlank()

    /** Sincroniza la bandeja de entrada y de salida con el servidor. */
    fun refresh() {
        if (!canCollaborate()) return
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return
        val owner = session.currentOwner()

        _loading.value = true
        viewModelScope.launch {
            val known = repository.knownSharedTaskIds(owner)
            val remoteInbox = try {
                client.inbox(baseUrl, token)
            } catch (t: Throwable) {
                _loading.value = false
                return@launch
            }
            val previewMap = HashMap<String, TaskPreview>(_previews.value.orEmpty())
            for (item in remoteInbox) {
                repository.upsertSharedTask(
                    SharedTaskInbox(
                        sharedTaskId = item.sharedTaskId,
                        owner = owner,
                        titlePreview = item.titlePreview,
                        scope = item.scope,
                        status = item.status,
                        subState = item.subState,
                        ownerUserId = item.ownerUserId,
                        ownerUsername = item.ownerUsername,
                        ownerFullName = item.ownerFullName,
                        inviterUserId = item.inviterUserId.orEmpty(),
                        inviterUsername = item.inviterUsername.orEmpty(),
                        inviterFullName = item.inviterFullName.orEmpty(),
                        ciphertext = item.ciphertext,
                        encKey = item.encKey
                    )
                )
                SharedTaskCodec.decrypt(item.ciphertext, item.encKey)?.let { task ->
                    previewMap[item.sharedTaskId] = TaskPreview.from(task)
                }
                if (item.sharedTaskId !in known && item.status == "PENDING") {
                    val inviterName = item.inviterFullName.orEmpty()
                    val inviterUsername = item.inviterUsername.orEmpty()
                    val identity = if (inviterName.isNotBlank() || inviterUsername.isNotBlank()) {
                        displayIdentity(inviterName, inviterUsername)
                    } else {
                        displayIdentity(item.ownerFullName, item.ownerUsername)
                    }
                    repository.addNotification(
                        Notification(
                            owner = owner,
                            title = "Nueva tarea compartida",
                            body = "$identity te compartió: ${item.titlePreview}",
                            type = Notification.TYPE_TASK_SHARED,
                            subjectName = item.titlePreview,
                            newValue = item.sharedTaskId
                        )
                    )
                }
            }
            _previews.value = previewMap
            val outboxList = try {
                client.outbox(baseUrl, token)
            } catch (t: Throwable) {
                _loading.value = false
                return@launch
            }
            _outbox.value = outboxList

            // Conjunto "vivo" de tareas compartidas (modelo viral): la
            // colaboración sigue viva mientras haya al menos un participante
            // distinto a mí en estado PENDING o ACCEPTED+sub_state activo
            // (no UNLINKED). Para receptores miramos status PENDING/ACCEPTED
            // y sub_state ≠ UNLINKED en mi propia bandeja; para owners miramos
            // si hay recipients PENDING o ACCEPTED con sub_state activo.
            val active = HashSet<String>()
            for (item in remoteInbox) {
                val activeStatus = item.status == SharedTaskInbox.STATUS_PENDING ||
                    item.status == SharedTaskInbox.STATUS_ACCEPTED
                val notUnlinked = item.subState != SharedTaskInbox.SUB_STATE_UNLINKED
                if (activeStatus && notUnlinked) active.add(item.sharedTaskId)
            }
            for (item in outboxList) {
                val anyActive = item.recipients.any { r ->
                    r.status == "PENDING" ||
                        (r.status == "ACCEPTED" && r.subState != "UNLINKED")
                }
                if (anyActive) active.add(item.sharedTaskId)
            }
            // Red de seguridad: si una tarea local sigue marcada como
            // compartida pero el servidor ya no la confirma como activa
            // (porque todos los demás se desvincularon o nunca aceptaron),
            // limpia el vínculo para que el badge desaparezca y salga del
            // listado de compartidas. Solo se ejecuta cuando inbox/outbox
            // se obtuvieron con éxito; con falla de red conservamos el
            // estado previo para evitar limpiar por un timeout transitorio.
            val orphaned = repository.localSharedTaskIds(owner) - active
            for (sid in orphaned) {
                repository.clearSharedLinkage(owner, sid)
            }
            repository.setActiveSharedTaskIds(active)
            _loading.value = false
        }
    }

    private val _invitations =
        MutableLiveData<List<CollaborationClient.InboxItem>>(emptyList())
    val invitations: LiveData<List<CollaborationClient.InboxItem>> = _invitations

    private val _linked =
        MutableLiveData<List<CollaborationClient.InboxItem>>(emptyList())
    val linked: LiveData<List<CollaborationClient.InboxItem>> = _linked

    /** Carga una tab (`INVITATIONS` o `LINKED`) desde el servidor. */
    fun loadTab(tab: InboxTab) {
        if (!canCollaborate()) return
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return
        viewModelScope.launch {
            val items = client.mySharedTasks(baseUrl, token, tab.toGraphQlFilter())
            val previewMap = HashMap<String, TaskPreview>(_previews.value.orEmpty())
            for (item in items) {
                SharedTaskCodec.decrypt(item.ciphertext, item.encKey)?.let { task ->
                    previewMap[item.sharedTaskId] = TaskPreview.from(task)
                }
            }
            _previews.value = previewMap
            when (tab) {
                InboxTab.INVITATIONS -> _invitations.value = items
                InboxTab.LINKED -> _linked.value = items
            }
        }
    }

    /** Acepta o rechaza una tarea compartida (RQF-APP-46). */
    fun respond(item: SharedTaskInbox, accept: Boolean) {
        if (!canCollaborate()) {
            _message.value = "Esta función requiere conexión con el servidor"
            return
        }
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return
        val owner = session.currentOwner()

        _loading.value = true
        viewModelScope.launch {
            when (val result = client.respondSharedTask(baseUrl, token, item.sharedTaskId, accept)) {
                is CollaborationClient.RespondResult.Success -> {
                    val newStatus = if (accept) SharedTaskInbox.STATUS_ACCEPTED
                    else SharedTaskInbox.STATUS_REJECTED
                    repository.updateSharedTaskStatus(item.sharedTaskId, newStatus)
                    if (accept && result.ciphertext != null && result.encKey != null) {
                        val task = SharedTaskCodec.decrypt(result.ciphertext, result.encKey)
                        if (task != null) {
                            repository.addTask(
                                task.copy(
                                    owner = owner,
                                    linkedSharedTaskId = item.sharedTaskId,
                                    sharedSubState = Task.SUB_STATE_OPEN
                                )
                            )
                            _message.value = "Tarea aceptada y agregada a tus tareas"
                        } else {
                            _message.value = "No se pudo descifrar la tarea compartida"
                        }
                    } else {
                        _message.value = "Tarea rechazada"
                    }
                }
                CollaborationClient.RespondResult.InvitationCanceled -> {
                    repository.deleteSharedTask(item.sharedTaskId)
                    _message.value = "La tarea compartida ya no está activa"
                }
                is CollaborationClient.RespondResult.Error -> {
                    _message.value = result.message ?: "No se pudo procesar la respuesta"
                }
            }
            _loading.value = false
        }
    }

    /** Envía un recordatorio (toque) a un compañero (RQF-APP-47). */
    fun sendReminder(sharedTaskId: String, recipient: CollaborationClient.RecipientStatus) {
        if (!canCollaborate()) {
            _message.value = "Esta función requiere conexión con el servidor"
            return
        }
        if (recipient.completed) {
            _message.value = "El compañero ya completó esta tarea"
            return
        }
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return

        _loading.value = true
        viewModelScope.launch {
            when (val result = client.sendTaskReminder(baseUrl, token, sharedTaskId, recipient.userId)) {
                is CollaborationClient.ReminderResult.Success ->
                    _message.value = "Recordatorio enviado a " +
                        "${displayIdentity(recipient.fullName, recipient.username)}. " +
                        "Te quedan ${result.remaining} hoy."
                is CollaborationClient.ReminderResult.LimitReached ->
                    _message.value = "Límite alcanzado: máximo 3 recordatorios por compañero en 24 h"
                is CollaborationClient.ReminderResult.Error ->
                    _message.value = result.message ?: "No se pudo enviar el recordatorio"
            }
            _outbox.value = client.outbox(baseUrl, token)
            _loading.value = false
        }
    }

    /**
     * Descarta la tarjeta de la bandeja. En el modelo viral significa
     * "desvincularme": el servidor marca mi fila como UNLINKED y, si quedan
     * <2 participantes activos, cancela invitaciones huérfanas. Borra la copia
     * local también.
     */
    fun dismiss(sharedTaskId: String) {
        viewModelScope.launch {
            val owner = session.currentOwner()
            val localTask = repository.findTaskBySharedId(owner, sharedTaskId)
            repository.deleteSharedTask(sharedTaskId)
            if (localTask != null) repository.deleteTasks(listOf(localTask))
            if (canCollaborate()) {
                val baseUrl = session.serverBaseUrl ?: return@launch
                val token = session.accessToken ?: return@launch
                client.unlinkSharedTask(baseUrl, token, sharedTaskId)
                _outbox.value = client.outbox(baseUrl, token)
            }
        }
    }

    /**
     * Reenvía una tarea compartida a más compañeros usando el `sharedTaskId`
     * propio del solicitante (modelo viral). El servidor responde con los
     * grupos `invited`/`alreadyInvited`/`alreadyHasCopy` y la UI muestra un
     * mensaje informativo.
     */
    fun forwardShare(sharedTaskId: String, recipientIds: List<String>) {
        if (!canCollaborate()) {
            _message.value = "Esta función requiere conexión con el servidor"
            return
        }
        if (recipientIds.isEmpty()) {
            _message.value = "Selecciona al menos un compañero"
            return
        }
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return
        _loading.value = true
        viewModelScope.launch {
            when (val result = client.forwardSharedTask(baseUrl, token, sharedTaskId, recipientIds)) {
                is CollaborationClient.ForwardResult.Success -> {
                    val parts = buildList {
                        if (result.invited.isNotEmpty()) add("${result.invited.size} enviada(s)")
                        if (result.alreadyInvited.isNotEmpty())
                            add("${result.alreadyInvited.size} ya invitada(s)")
                        if (result.alreadyHasCopy.isNotEmpty())
                            add("${result.alreadyHasCopy.size} ya con copia")
                    }
                    _message.value = if (parts.isEmpty()) "Sin destinatarios nuevos"
                    else parts.joinToString(" · ")
                }
                is CollaborationClient.ForwardResult.Error ->
                    _message.value = result.message ?: "No se pudo reenviar la tarea"
            }
            _loading.value = false
        }
    }

    /**
     * Desvincula al usuario de la colaboración (modelo viral). Borra la copia
     * local y la fila del inbox; el servidor marca `UNLINKED` y, si aplica,
     * cancela invitaciones huérfanas.
     */
    fun unlinkLocal(sharedTaskId: String) {
        viewModelScope.launch {
            val owner = session.currentOwner()
            val localTask = repository.findTaskBySharedId(owner, sharedTaskId)
            if (localTask != null) repository.deleteTasks(listOf(localTask))
            repository.deleteSharedTask(sharedTaskId)
            if (canCollaborate()) {
                val baseUrl = session.serverBaseUrl ?: return@launch
                val token = session.accessToken ?: return@launch
                val canceled = client.unlinkSharedTask(baseUrl, token, sharedTaskId)
                _message.value = when (canceled) {
                    null -> "No se pudo desvincular la tarea compartida"
                    0 -> "Te desvinculaste de la tarea compartida"
                    else -> "Te desvinculaste — $canceled invitación(es) pendiente(s) canceladas"
                }
                _outbox.value = client.outbox(baseUrl, token)
            } else {
                _message.value = "Sin conexión: se desvinculará al sincronizar"
            }
        }
    }

    /**
     * Cierra la copia local como "hecho aunque no se hizo" (DISMISSED_DONE).
     * Marca completed=true en local y notifica al servidor del nuevo sub_state.
     */
    fun dismissDone(task: Task) {
        val sharedId = task.sharedTaskId() ?: return
        viewModelScope.launch {
            repository.updateTask(
                task.copy(
                    status = Task.STATUS_COMPLETED,
                    sharedSubState = Task.SUB_STATE_DISMISSED_DONE
                )
            )
            repository.updateSharedTaskSubState(sharedId, Task.SUB_STATE_DISMISSED_DONE)
            if (canCollaborate()) {
                val baseUrl = session.serverBaseUrl ?: return@launch
                val token = session.accessToken ?: return@launch
                client.setSharedTaskSubState(
                    baseUrl, token, sharedId, Task.SUB_STATE_DISMISSED_DONE
                )
            }
        }
    }

    /**
     * Reabre una copia compartida al desmarcarse como completada localmente
     * (RQF: reflejo bidireccional). Vuelve a sub_state OPEN tanto local como
     * en servidor; reactiva los toques.
     */
    fun reopenFromLocal(task: Task) {
        val sharedId = task.sharedTaskId() ?: return
        viewModelScope.launch {
            repository.updateTask(
                task.copy(
                    status = Task.STATUS_PENDING,
                    sharedSubState = Task.SUB_STATE_OPEN
                )
            )
            repository.updateSharedTaskSubState(sharedId, Task.SUB_STATE_OPEN)
            if (canCollaborate()) {
                val baseUrl = session.serverBaseUrl ?: return@launch
                val token = session.accessToken ?: return@launch
                client.setSharedTaskSubState(baseUrl, token, sharedId, Task.SUB_STATE_OPEN)
            }
        }
    }

    /** Datos descifrados de una tarea para vista previa en la bandeja. */
    data class TaskPreview(
        val title: String,
        val description: String?,
        val dueDate: Long?,
        val subjectName: String?,
        val priority: String
    ) {
        companion object {
            fun from(task: Task) = TaskPreview(
                title = task.title,
                description = task.description,
                dueDate = task.dueDate?.time,
                subjectName = task.subjectName,
                priority = task.priority
            )
        }
    }
}
