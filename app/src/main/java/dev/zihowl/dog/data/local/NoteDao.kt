package dev.zihowl.dog.data.local

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import dev.zihowl.dog.data.model.Note

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE deletedAt IS NULL")
    fun getAll(): LiveData<List<Note>>

    @Query("SELECT * FROM notes WHERE deletedAt IS NULL")
    fun getAllList(): List<Note>

    @Query("SELECT * FROM notes WHERE id = :id AND deletedAt IS NULL")
    fun getById(id: Int): Note?

    @Query("SELECT * FROM notes WHERE subjectName = :subjectName AND deletedAt IS NULL")
    fun getBySubjectName(subjectName: String): List<Note>

    @Query("SELECT * FROM notes WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwner(owner: String): List<Note>

    @Query("SELECT * FROM notes WHERE owner = :owner AND deletedAt IS NULL")
    fun getAllForOwnerLive(owner: String): LiveData<List<Note>>

    /** Incluye tombstones: solo para serializar el respaldo y propagar borrados. */
    @Query("SELECT * FROM notes WHERE owner = :owner")
    fun getAllForOwnerIncludingDeleted(owner: String): List<Note>

    /** Búsqueda por la identidad estable de fusión (LWW). */
    @Query("SELECT * FROM notes WHERE uuid = :uuid LIMIT 1")
    fun getByUuid(uuid: String): Note?

    @Query("SELECT COUNT(*) FROM notes WHERE owner = :owner AND deletedAt IS NULL")
    fun countForOwner(owner: String): Int

    @Query("DELETE FROM notes WHERE owner = :owner")
    fun deleteByOwner(owner: String): Int

    @Query("UPDATE notes SET owner = :to WHERE owner = :from")
    fun reassignOwner(from: String, to: String): Int

    @Insert
    fun insert(note: Note): Long

    @Update
    fun update(note: Note): Int

    @Delete
    fun delete(note: Note): Int

    @Delete
    fun deleteAll(notes: List<Note>): Int

    @Query("SELECT subjectName, COUNT(*) as count FROM notes WHERE deletedAt IS NULL GROUP BY subjectName")
    fun countBySubjectName(): List<SubjectCount>
}
