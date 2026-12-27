package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecoveryDao {
    @Query("SELECT * FROM transfer_history ORDER BY timestamp DESC")
    fun observeAllTransfers(): Flow<List<TransferRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransfer(record: TransferRecord)

    @Query("DELETE FROM transfer_history WHERE id = :id")
    suspend fun deleteTransfer(id: Long)

    @Query("DELETE FROM transfer_history")
    suspend fun clearAllTransfers()

    @Query("SELECT * FROM saved_peers ORDER BY lastConnectedAt DESC LIMIT 10")
    fun observeSavedPeers(): Flow<List<SavedPeerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: SavedPeerEntity)

    @Query("DELETE FROM saved_peers WHERE addressKey = :addressKey")
    suspend fun deletePeer(addressKey: String)
}
