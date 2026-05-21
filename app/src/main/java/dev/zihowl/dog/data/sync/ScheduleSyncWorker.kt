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

    companion object {
        private const val PERIODIC_NAME = "schedule-sync-periodic"
        private const val ONE_SHOT_NAME = "schedule-sync-now"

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
