package com.finals.lr.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "task_results",
    indices = [Index(value = ["profileId", "localDate", "taskType"])],
)
data class TaskResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String,
    val localDate: String,
    val taskType: String,
    val resultCode: String,
    val succeeded: Boolean,
    val recordedAtEpochMillis: Long,
)
