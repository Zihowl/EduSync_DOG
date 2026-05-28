package dev.zihowl.dog.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.data.remote.displayIdentity
import dev.zihowl.dog.data.repository.OfficialScheduleSyncer
import dev.zihowl.dog.data.session.SessionManager
import java.util.concurrent.TimeUnit

/**
 * Sincroniza el horario oficial en segundo plano para que los cambios de
 * visibilidad/contenido publicados por el docente lleguen al alumno sin
 * depender de que abra la app (RQF-APP-27/28/29).
 *
 * - Se programa como `PeriodicWorkRequest` cada 15 minutos.
 * - Se encola una corrida puntual al recuperar conectividad y al iniciar
 *   sesión, para acortar la latencia cuando el server estuvo caído.
 * - Si la sesión es inválida (cuenta inactiva/token expirado) o el usuario
 *   está en modo invitado, devuelve `Result.success()` sin hacer nada para
 *   no consumir cuota.
 */
class ScheduleSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? DogApplication ?: return Result.success()
        val session = SessionManager(applicationContext)
        if (session.isGuestMode || !session.isLoggedIn) return Result.success()

        val weekDays = applicationContext.resources
            .getStringArray(R.array.week_days).toList()
        val repository = app.repository()
        val syncer = OfficialScheduleSyncer(
            repository = repository,
            session = session,
            weekDays = weekDays,
            appContext = applicationContext
        )
        val result = if (session.role == SessionManager.ROLE_DOCENTE) {
            syncer.syncForTeacher()
        } else {
            syncer.syncForStudent()
        }

        android.util.Log.i("ScheduleSyncWorker", "Sync result for role ${session.role}: $result")

        // Modelo viral: drenado de notification_events del servidor (eventos
        // que llegan solo durables — accepted/rejected/completed/canceled).
        // Falla silenciosamente para no interrumpir el sync principal.
        drainNotificationEvents(session)

        return when (result) {
            is OfficialScheduleSyncer.Result.Success,
            OfficialScheduleSyncer.Result.NotConfigured,
            // Sesión inválida: no reintentar; MainActivity la limpiará al abrir.
            OfficialScheduleSyncer.Result.SessionInvalid -> Result.success()
            is OfficialScheduleSyncer.Result.Error -> {
                android.util.Log.e("ScheduleSyncWorker", "Sync error: ${(result as? OfficialScheduleSyncer.Result.Error)?.message}")
                Result.retry()
            }
        }
    }

    private suspend fun drainNotificationEvents(session: SessionManager) {
        val baseUrl = session.serverBaseUrl ?: return
        val token = session.accessToken ?: return
        if (session.isGuestMode) return
        val app = applicationContext as? DogApplication ?: return
        val owner = session.currentOwner()
        val client = CollaborationClient()
        val events = runCatching {
            client.myNotificationEvents(baseUrl, token, sinceIso = null, limit = 50)
        }.getOrNull().orEmpty().filter { !it.acked }
        if (events.isEmpty()) return
        val repo = app.repository()
        val toAck = mutableListOf<String>()
        var needsSharedReconcile = false
        for (e in events) {
            val sharedTaskId = e.sharedTaskId ?: continue
            val actor = displayIdentity(e.actorFullName.orEmpty(), e.actorUsername.orEmpty())
            val title = e.titlePreview.orEmpty()
            if (e.eventType in SHARED_RECONCILE_EVENTS) needsSharedReconcile = true
            when (e.eventType) {
                CollaborationClient.NotificationEvent.TYPE_INVITATION_CANCELED -> {
                    // La invitación se canceló: borramos local y avisamos en
                    // la bandeja in-app con un mensaje genérico.
                    repo.deleteSharedTask(sharedTaskId)
                    repo.addNotification(
                        Notification(
                            owner = owner,
                            title = "Tarea compartida cancelada",
                            body = "La tarea compartida ya no está activa: $title",
                            type = Notification.TYPE_TASK_RESPONSE,
                            subjectName = title,
                            newValue = sharedTaskId
                        )
                    )
                }
                CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED -> {
                    // Quedaste como único participante: limpia el vínculo
                    // para que la tarea desaparezca del listado de
                    // compartidas y pierda el badge, pero conserva la copia
                    // local con su contenido congelado.
                    repo.clearSharedLinkage(owner, sharedTaskId)
                    repo.addNotification(
                        Notification(
                            owner = owner,
                            title = "Tarea compartida sin compañeros",
                            body = "Ya nadie más conserva una copia de: $title",
                            type = Notification.TYPE_TASK_RESPONSE,
                            subjectName = title,
                            newValue = sharedTaskId
                        )
                    )
                }
                CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED -> {
                    repo.addNotification(
                        Notification(
                            owner = owner,
                            title = "Tarea aceptada",
                            body = "$actor aceptó: $title",
                            type = Notification.TYPE_TASK_RESPONSE,
                            subjectName = title,
                            newValue = sharedTaskId
                        )
                    )
                }
                CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED -> {
                    repo.addNotification(
                        Notification(
                            owner = owner,
                            title = "Tarea rechazada",
                            body = "$actor rechazó: $title",
                            type = Notification.TYPE_TASK_RESPONSE,
                            subjectName = title,
                            newValue = sharedTaskId
                        )
                    )
                }
                CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED -> {
                    // Sin push, llega por foreground: actualizar la copia
                    // local del owner queda al refresh del outbox.
                }
            }
            toAck.add(e.id)
        }
        if (toAck.isNotEmpty()) {
            runCatching { client.ackNotificationEvents(baseUrl, token, toAck) }
        }
        if (needsSharedReconcile) {
            // Sin FCM (o con FCM caído) el badge y el outbox quedaban
            // desfasados hasta abrir Compartidas. Reconciliamos al final del
            // drain para que la UI refleje el estado del servidor.
            runCatching { repo.refreshSharedActiveSet(baseUrl, token, owner) }
        }
    }

    companion object {
        private const val PERIODIC_NAME = "schedule-sync-periodic"
        private const val ONE_SHOT_NAME = "schedule-sync-now"

        private val SHARED_RECONCILE_EVENTS = setOf(
            CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED,
            CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED,
            CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED,
            CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED,
            CollaborationClient.NotificationEvent.TYPE_INVITATION_CANCELED,
            CollaborationClient.NotificationEvent.TYPE_TASK_INVITATION_RESPONDED,
            CollaborationClient.NotificationEvent.TYPE_TASK_SHARED,
        )

        /** Programa el periódico una sola vez (KEEP). Idempotente. */
        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<ScheduleSyncWorker>(
                15, TimeUnit.MINUTES
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    1, TimeUnit.MINUTES
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /**
         * Dispara una sincronización puntual (al login, al recuperar red, al
         * volver a primer plano). Si ya hay una corrida puntual en curso, se
         * mantiene (KEEP) para no cancelarla mid-flight: cancelarla con
         * REPLACE abortaba `detectChanges` antes de emitir notificaciones.
         */
        fun enqueueNow(context: Context) {
            val builder = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
            // setExpedited requiere foreground o quota; si el sistema lo
            // rechaza, dejamos que el trabajo corra como no-expedited.
            runCatching {
                builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_SHOT_NAME,
                ExistingWorkPolicy.KEEP,
                builder.build()
            )
        }

        /** Cancela tanto el periódico como cualquier corrida puntual encolada. */
        fun cancelAll(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(ONE_SHOT_NAME)
        }
    }
}
