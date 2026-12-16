package com.runformcoach.runformcoachai.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Entity(
    tableName = "account_record_sync",
    primaryKeys = ["user_id", "collection", "record_id"],
)
data class AccountRecordLink(
    @ColumnInfo(name = "user_id") val userId: String,
    val collection: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "local_id") val localId: Long? = null,
    val revision: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "remote_json") val remoteJson: String? = null,
    @ColumnInfo(name = "pending_json") val pendingJson: String? = null,
    @ColumnInfo(name = "pending_delete") val pendingDelete: Boolean = false,
    val conflicted: Boolean = false,
)

@Dao
interface AccountRecordDao {
    @Query(
        "SELECT * FROM account_record_sync " +
            "WHERE user_id = :userId AND collection = :collection AND local_id = :localId",
    )
    suspend fun forLocal(
        userId: String,
        collection: String,
        localId: Long,
    ): AccountRecordLink?

    @Query(
        "SELECT * FROM account_record_sync " +
            "WHERE user_id = :userId AND collection = :collection AND record_id = :recordId",
    )
    suspend fun get(
        userId: String,
        collection: String,
        recordId: String,
    ): AccountRecordLink?

    @Query(
        "SELECT * FROM account_record_sync WHERE user_id = :userId AND collection = :collection " +
            "AND (pending_json IS NOT NULL OR pending_delete = 1) ORDER BY created_at, record_id",
    )
    suspend fun pending(
        userId: String,
        collection: String,
    ): List<AccountRecordLink>

    @Query("SELECT * FROM account_record_sync WHERE user_id = :userId AND conflicted = 1")
    suspend fun conflicts(userId: String): List<AccountRecordLink>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(link: AccountRecordLink)
}
