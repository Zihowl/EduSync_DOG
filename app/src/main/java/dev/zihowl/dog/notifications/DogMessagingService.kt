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

            else -> Log.w(TAG, "Tipo de push desconocido: $type")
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
