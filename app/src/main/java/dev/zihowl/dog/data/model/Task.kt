package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable
import java.util.Date

@Entity(tableName = "tasks", indices = [
    Index(value = ["uuid"]),
    Index(value = ["owner"]),
    Index(value = ["subjectName"]),
    Index(value = ["deletedAt"])
])
data class Task(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val description: String? = null,
    val dueDate: Date? = null,
    val status: String = STATUS_PENDING,
    val subjectName: String? = null,
    val owner: String = "",
    val priority: String = "MEDIUM",
    /** Identidad estable entre dispositivos: clave de fusión del respaldo. */
    val uuid: String = "",
    /** Epoch ms de la última escritura (para Última Escritura Gana). */
    val updatedAt: Long = 0L,
    /** Tombstone: no nulo = registro borrado (epoch ms del borrado). */
    val deletedAt: Long? = null,
    /**
     * Si esta tarea se creó al aceptar una tarea compartida (RQF-APP-46),
     * guarda el `sharedTaskId` de origen para que al marcarla como completada
     * podamos notificar al remitente (RQF-APP-47 + bloqueo de toques).
     */
    val linkedSharedTaskId: String? = null,
    /**
     * Si esta tarea fue compartida por el usuario actual, guarda el
     * `sharedTaskId` devuelto por el servidor. Permite marcarla como
     * "Compartida" en la lista local y abrir la hoja de toques sin tener que
     * consultar el outbox cada vez.
     */
    val sharedOutTaskId: String? = null,
    /**
     * Sub-estado de mi copia de tarea compartida (modelo viral 010_collab_viral):
     * `OPEN`, `COMPLETED`, `DISMISSED_DONE`, `UNLINKED`. `null` cuando la tarea
     * no está vinculada a una colaboración. Reflejo bidireccional con `status`:
     * marcar la tarea como completada localmente la pone en COMPLETED; reabrirla
     * la regresa a OPEN. `DISMISSED_DONE` lo activa explícitamente "Cerrar sin
     * hacer". Desvincular pone `UNLINKED` (la copia se elimina localmente, así
     * que normalmente ese estado solo vive durante el push pendiente).
     */
    val sharedSubState: String? = null
) : Serializable {

    fun isShared(): Boolean = linkedSharedTaskId != null || sharedOutTaskId != null

    fun sharedTaskId(): String? = linkedSharedTaskId ?: sharedOutTaskId

    companion object {
        const val PRIORITY_HIGH = "HIGH"
        const val PRIORITY_MEDIUM = "MEDIUM"
        const val PRIORITY_LOW = "LOW"
        const val STATUS_PENDING = "PENDING"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_NOT_COMPLETED = "NOT_COMPLETED"

        const val SUB_STATE_OPEN = "OPEN"
        const val SUB_STATE_COMPLETED = "COMPLETED"
        const val SUB_STATE_DISMISSED_DONE = "DISMISSED_DONE"
        const val SUB_STATE_UNLINKED = "UNLINKED"
    }
}
