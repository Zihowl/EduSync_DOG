package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index

/**
 * Caché local de los participantes de una tarea compartida (dueño +
 * destinatarios ACCEPTED) con los que el usuario actual puede intercambiar
 * toques. Permite mostrar la lista en `NudgeParticipantsBottomSheet` cuando
 * no hay red o la consulta al servidor aún no completó.
 *
 * La clave es `(sharedTaskId, userId)`. Antes de hacer upsert se vacía la
 * partición por `sharedTaskId` para reflejar bajas (rechazos, archivado).
 */
@Entity(
    tableName = "shared_task_participants",
    primaryKeys = ["sharedTaskId", "userId"],
    indices = [Index("sharedTaskId")]
)
data class SharedTaskParticipantCache(
    val sharedTaskId: String,
    val userId: String,
    val username: String,
    val fullName: String,
    /** "OWNER" o "RECIPIENT". */
    val role: String,
    /** "OWNER" para el dueño, "ACCEPTED" para destinatarios. */
    val status: String,
    /** Sub-estado de su copia: OPEN | COMPLETED | DISMISSED_DONE (vacío para OWNER). */
    val subState: String = "",
    /** UUID del inviter directo de esa fila (modelo viral). */
    val inviterUserId: String = "",
    val completed: Boolean,
    val remindersSent24h: Int,
    val updatedAt: Long = System.currentTimeMillis()
)
