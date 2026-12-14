package com.finals.lr.scheduler

import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.data.db.ProfileDao
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.data.db.RunLedger
import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskRunner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskWorkerTest {
    @Test
    fun batchSkipsCompletedProfilesAndRetriesPreviouslyFailedProfiles() = runBlocking {
        val dao = FakeProfileDao(
            listOf(profile("p-b"), profile("p-a"), profile("p-disabled", enabled = false)),
        )
        val ledger = FakeLedger().apply {
            completeAll("p-a")
            recordFailure(
                ProfileId("p-b"),
                DATE,
                TaskType.DAILY_LOGIN,
                AutomationState.LOGIN_DAILY,
                "TASK_TIMEOUT",
            )
        }
        val queue = ProfileQueue(dao, ledger)
        val executed = mutableListOf<ProfileId>()
        val worker = TaskWorker(
            queue = queue,
            runner = object : TaskRunner {
                override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                    executed += profileId
                    emit(RunEvent.Completed(profileId))
                }
            },
            taskDefinitions = { listOf(dummyTask()) },
            localDate = { DATE },
        )

        val summary = worker.runScheduledBatch()

        assertEquals(listOf(ProfileId("p-b")), executed)
        assertEquals(listOf(ProfileId("p-b")), summary.completedProfiles)
        assertFalse(summary.haltedByFatalError)
    }

    @Test
    fun fatalErrorStopsRemainingProfilesImmediately() = runBlocking {
        val dao = FakeProfileDao(listOf(profile("p-1"), profile("p-2"), profile("p-3")))
        val ledger = FakeLedger()
        val queue = ProfileQueue(dao, ledger)
        val executed = mutableListOf<ProfileId>()
        val worker = TaskWorker(
            queue = queue,
            runner = object : TaskRunner {
                override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                    executed += profileId
                    if (profileId.value == "p-1") {
                        emit(
                            RunEvent.Failed(
                                profileId = profileId,
                                state = AutomationState.CHECK_ROOT,
                                errorCode = "ROOT_DENIED",
                                rollbackRequired = false,
                            ),
                        )
                    } else {
                        emit(RunEvent.Completed(profileId))
                    }
                }
            },
            taskDefinitions = { listOf(dummyTask()) },
            localDate = { DATE },
        )

        val summary = worker.runScheduledBatch()

        assertEquals(listOf(ProfileId("p-1")), executed)
        assertTrue(summary.haltedByFatalError)
        assertEquals(listOf(ProfileId("p-1") to "ROOT_DENIED"), summary.failedProfiles)
    }

    @Test
    fun nonFatalFailureContinuesToNextProfileAndRespectsMaxLimit() = runBlocking {
        val dao = FakeProfileDao(listOf(profile("p-1"), profile("p-2"), profile("p-3")))
        val queue = ProfileQueue(dao, FakeLedger())
        val worker = TaskWorker(
            queue = queue,
            runner = object : TaskRunner {
                override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                    if (profileId.value == "p-1") {
                        emit(
                            RunEvent.Failed(
                                profileId = profileId,
                                state = AutomationState.LOGIN_DAILY,
                                errorCode = "TASK_TIMEOUT",
                                rollbackRequired = false,
                            ),
                        )
                    } else {
                        emit(RunEvent.Completed(profileId))
                    }
                }
            },
            taskDefinitions = { listOf(dummyTask()) },
            localDate = { DATE },
            maxProfilesPerRun = 2,
        )

        val summary = worker.runScheduledBatch()

        assertFalse(summary.haltedByFatalError)
        assertEquals(listOf(ProfileId("p-1"), ProfileId("p-2")), summary.processedProfiles)
        assertEquals(listOf(ProfileId("p-2")), summary.completedProfiles)
        assertEquals(listOf(ProfileId("p-1") to "TASK_TIMEOUT"), summary.failedProfiles)
    }

    @Test
    fun consecutiveNetworkErrorsHaltBatchWhenRateLimitThresholdIsReached() = runBlocking {
        val dao = FakeProfileDao(listOf(profile("p-1"), profile("p-2"), profile("p-3"), profile("p-4")))
        val queue = ProfileQueue(dao, FakeLedger())
        val worker = TaskWorker(
            queue = queue,
            runner = object : TaskRunner {
                override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                    emit(
                        RunEvent.Failed(
                            profileId = profileId,
                            state = AutomationState.LOGIN_DAILY,
                            errorCode = BotPacingConfig.NETWORK_ERROR_CODE,
                            rollbackRequired = false,
                        ),
                    )
                }
            },
            taskDefinitions = { listOf(dummyTask()) },
            localDate = { DATE },
            pacing = BotPacingConfig(maxConsecutiveNetworkErrors = 2),
        )

        val summary = worker.runScheduledBatch()

        assertTrue(summary.haltedByFatalError)
        assertEquals(listOf(ProfileId("p-1"), ProfileId("p-2")), summary.processedProfiles)
        assertEquals(
            listOf(ProfileId("p-1") to "NETWORK_ERROR", ProfileId("p-2") to "NETWORK_ERROR"),
            summary.failedProfiles,
        )
    }

    @Test
    fun scheduledBatchForcesNewWhenLocalModeIsReroll() = runBlocking {
        BotActivity.clearForTest()
        val executed = mutableListOf<ProfileId>()
        val worker = TaskWorker(
            queue = ProfileQueue(FakeProfileDao(listOf(profile("p-1"))), FakeLedger()),
            runner = object : TaskRunner {
                override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                    executed += profileId
                    emit(RunEvent.Completed(profileId))
                }
            },
            taskDefinitions = { listOf(dummyTask()) },
            localDate = { DATE },
            scheduledModeProvider = { BotMode.REROLL },
        )
        val summary = worker.runScheduledBatch()
        // Jadwal memaksa NEW: batch jalan, mode lokal REROLL diabaikan.
        assertEquals(null, summary.rejectionCode)
        assertEquals(listOf(ProfileId("p-1")), executed)
        assertFalse(BotActivity.isRunning.value)
    }

    @Test
    fun scheduledBatchRejectsWhenOverlayBotAlreadyRunning() = runBlocking {
        BotActivity.clearForTest()
        assertTrue(BotActivity.tryAcquire("overlay"))
        try {
            val executed = mutableListOf<ProfileId>()
            val worker = TaskWorker(
                queue = ProfileQueue(FakeProfileDao(listOf(profile("p-1"))), FakeLedger()),
                runner = object : TaskRunner {
                    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
                        executed += profileId
                        emit(RunEvent.Completed(profileId))
                    }
                },
                taskDefinitions = { listOf(dummyTask()) },
                localDate = { DATE },
                scheduledModeProvider = { BotMode.NEW },
            )
            val summary = worker.runScheduledBatch()
            assertEquals("BOT_ALREADY_RUNNING", summary.rejectionCode)
            assertTrue(executed.isEmpty())
        } finally {
            BotActivity.clearForTest()
        }
    }

    private fun dummyTask() = TaskDefinition(
        taskType = TaskType.DAILY_LOGIN,
        actions = listOf(
            TemplateAction(
                id = "action-1",
                templateId = "tmpl-1",
                tapOffset = ScreenPoint(0, 0),
                timeoutMs = 1_000,
                retryLimit = 0,
            ),
        ),
        expectedConfirmationText = "DONE",
    )

    private fun profile(id: String, enabled: Boolean = true) = ProfileEntity(
        profileId = id,
        displayName = id,
        fileHash = "a".repeat(64),
        enabled = enabled,
        importedAtEpochMillis = 1L,
    )

    private class FakeProfileDao(profiles: List<ProfileEntity>) : ProfileDao {
        private val records = profiles.toMutableList()
        override suspend fun getAll(): List<ProfileEntity> = records.toList()
        override suspend fun getById(profileId: String): ProfileEntity? =
            records.firstOrNull { it.profileId == profileId }
        override suspend fun upsert(profile: ProfileEntity) {
            records.removeAll { it.profileId == profile.profileId }
            records += profile
        }
        override suspend fun delete(profileId: String) {
            records.removeAll { it.profileId == profileId }
        }
    }

    private class FakeLedger : RunLedger {
        private val completed = mutableSetOf<Triple<String, LocalDate, TaskType>>()
        fun completeAll(profileId: String) {
            TaskType.entries.forEach { completed += Triple(profileId, DATE, it) }
        }
        override suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType) =
            Triple(profileId.value, localDate, taskType) in completed
        override suspend fun markComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, result: RunResult) {
            completed += Triple(profileId.value, localDate, taskType)
        }
        override suspend fun recordFailure(
            profileId: ProfileId,
            localDate: LocalDate,
            taskType: TaskType,
            state: AutomationState,
            errorCode: String,
        ) = Unit
    }

    private companion object {
        val DATE: LocalDate = LocalDate.of(2026, 12, 6)
    }
}
