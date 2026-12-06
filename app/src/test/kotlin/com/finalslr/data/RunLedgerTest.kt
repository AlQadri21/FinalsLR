package com.finals.lr.data

import com.finals.lr.data.db.DefaultRunLedger
import com.finals.lr.data.db.TaskRunRecord
import com.finals.lr.data.db.TaskRunRepository
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.TaskType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RunLedgerTest {
    private val profileId = ProfileId("brown-1")
    private val runDate = LocalDate.parse("2026-12-06")
    private val taskType = TaskType.DAILY_LOGIN

    @Test
    fun successfulTaskIsMarkedCompleteAndDuplicateMarkIsIdempotent() = runBlocking {
        val repository = InMemoryTaskRunRepository()
        val ledger = DefaultRunLedger(repository)
        val result = RunResult(taskType, succeeded = true, completedAtEpochMillis = 1_796_616_000_000)

        ledger.markComplete(profileId, runDate, taskType, result)
        ledger.markComplete(profileId, runDate, taskType, result.copy(completedAtEpochMillis = 1_796_616_100_000))

        assertTrue(ledger.isComplete(profileId, runDate, taskType))
        assertEquals(1, repository.records.size)
        assertEquals(1_796_616_000_000, repository.records.values.single().completedAtEpochMillis)
    }

    @Test
    fun failedTaskDoesNotCountAsCompleteAndCanBeRetried() = runBlocking {
        val repository = InMemoryTaskRunRepository()
        val ledger = DefaultRunLedger(repository)

        ledger.recordFailure(profileId, runDate, taskType, AutomationState.CLAIM_TASKS, "TEMPLATE_NOT_FOUND")
        assertFalse(ledger.isComplete(profileId, runDate, taskType))

        ledger.markComplete(
            profileId,
            runDate,
            taskType,
            RunResult(taskType, succeeded = true, completedAtEpochMillis = 1_796_616_000_000),
        )
        assertTrue(ledger.isComplete(profileId, runDate, taskType))
    }

    private class InMemoryTaskRunRepository : TaskRunRepository {
        val records = mutableMapOf<Triple<String, String, String>, TaskRunRecord>()

        override suspend fun find(profileId: String, localDate: String, taskType: String): TaskRunRecord? =
            records[Triple(profileId, localDate, taskType)]

        override suspend fun markComplete(record: TaskRunRecord) {
            val key = Triple(record.profileId, record.localDate, record.taskType)
            val existing = records[key]
            if (existing?.succeeded != true) records[key] = record
        }

        override suspend fun recordFailureIfIncomplete(record: TaskRunRecord) {
            val key = Triple(record.profileId, record.localDate, record.taskType)
            val existing = records[key]
            if (existing?.succeeded != true) records[key] = record
        }
    }
}
