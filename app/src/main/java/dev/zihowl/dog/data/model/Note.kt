package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "notes", indices = [
    Index(value = ["uuid"]),
    Index(value = ["owner"]),
    Index(value = ["subjectName"]),
    Index(value = ["deletedAt"])
])
data class Note(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val content: String? = null,
    val subjectName: String? = null,
    val owner: String = "",
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val attachmentSize: Long? = null,
    /** Identidad estable del adjunto en el respaldo (tabla user_files). */
    val attachmentUuid: String? = null,
    /** Identidad estable entre dispositivos: clave de fusión del respaldo. */
    val uuid: String = "",
    /** Epoch ms de la última escritura (para Última Escritura Gana). */
    val updatedAt: Long = 0L,
    /** Tombstone: no nulo = registro borrado (epoch ms del borrado). */
    val deletedAt: Long? = null
) : Serializable
