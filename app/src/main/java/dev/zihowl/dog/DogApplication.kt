package dev.zihowl.dog

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zihowl.dog.data.backup.AutoBackupTrigger
import dev.zihowl.dog.data.local.AppDatabase
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.data.sync.SyncStatusManager
import dev.zihowl.dog.notifications.ClassNotificationScheduler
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
        applicationScope.launch(Dispatchers.IO) {
            val sessionManager = SessionManager(this@DogApplication)
            if (sessionManager.role.isBlank()) {
                sessionManager.role = SessionManager.ROLE_ALUMNO
            }

            val passphrase = sessionManager.getDbPassphrase()
            val verifyResult = AppDatabase.verifyOrQuarantine(this@DogApplication, passphrase)
            if (verifyResult is AppDatabase.Companion.VerifyResult.Corrupted) {
                sessionManager.lastCorruptionAt = System.currentTimeMillis()
                sessionManager.lastQuarantinedDbPath = verifyResult.quarantinedPath
            }
            val db = AppDatabase.getInstance(this@DogApplication, passphrase)
            val repo = DogRepository(
                db.subjectDao(),
                db.taskDao(),
                db.noteDao(),
                db.manualEventDao(),
                db.syncQueueDao(),
                db.notificationDao(),
                db.sharedTaskDao(),
                syncKeyProvider = { sessionManager.getSyncAesKey() },
                initialOwner = sessionManager.currentOwner()
            )
            repositoryDeferred.complete(repo)

            NotificationHelper.createNotificationChannel(this@DogApplication)
            ClassNotificationScheduler.scheduleNextClass(this@DogApplication)

            setUpAutoBackup(sessionManager)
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
