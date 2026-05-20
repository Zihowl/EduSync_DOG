package dev.zihowl.dog.data.local

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import dev.zihowl.dog.data.model.Subject

@Dao
interface SubjectDao {
    @Query("SELECT * FROM subjects WHERE deletedAt IS NULL")
    fun getAll(): LiveData<List<Subject>>

    @Query("SELECT * FROM subjects WHERE deletedAt IS NULL")
    fun getAllList(): List<Subject>

    @Query("SELECT * FROM subjects WHERE id = :id AND deletedAt IS NULL")
    fun getById(id: Int): Subject?

    @Query("SELECT * FROM subjects WHERE name = :name AND deletedAt IS NULL LIMIT 1")
    fun getByName(name: String): Subject?

    @Query("SELECT * FROM subjects WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwner(owner: String): List<Subject>

    @Query("SELECT * FROM subjects WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwnerLive(owner: String): LiveData<List<Subject>>

    /** Incluye tombstones: solo para serializar el respaldo y propagar borrados. */
    @Query("SELECT * FROM subjects WHERE owner = :owner")
    fun getAllForOwnerIncludingDeleted(owner: String): List<Subject>

    /** Búsqueda por la identidad estable de fusión (LWW). */
    @Query("SELECT * FROM subjects WHERE uuid = :uuid LIMIT 1")
    fun getByUuid(uuid: String): Subject?

    @Query("SELECT * FROM subjects WHERE name = :name AND owner = :owner AND deletedAt IS NULL LIMIT 1")
    fun getByNameForOwner(name: String, owner: String): Subject?

    @Query("SELECT COUNT(*) FROM subjects WHERE owner = :owner AND deletedAt IS NULL")
    fun countForOwner(owner: String): Int

    @Query("SELECT * FROM subjects WHERE isOfficial = 1")
    fun getOfficialList(): List<Subject>

    @Query("DELETE FROM subjects WHERE isOfficial = 1")
    fun deleteAllOfficial(): Int

    @Query("DELETE FROM subjects WHERE isOfficial = 1 AND owner = :owner")
    fun deleteAllOfficialForOwner(owner: String): Int

    @Query("DELETE FROM subjects WHERE owner = :owner")
    fun deleteByOwner(owner: String): Int

    @Query("UPDATE subjects SET owner = :to WHERE owner = :from")
    fun reassignOwner(from: String, to: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM subjects WHERE name = :name AND deletedAt IS NULL)")
    fun exists(name: String): Boolean

    @Insert
    fun insert(subject: Subject): Long

    @Update
    fun update(subject: Subject): Int

    @Delete
    fun delete(subject: Subject): Int

    @Query("DELETE FROM subjects WHERE id = :id")
    fun deleteById(id: Int): Int

    @Query("DELETE FROM subjects WHERE id IN (:ids)")
    fun deleteByIds(ids: List<Int>): Int
}
