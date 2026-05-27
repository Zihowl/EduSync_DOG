package dev.zihowl.dog.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import dev.zihowl.dog.data.model.SharedTaskParticipantCache

@Dao
interface SharedTaskParticipantDao {
    @Query("SELECT * FROM shared_task_participants WHERE sharedTaskId = :sharedTaskId ORDER BY role DESC, fullName, username")
    fun getBySharedTaskId(sharedTaskId: String): List<SharedTaskParticipantCache>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(items: List<SharedTaskParticipantCache>)

    @Query("DELETE FROM shared_task_participants WHERE sharedTaskId = :sharedTaskId")
    fun deleteBySharedTaskId(sharedTaskId: String)

    /** Reemplaza la partición de una tarea compartida atómicamente. */
    @Transaction
    fun replaceForSharedTask(sharedTaskId: String, items: List<SharedTaskParticipantCache>) {
        deleteBySharedTaskId(sharedTaskId)
        if (items.isNotEmpty()) upsertAll(items)
    }
}
