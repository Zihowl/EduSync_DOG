package dev.zihowl.dog.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.zihowl.dog.data.model.OfficialBlock

@Dao
interface OfficialBlockDao {
    @Query("SELECT * FROM official_blocks WHERE owner = :owner")
    fun getAllForOwner(owner: String): List<OfficialBlock>

    @Query("DELETE FROM official_blocks WHERE owner = :owner")
    fun deleteAllForOwner(owner: String): Int

    @Query("DELETE FROM official_blocks WHERE owner = :owner")
    fun deleteByOwner(owner: String): Int

    @Query("UPDATE official_blocks SET owner = :to WHERE owner = :from")
    fun reassignOwner(from: String, to: String): Int

    @Insert
    fun insertAll(blocks: List<OfficialBlock>)
}
