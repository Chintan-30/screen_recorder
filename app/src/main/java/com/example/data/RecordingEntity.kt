package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val filePath: String,
    val durationMs: Long,
    val fileSize: Long,
    val timestamp: Long,
    val width: Int,
    val height: Int,
    val isMicRecorded: Boolean
) : java.io.Serializable
