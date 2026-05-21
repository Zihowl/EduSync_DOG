package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Snapshot por bloque del horario oficial publicado por el servidor (un slot
 * por día/hora). Vive en paralelo a [Subject] —que sigue siendo la vista
 * agregada por materia— y permite detectar cambios a nivel de bloque:
 * - cambio de salón en un bloque específico (sin confundir con otros bloques
 *   de la misma materia),
 * - cambio de la materia que ocupa un slot (mismo grupo+día+hora pero distinto
 *   `subjectId`), incluso si la nueva materia comparte nombre con otra,
 * - aparición/desaparición de bloques al ocultar/mostrar horarios.
 *
 * La identidad de comparación entre sincronizaciones es
 * `(owner, sourceGroupId, dayOfWeek, startTime)`: el slot temporal.
 */
@Entity(
    tableName = "official_blocks",
    indices = [Index(value = ["owner", "sourceGroupId", "dayOfWeek", "startTime"])]
)
data class OfficialBlock(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val owner: String,
    /** Id del grupo/subgrupo del que proviene el bloque. */
    val sourceGroupId: Int,
    /** Id estable de la materia en el servidor (clave). 0 si desconocido. */
    val subjectId: Int,
    val subjectName: String,
    val professorName: String? = null,
    val classroom: String? = null,
    val groupLabel: String? = null,
    /** 1..7 (lunes..domingo, según el server). */
    val dayOfWeek: Int,
    /** "HH:MM[:SS]" del slot. */
    val startTime: String,
    val endTime: String,
    val subgroup: String? = null
) {
    /** Clave estable del slot temporal (sirve para deep-link y para alinear mapeos). */
    fun slotKey(): String = "$sourceGroupId|$dayOfWeek|${startTime.take(5)}"
}
