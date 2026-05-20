package dev.zihowl.dog.data.local

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import dev.zihowl.dog.data.model.ManualEvent

@Dao
interface ManualEventDao {
    @Query("SELECT * FROM manual_events WHERE deletedAt IS NULL")
    fun getAll(): LiveData<List<ManualEvent>>

    @Query("SELECT * FROM manual_events WHERE deletedAt IS NULL")
    fun getAllList(): List<ManualEvent>

    @Query("SELECT * FROM manual_events WHERE id = :id AND deletedAt IS NULL")
    fun getById(id: Int): ManualEvent?

    @Query("SELECT * FROM manual_events WHERE dayOfWeek = :dayOfWeek AND deletedAt IS NULL")
    fun getByDayOfWeek(dayOfWeek: Int): List<ManualEvent>

    @Query("SELECT * FROM manual_events WHERE date = :date AND deletedAt IS NULL")
    fun getByDate(date: Long): List<ManualEvent>

    @Query("SELECT * FROM manual_events WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwner(owner: String): List<ManualEvent>

    @Query("SELECT * FROM manual_events WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwnerLive(owner: String): LiveData<List<ManualEvent>>

    /** Incluye tombstones: solo para serializar el respaldo y propagar borrados. */
    @Query("SELECT * FROM manual_events WHERE owner = :owner")
    fun getAllForOwnerIncludingDeleted(owner: String): List<ManualEvent>

    /** Búsqueda por la identidad estable de fusión (LWW). */
    @Query("SELECT * FROM manual_events WHERE uuid = :uuid LIMIT 1")
    fun getByUuid(uuid: String): ManualEvent?

    @Query("SELECT COUNT(*) FROM manual_events WHERE owner = :owner AND deletedAt IS NULL")
    fun countForOwner(owner: String): Int

    @Query("DELETE FROM manual_events WHERE owner = :owner")
    fun deleteByOwner(owner: String): Int

    @Query("UPDATE manual_events SET owner = :to WHERE owner = :from")
    fun reassignOwner(from: String, to: String): Int

    @Insert
    fun insert(event: ManualEvent): Long

    @Update
    fun update(event: ManualEvent): Int

    @Delete
    fun delete(event: ManualEvent): Int

    @Delete
    fun deleteAll(events: List<ManualEvent>): Int
}
