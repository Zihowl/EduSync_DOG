package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable

@Entity(tableName = "subjects", indices = [
    Index(value = ["uuid"]),
    Index(value = ["owner"]),
    Index(value = ["deletedAt"])
])
data class Subject(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    val professorName: String? = null,
    val schedule: String? = null,
    val tasksPending: Int = 0,
    val notesCount: Int = 0,
    val owner: String = "",
    /** Materia oficial sincronizada desde el servidor: solo lectura. */
    val isOfficial: Boolean = false,
    /** Grupo/subgrupo del que proviene una materia oficial (para re-sync). */
    val sourceGroupId: Int? = null,
    /** Salón asignado a la materia oficial (para detectar cambios de salón). */
    val classroom: String? = null,
    /** Etiqueta de grupo/subgrupo (ej. "1A-1") que el docente captura en lugar de su nombre. */
    val groupLabel: String? = null,
    /** Identidad estable entre dispositivos: clave de fusión del respaldo. */
    val uuid: String = "",
    /** Epoch ms de la última escritura (para Última Escritura Gana). */
    val updatedAt: Long = 0L,
    /** Tombstone: no nulo = registro borrado (epoch ms del borrado). */
    val deletedAt: Long? = null
) : Serializable
