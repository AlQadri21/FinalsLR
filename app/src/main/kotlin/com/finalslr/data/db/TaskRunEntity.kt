package com.finals.lr.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "task_runs",
    indices = [
        Index(
            value = ["profileId", "localDate", "taskType"],
            unique = true,
        ),
    ],
)
data class TaskRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String,
    val localDate: String,
    val taskType: String,
    val succeeded: Boolean,
    val completedAtEpochMillis: Long,
    val failureState: String? = null,
    val errorCode: String? = null,
) {
    fun toRecord(): TaskRunRecord = TaskRunRecord(
        profileId = profileId,
        localDate = localDate,
        taskType = taskType,
        succeeded = succeeded,
        completedAtEpochMillis = completedAtEpochMillis,
        failureState = failureState,
        errorCode = errorCode,
    )

    companion object {
        fun from(record: TaskRunRecord): TaskRunEntity = TaskRunEntity(
            profileId = record.profileId,
            localDate = record.localDate,
            taskType = record.taskType,
            succeeded = record.succeeded,
            completedAtEpochMillis = record.completedAtEpochMillis,
            failureState = record.failureState,
            errorCode = record.errorCode,
        )
    }
}
