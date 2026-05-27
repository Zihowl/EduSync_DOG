package dev.zihowl.dog.ui.sharedtasks

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import dev.zihowl.dog.DogApplication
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
            val remoteInbox = client.inbox(baseUrl, token)
            val previewMap = HashMap<String, TaskPreview>(_previews.value.orEmpty())
            for (item in remoteInbox) {
                repository.upsertSharedTask(
                    SharedTaskInbox(
                        sharedTaskId = item.sharedTaskId,
                        owner = owner,
                        titlePreview = item.titlePreview,
                        scope = item.scope,
                        status = item.status,
                        ownerUserId = item.ownerUserId,
                        ownerUsername = item.ownerUsername,
                        ownerFullName = item.ownerFullName,
                        ciphertext = item.ciphertext,
                        encKey = item.encKey
                    )
                )
                SharedTaskCodec.decrypt(item.ciphertext, item.encKey)?.let { task ->
                    previewMap[item.sharedTaskId] = TaskPreview.from(task)
                }
                if (item.sharedTaskId !in known && item.status == "PENDING") {
                    repository.addNotification(
                        Notification(
                            owner = owner,
                            title = "Nueva tarea compartida",
                            body = "${displayIdentity(item.ownerFullName, item.ownerUsername)} " +
                                "te compartió: ${item.titlePreview}",
                            type = Notification.TYPE_TASK_SHARED,
                            subjectName = item.titlePreview,
                            newValue = item.sharedTaskId
                        )
                    )
                }
            }
            _previews.value = previewMap
            val outboxList = client.outbox(baseUrl, token)
            _outbox.value = outboxList

            // Conjunto "vivo" de tareas compartidas: usado para gating del
            // badge en la lista de tareas. Una tarea sigue siendo compartida
            // si yo (receptor) tengo invitación pendiente/aceptada o si yo
            // (dueño) tengo al menos un destinatario pendiente/aceptado.
            //
            // Nota: descartar la tarjeta del inbox sólo oculta la notificación
            // local; la colaboración sigue viva (el receptor conservó la copia
            // y puede recibir/enviar toques). Por eso NO usamos
            // `archivedByRecipient` como kill-switch y, además, unimos los ids
            // que el cliente mantiene localmente (sharedOutTaskId/linkedSharedTaskId).
            val active = HashSet<String>()
            for (item in remoteInbox) {
                if (item.status == SharedTaskInbox.STATUS_PENDING ||
                    item.status == SharedTaskInbox.STATUS_ACCEPTED
                ) active.add(item.sharedTaskId)
            }
            for (item in outboxList) {
                val anyActive = item.recipients.any { r ->
                    r.status == "PENDING" || r.status == "ACCEPTED"
                }
                if (anyActive) active.add(item.sharedTaskId)
            }
            active.addAll(repository.localSharedTaskIds(owner))
            repository.setActiveSharedTaskIds(active)
            _loading.value = false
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
                                    linkedSharedTaskId = item.sharedTaskId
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
     * Descarta la tarjeta de la bandeja una vez que el usuario ya actuó sobre
     * ella (aceptó/rechazó como destinatario, o ya no le interesa darle
     * seguimiento como emisor). Elimina la fila local de inmediato para que
     * desaparezca de la lista, y en segundo plano archiva la tarea en el
     * servidor para que no vuelva a aparecer en el próximo `refresh()`.
     */
    fun dismiss(sharedTaskId: String) {
        viewModelScope.launch {
            repository.deleteSharedTask(sharedTaskId)
            if (canCollaborate()) {
                val baseUrl = session.serverBaseUrl ?: return@launch
                val token = session.accessToken ?: return@launch
                val ok = client.archiveSharedTask(baseUrl, token, sharedTaskId)
                if (ok) {
                    _outbox.value = client.outbox(baseUrl, token)
                }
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
