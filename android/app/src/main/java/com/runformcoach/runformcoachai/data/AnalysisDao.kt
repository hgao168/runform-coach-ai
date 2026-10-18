package com.runformcoach.runformcoachai.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AnalysisDao {
    /** Insert a new analysis record; returns the generated row ID. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AnalysisHistoryEntity): Long

    /** Flow-emitting all records, newest first (reactive UI). */
    @Query("SELECT * FROM analysis_history WHERE user_id = :userId ORDER BY created_at DESC")
    fun observeAll(userId: String): Flow<List<AnalysisHistoryEntity>>

    /** One-shot query for migration helpers. */
    @Query("SELECT * FROM analysis_history WHERE user_id = :userId ORDER BY created_at DESC")
    suspend fun getAll(userId: String): List<AnalysisHistoryEntity>

    /** Fetch single record by ID. */
    @Query("SELECT * FROM analysis_history WHERE id = :id AND user_id = :userId")
    suspend fun getById(
        id: Long,
        userId: String,
    ): AnalysisHistoryEntity?

    /** Delete a specific record. */
    @Delete
    suspend fun delete(entity: AnalysisHistoryEntity)

    /** Delete all records (e.g. clear history). */
    @Query("DELETE FROM analysis_history WHERE user_id = :userId")
    suspend fun deleteAll(userId: String)

    /** Count total records for this user. */
    @Query("SELECT COUNT(*) FROM analysis_history WHERE user_id = :userId")
    suspend fun countByUser(userId: String): Int
}
