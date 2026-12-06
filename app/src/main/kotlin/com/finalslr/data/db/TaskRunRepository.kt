package com.finals.lr.data.db

interface TaskRunRepository {
    suspend fun find(profileId: String, localDate: String, taskType: String): TaskRunRecord?
    suspend fun markComplete(record: TaskRunRecord)
    suspend fun recordFailureIfIncomplete(record: TaskRunRecord)
}

class RoomTaskRunRepository(
    private val taskRunDao: TaskRunDao,
) : TaskRunRepository {
    override suspend fun find(profileId: String, localDate: String, taskType: String): TaskRunRecord? =
        taskRunDao.find(profileId, localDate, taskType)?.toRecord()

    override suspend fun markComplete(record: TaskRunRecord) = taskRunDao.markComplete(record)

    override suspend fun recordFailureIfIncomplete(record: TaskRunRecord) =
        taskRunDao.recordFailureIfIncomplete(record)
}
