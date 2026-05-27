package dev.zihowl.dog

import android.app.Application
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zihowl.dog.data.backup.AutoBackupTrigger
import dev.zihowl.dog.data.local.AppDatabase
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.data.sync.ScheduleSyncWorker
import dev.zihowl.dog.data.sync.SyncStatusManager
import dev.zihowl.dog.notifications.ClassNotificationScheduler
import dev.zihowl.dog.notifications.DailySummaryScheduler
import dev.zihowl.dog.notifications.NotificationHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DogApplication : Application() {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repositoryDeferred = CompletableDeferred<DogRepository>()

    suspend fun repository(): DogRepository = repositoryDeferred.await()

    /**
     * Singleton de proceso: su [SyncStatusManager.networkCallback] vive durante
     * toda la vida del proceso y los reportes estáticos siempre tienen instancia.
     */
    val syncStatusManager: SyncStatusManager by lazy { SyncStatusManager(this) }

    override fun onCreate() {
        super.onCreate()
        observeProcessLifecycleForCleanShutdown()
        applicationScope.launch(Dispatchers.IO) {
            val sessionManager = SessionManager(this@DogApplication)
            if (sessionManager.role.isBlank()) {
                sessionManager.role = SessionManager.ROLE_ALUMNO
            }

            val passphrase = sessionManager.getDbPassphrase()
            // Verificación pesada (`PRAGMA cipher_integrity_check`) sólo cuando
            // hay sospecha: primer arranque, cierre anómalo previo, o pasó más
            // de una semana desde la última. En arranques tibios normales se
            // omite y la apertura cae directo a Room — si SQLCipher detecta
            // corrupción al abrir, lanzamos `verifyOrQuarantine` como fallback.
            val now = System.currentTimeMillis()
            val weekMs = 7L * 24 * 60 * 60 * 1000
            val shouldVerify = !sessionManager.cleanShutdown ||
                sessionManager.lastIntegrityCheckAt == 0L ||
                (now - sessionManager.lastIntegrityCheckAt) > weekMs
            if (shouldVerify) {
                val verifyResult = AppDatabase.verifyOrQuarantine(this@DogApplication, passphrase)
                if (verifyResult is AppDatabase.Companion.VerifyResult.Corrupted) {
                    sessionManager.lastCorruptionAt = System.currentTimeMillis()
                    sessionManager.lastQuarantinedDbPath = verifyResult.quarantinedPath
                }
                sessionManager.lastIntegrityCheckAt = now
            }
            // Marca el proceso como "en uso"; ON_STOP volverá a poner true.
            sessionManager.cleanShutdown = false
            val db = try {
                AppDatabase.getInstance(this@DogApplication, passphrase).also {
                    // Precalienta el keying de la conexión escritora para que el
                    // primer query desde MainActivity no pague el costo en serie.
                    it.openHelper.writableDatabase.query("SELECT 1").use { _ -> }
                }
            } catch (e: Exception) {
                Log.e("DogApplication", "Apertura inicial falló, ejecutando verifyOrQuarantine", e)
                val verifyResult = AppDatabase.verifyOrQuarantine(this@DogApplication, passphrase)
                if (verifyResult is AppDatabase.Companion.VerifyResult.Corrupted) {
                    sessionManager.lastCorruptionAt = System.currentTimeMillis()
                    sessionManager.lastQuarantinedDbPath = verifyResult.quarantinedPath
                }
                sessionManager.lastIntegrityCheckAt = System.currentTimeMillis()
                AppDatabase.getInstance(this@DogApplication, passphrase)
            }
            val repo = DogRepository(
                db.subjectDao(),
                db.taskDao(),
                db.noteDao(),
                db.manualEventDao(),
                db.syncQueueDao(),
                db.notificationDao(),
                db.sharedTaskDao(),
                db.sharedTaskParticipantDao(),
                db.officialBlockDao(),
                syncKeyProvider = { sessionManager.getSyncAesKey() },
                initialOwner = sessionManager.currentOwner()
            )
            repositoryDeferred.complete(repo)

            NotificationHelper.createNotificationChannel(this@DogApplication)
            ClassNotificationScheduler.scheduleNextClass(this@DogApplication)
            DailySummaryScheduler.scheduleNext(this@DogApplication)

            setUpAutoBackup(sessionManager)
            setUpScheduleBackgroundSync(sessionManager)
        }
    }

    /**
     * Observa ON_STOP del proceso para marcar [SessionManager.cleanShutdown].
     * Si el próximo arranque encuentra el flag en `false`, significa que el
     * sistema mató el proceso (kill, crash, batería) y conviene ejecutar el
     * `cipher_integrity_check` aunque no haya pasado la ventana de 7 días.
     */
    private fun observeProcessLifecycleForCleanShutdown() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _: LifecycleOwner, event: Lifecycle.Event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    // EncryptedSharedPreferences es rápido pero sigue siendo IO;
                    // ON_STOP corre en main, lo escribimos en background.
                    applicationScope.launch(Dispatchers.IO) {
                        SessionManager(this@DogApplication).cleanShutdown = true
                    }
                }
            }
        )
    }

    /**
     * Mantiene actualizado el horario oficial aun con la app cerrada
     * (RQF-APP-27/28/29). Sin esto, los cambios publicados por el docente
     * solo llegaban al alumno al abrir DOG, y se perdían si el servidor
     * caía entre tanto. Combinamos un periódico (15 min) con corridas
     * puntuales al recuperar red.
     */
    private fun setUpScheduleBackgroundSync(sessionManager: SessionManager) {
        if (!sessionManager.isGuestMode && sessionManager.isLoggedIn) {
            ScheduleSyncWorker.enqueuePeriodic(this@DogApplication)
        }
        syncStatusManager.addOnNetworkAvailableListener {
            if (!sessionManager.isGuestMode && sessionManager.isLoggedIn) {
                ScheduleSyncWorker.enqueueNow(this@DogApplication)
            }
        }
    }

    /**
     * Conecta los disparadores de respaldo automático (RQNF-APP-26): respalda al
     * pasar la app a segundo plano y al recuperar la conexión a internet.
     */
    private suspend fun setUpAutoBackup(sessionManager: SessionManager) {
        val trigger = AutoBackupTrigger(
            appContext = this@DogApplication,
            scope = applicationScope,
            session = sessionManager,
            repositoryProvider = { repository() }
        )
        syncStatusManager.addOnNetworkAvailableListener {
            trigger.requestBackup("network")
        }
        withContext(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _: LifecycleOwner, event: Lifecycle.Event ->
                    if (event == Lifecycle.Event.ON_STOP) {
                        trigger.requestBackup("background")
                    }
                }
            )
        }
    }
}
