package dev.zihowl.dog.data.backup

import android.content.Context
import dev.zihowl.dog.data.repository.DogRepository
import dev.zihowl.dog.data.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Dispara respaldos automáticos del usuario contra el servidor (RQNF-APP-26).
 *
 * Aplica un *debounce*: varias peticiones seguidas (p. ej. al recuperar la red)
 * se colapsan en un único respaldo. [triggerNow] respalda de inmediato.
 *
 * Solo respalda si hay una sesión real (no modo invitado) con servidor, token
 * y clave de cifrado; en caso contrario es un no-op silencioso.
 */
class AutoBackupTrigger(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val session: SessionManager,
    private val repositoryProvider: suspend () -> DogRepository
) {
    private companion object {
        const val DEBOUNCE_MS = 5_000L
    }

    private val runMutex = Mutex()
    private var pendingJob: Job? = null

    /** Programa un respaldo tras el debounce; cancela cualquier respaldo pendiente. */
    fun requestBackup(reason: String) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(DEBOUNCE_MS)
            runBackup()
        }
    }

    /** Respalda de inmediato, sin esperar el debounce. */
    fun triggerNow() {
        pendingJob?.cancel()
        scope.launch { runBackup() }
    }

    private suspend fun runBackup() {
        if (session.isGuestMode || !session.isLoggedIn) return
        if (session.accessToken.isNullOrBlank() || session.serverBaseUrl.isNullOrBlank()) return
        if (session.backupKeyBase64.isNullOrBlank()) return
        val owner = session.currentOwner()
        if (owner == SessionManager.GUEST_KEY) return

        runMutex.withLock {
            val repository = repositoryProvider()
            runCatching {
                BackupManager(appContext, repository, session).uploadBackup(owner)
            }
        }
    }
}
