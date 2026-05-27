package dev.zihowl.dog.data.local

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import dev.zihowl.dog.data.model.Task

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE deletedAt IS NULL")
    fun getAll(): LiveData<List<Task>>

    @Query("SELECT * FROM tasks WHERE deletedAt IS NULL")
    fun getAllList(): List<Task>

    @Query("SELECT * FROM tasks WHERE id = :id AND deletedAt IS NULL")
    fun getById(id: Int): Task?

    @Query("SELECT * FROM tasks WHERE subjectName = :subjectName AND deletedAt IS NULL")
    fun getBySubjectName(subjectName: String): List<Task>

    @Query("SELECT * FROM tasks WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwner(owner: String): List<Task>

    @Query("SELECT * FROM tasks WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwnerLive(owner: String): LiveData<List<Task>>

    /** Incluye tombstones: solo para serializar el respaldo y propagar borrados. */
    @Query("SELECT * FROM tasks WHERE owner = :owner")
    fun getAllForOwnerIncludingDeleted(owner: String): List<Task>

    /** Búsqueda por la identidad estable de fusión (LWW). */
    @Query("SELECT * FROM tasks WHERE uuid = :uuid LIMIT 1")
    fun getByUuid(uuid: String): Task?

    @Query("SELECT COUNT(*) FROM tasks WHERE owner = :owner AND deletedAt IS NULL")
    fun countForOwner(owner: String): Int

    @Query("DELETE FROM tasks WHERE owner = :owner")
    fun deleteByOwner(owner: String): Int

    @Query("UPDATE tasks SET owner = :to WHERE owner = :from")
    fun reassignOwner(from: String, to: String): Int

    @Insert
    fun insert(task: Task): Long

    @Update
    fun update(task: Task): Int

    @Delete
    fun delete(task: Task): Int

    @Delete
    fun deleteAll(tasks: List<Task>): Int

    @Query("SELECT subjectName, COUNT(*) as count FROM tasks WHERE deletedAt IS NULL AND status = 'PENDING' GROUP BY subjectName")
    fun countPendingBySubjectName(): List<SubjectCount>
}
