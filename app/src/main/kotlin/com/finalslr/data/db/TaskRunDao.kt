package com.finals.lr.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class TaskRunDao {
    @Query(
        """
        SELECT * FROM task_runs
        WHERE profileId = :profileId AND localDate = :localDate AND taskType = :taskType
        LIMIT 1
        """,
    )
    abstract suspend fun find(profileId: String, localDate: String, taskType: String): TaskRunEntity?

    @Query("SELECT * FROM task_runs ORDER BY completedAtEpochMillis DESC LIMIT :limit")
    abstract suspend fun recent(limit: Int = 20): List<TaskRunEntity>

    @Query(
        """
        SELECT COUNT(*) FROM task_runs
        WHERE profileId = :profileId AND localDate = :localDate AND taskType = :taskType
        """,
    )
    abstract suspend fun count(profileId: String, localDate: String, taskType: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIfAbsent(entity: TaskRunEntity): Long

    @Query(
        """
        UPDATE task_runs
        SET succeeded = :succeeded,
            completedAtEpochMillis = :completedAtEpochMillis,
            failureState = :failureState,
            errorCode = :errorCode
        WHERE profileId = :profileId AND localDate = :localDate AND taskType = :taskType
          AND succeeded = 0
        """,
    )
    protected abstract suspend fun updateIfIncomplete(
        profileId: String,
        localDate: String,
        taskType: String,
        succeeded: Boolean,
        completedAtEpochMillis: Long,
        failureState: String?,
        errorCode: String?,
    ): Int

    @Transaction
    open suspend fun markComplete(record: TaskRunRecord) {
        insertIfAbsent(TaskRunEntity.from(record))
        updateIfIncomplete(
            profileId = record.profileId,
            localDate = record.localDate,
            taskType = record.taskType,
            succeeded = true,
            completedAtEpochMillis = record.completedAtEpochMillis,
            failureState = null,
            errorCode = null,
        )
    }

    @Transaction
    open suspend fun recordFailureIfIncomplete(record: TaskRunRecord) {
        insertIfAbsent(TaskRunEntity.from(record))
        updateIfIncomplete(
            profileId = record.profileId,
            localDate = record.localDate,
            taskType = record.taskType,
            succeeded = false,
            completedAtEpochMillis = record.completedAtEpochMillis,
            failureState = record.failureState,
            errorCode = record.errorCode,
        )
    }
}
