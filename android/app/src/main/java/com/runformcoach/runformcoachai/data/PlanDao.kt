package com.runformcoach.runformcoachai.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PlanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SavedPlanEntity): Long

    @Query("SELECT * FROM saved_plans WHERE user_id = :userId ORDER BY created_at DESC")
    fun observeAll(userId: String): Flow<List<SavedPlanEntity>>

    @Query("SELECT * FROM saved_plans WHERE user_id = :userId ORDER BY created_at DESC")
    suspend fun getAll(userId: String): List<SavedPlanEntity>

    @Query("SELECT * FROM saved_plans WHERE id = :id AND user_id = :userId")
    suspend fun getById(
        id: Long,
        userId: String,
    ): SavedPlanEntity?

    @Delete
    suspend fun delete(entity: SavedPlanEntity)

    @Query("DELETE FROM saved_plans WHERE user_id = :userId")
    suspend fun deleteAll(userId: String)
}
