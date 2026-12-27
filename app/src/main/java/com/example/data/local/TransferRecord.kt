package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "transfer_history")
data class TransferRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val category: String,
    val protocol: String,
    val direction: String, // "RECEIVED" or "SENT"
    val sizeBytes: Long,
    val status: String, // "COMPLETED" or "FAILED"
    val peerName: String,
    val savedUri: String = "",
    val sha256Verified: Boolean = false,
    val errorMessage: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_peers")
data class SavedPeerEntity(
    @PrimaryKey val addressKey: String, // e.g. "192.168.1.25:8473" or BT MAC
    val label: String,
    val protocol: String, // "WIFI" or "BLUETOOTH"
    val host: String,
    val port: Int = 8473,
    val lastConnectedAt: Long = System.currentTimeMillis()
)
