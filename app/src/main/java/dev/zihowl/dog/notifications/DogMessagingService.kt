package dev.zihowl.dog.notifications

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Servicio de Firebase Cloud Messaging. Recibe los pushes data-only emitidos
 * por el backend para tareas compartidas y toques, los materializa en la
 * bandeja in-app (`notifications`) y dispara la notificación del sistema con
 * deep-link a Tareas compartidas.
 */
class DogMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Token nuevo (instalación, restore, rotación). Lo guardamos en sesión
     * para que `MainActivity` lo registre con el backend al abrir la app;
     * además intenta registrar al vuelo si ya hay sesión activa.
     */
    override fun onNewToken(token: String) {
        val session = SessionManager(applicationContext)
        session.pendingFcmToken = token
        Log.d(TAG, "FCM token actualizado")

        val baseUrl = session.serverBaseUrl
        val accessToken = session.accessToken
        if (!baseUrl.isNullOrBlank() && !accessToken.isNullOrBlank() && !session.isGuestMode) {
            scope.launch {
                val client = CollaborationClient()
                if (client.registerDeviceToken(baseUrl, accessToken, token)) {
                    session.pendingFcmToken = null
                    Log.d(TAG, "FCM token registrado en backend")
                }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val type = data["type"] ?: return
        val sharedTaskId = data["sharedTaskId"].orEmpty()
        val titlePreview = data["titlePreview"].orEmpty().ifBlank { "Tarea compartida" }

        Log.d(TAG, "FCM data-only recibido: type=$type sharedTaskId=$sharedTaskId")

        // Guard contra toques fantasma (modelo viral): si la copia local no
        // existe o está en estado terminal (UNLINKED/COMPLETED/DISMISSED_DONE),
        // descartamos el push silenciosamente. La consulta corre en el hilo de
        // IO; si no hay sesión activa no podemos validar y dejamos pasar.
        if (type == CollaborationClient.NotificationEvent.TYPE_TASK_REMINDER &&
            sharedTaskId.isNotBlank()
        ) {
            val app = applicationContext as? DogApplication
            if (app != null && shouldDropPhantomReminder(app, sharedTaskId)) {
                Log.d(TAG, "Descartando TASK_REMINDER fantasma para $sharedTaskId")
                return
            }
        }

        when (type) {
            CollaborationClient.NotificationEvent.TYPE_TASK_SHARED -> {
                val identity = displayIdentity(
                    data["ownerFullName"].orEmpty(),
                    data["ownerUsername"].orEmpty()
                )
                NotificationHelper.notifySharedTask(
                    applicationContext,
                    sharedTaskId,
                    title = "Nueva tarea compartida",
                    body = "$identity te compartió: $titlePreview"
                )
                persistInApp(Notification.TYPE_TASK_SHARED, sharedTaskId, "Nueva tarea compartida",
                    "$identity te compartió: $titlePreview", titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED -> {
                val identity = displayIdentity(
                    data["recipientFullName"].orEmpty(),
                    data["recipientUsername"].orEmpty()
                )
                NotificationHelper.notifyTaskResponse(
                    applicationContext,
                    sharedTaskId,
                    title = "Tarea aceptada",
                    body = "$identity aceptó: $titlePreview"
                )
                persistInApp(Notification.TYPE_TASK_RESPONSE, sharedTaskId, "Tarea aceptada",
                    "$identity aceptó: $titlePreview", titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED -> {
                val identity = displayIdentity(
                    data["recipientFullName"].orEmpty(),
                    data["recipientUsername"].orEmpty()
                )
                NotificationHelper.notifyTaskResponse(
                    applicationContext,
                    sharedTaskId,
                    title = "Tarea rechazada",
                    body = "$identity rechazó: $titlePreview"
                )
                persistInApp(Notification.TYPE_TASK_RESPONSE, sharedTaskId, "Tarea rechazada",
                    "$identity rechazó: $titlePreview", titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_TASK_REMINDER -> {
                val identity = displayIdentity(
                    data["senderFullName"].orEmpty(),
                    data["senderUsername"].orEmpty()
                )
                NotificationHelper.notifyReminder(
                    applicationContext,
                    sharedTaskId,
                    title = "Recordatorio de $identity",
                    body = "Te recordó: $titlePreview"
                )
                persistInApp(Notification.TYPE_REMINDER, sharedTaskId, "Recordatorio de $identity",
                    "Te recordó: $titlePreview", titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED -> {
                val identity = displayIdentity(
                    data["recipientFullName"].orEmpty(),
                    data["recipientUsername"].orEmpty()
                )
                NotificationHelper.notifyTaskResponse(
                    applicationContext,
                    sharedTaskId,
                    title = "Tarea completada",
                    body = "$identity completó: $titlePreview"
                )
                persistInApp(Notification.TYPE_TASK_RESPONSE, sharedTaskId, "Tarea completada",
                    "$identity completó: $titlePreview", titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_TASK_INVITATION_RESPONDED -> {
                val identity = displayIdentity(
                    data["recipientFullName"].orEmpty(),
                    data["recipientUsername"].orEmpty()
                )
                val accepted = data["accepted"]?.toBooleanStrictOrNull() ?: true
                val title = if (accepted) "Tarea aceptada" else "Tarea rechazada"
                val body = if (accepted) "$identity aceptó: $titlePreview"
                else "$identity rechazó: $titlePreview"
                NotificationHelper.notifyTaskResponse(applicationContext, sharedTaskId, title, body)
                persistInApp(Notification.TYPE_TASK_RESPONSE, sharedTaskId, title, body, titlePreview)
            }

            CollaborationClient.NotificationEvent.TYPE_INVITATION_CANCELED -> {
                NotificationHelper.notifyTaskResponse(
                    applicationContext,
                    sharedTaskId,
                    title = "Tarea compartida cancelada",
                    body = "La tarea compartida ya no está activa: $titlePreview"
                )
                persistInApp(
                    Notification.TYPE_TASK_RESPONSE, sharedTaskId,
                    "Tarea compartida cancelada",
                    "La tarea compartida ya no está activa: $titlePreview", titlePreview
                )
            }

            CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED -> {
                NotificationHelper.notifyTaskResponse(
                    applicationContext,
                    sharedTaskId,
                    title = "Tarea compartida sin compañeros",
                    body = "Ya nadie más conserva una copia de: $titlePreview"
                )
                persistInApp(
                    Notification.TYPE_TASK_RESPONSE, sharedTaskId,
                    "Tarea compartida sin compañeros",
                    "Ya nadie más conserva una copia de: $titlePreview", titlePreview
                )
            }

            else -> Log.w(TAG, "Tipo de push desconocido: $type")
        }

        // FCM-as-subscription: cada push que cambia el estado compartido
        // dispara una reconciliación con el servidor para que `activeSharedTaskIds`
        // y el outbox se actualicen al instante sin que el usuario abra la
        // pantalla de Compartidas. `SHARED_TASK_ORPHANED` además limpia el
        // vínculo local antes de reconciliar.
        scheduleSharedStateReconcile(type, sharedTaskId)
    }

    private fun scheduleSharedStateReconcile(type: String, sharedTaskId: String) {
        when (type) {
            CollaborationClient.NotificationEvent.TYPE_TASK_SHARED,
            CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED,
            CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED,
            CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED,
            CollaborationClient.NotificationEvent.TYPE_TASK_INVITATION_RESPONDED,
            CollaborationClient.NotificationEvent.TYPE_INVITATION_CANCELED,
            CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED -> { /* ok */ }
            else -> return
        }
        val session = SessionManager(applicationContext)
        if (session.isGuestMode) return
        val baseUrl = session.serverBaseUrl
        val token = session.accessToken
        if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) return
        val app = applicationContext as? DogApplication ?: return
        val owner = session.currentOwner()
        scope.launch {
            val repo = app.repository()
            if (type == CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED &&
                sharedTaskId.isNotBlank()
            ) {
                repo.clearSharedLinkage(owner, sharedTaskId)
            }
            repo.refreshSharedActiveSet(baseUrl, token, owner)
        }
    }

    /**
     * Para reminders entrantes: si la copia local no existe (porque me
     * desvinculé) o el sub_state ya cerró la colaboración, descartamos sin
     * notificar. Se ejecuta sincrónicamente con `runBlocking` aceptable: el
     * callback de FCM corre en un worker y la consulta cifrada de SQLCipher
     * suele tardar <20 ms.
     */
    private fun shouldDropPhantomReminder(app: DogApplication, sharedTaskId: String): Boolean {
        return try {
            val session = SessionManager(applicationContext)
            val owner = session.currentOwner()
            kotlinx.coroutines.runBlocking {
                val repo = app.repository()
                val task = repo.findTaskBySharedId(owner, sharedTaskId)
                val inbox = repo.findSharedTaskInbox(sharedTaskId)
                val terminalLocal = task != null &&
                    (task.sharedSubState == dev.zihowl.dog.data.model.Task.SUB_STATE_UNLINKED ||
                        task.sharedSubState == dev.zihowl.dog.data.model.Task.SUB_STATE_COMPLETED ||
                        task.sharedSubState == dev.zihowl.dog.data.model.Task.SUB_STATE_DISMISSED_DONE)
                val terminalInbox = inbox != null &&
                    (inbox.subState == dev.zihowl.dog.data.model.SharedTaskInbox.SUB_STATE_UNLINKED ||
                        inbox.subState == dev.zihowl.dog.data.model.SharedTaskInbox.SUB_STATE_COMPLETED ||
                        inbox.subState == dev.zihowl.dog.data.model.SharedTaskInbox.SUB_STATE_DISMISSED_DONE)
                (task == null && inbox == null) || terminalLocal || terminalInbox
            }
        } catch (e: Exception) {
            Log.w(TAG, "phantom-check falló, dejando pasar el push: ${e.message}")
            false
        }
    }

    private fun persistInApp(
        type: String,
        sharedTaskId: String,
        title: String,
        body: String,
        subjectName: String
    ) {
        val session = SessionManager(applicationContext)
        val owner = session.currentOwner()
        val app = applicationContext as? DogApplication ?: return
        scope.launch {
            val repo = app.repository()
            repo.addNotification(
                Notification(
                    owner = owner,
                    title = title,
                    body = body,
                    type = type,
                    subjectName = subjectName,
                    newValue = sharedTaskId
                )
            )
        }
    }

    companion object {
        private const val TAG = "DogMessagingService"
    }
}
