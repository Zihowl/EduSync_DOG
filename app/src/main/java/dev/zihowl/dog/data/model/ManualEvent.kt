package dev.zihowl.dog.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Serializable
import java.util.Date

@Entity(tableName = "manual_events", indices = [Index(value = ["uuid"])])
data class ManualEvent(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val location: String? = null,
    val startTime: String,
    val endTime: String,
    val frequencyType: String,
    val dayOfWeek: Int? = null,
    val date: Date? = null,
    val owner: String = "",
    /** Identidad estable entre dispositivos: clave de fusión del respaldo. */
    val uuid: String = "",
    /** Epoch ms de la última escritura (para Última Escritura Gana). */
    val updatedAt: Long = 0L,
    /** Tombstone: no nulo = registro borrado (epoch ms del borrado). */
    val deletedAt: Long? = null
) : Serializable {
    companion object {
        const val FREQUENCY_UNIQUE = "UNIQUE"
        const val FREQUENCY_RECURRENT = "RECURRENT"
    }
}
