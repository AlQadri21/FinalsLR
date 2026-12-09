package com.finals.lr.scheduler

import com.finals.lr.data.db.ProfileDao
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.data.db.RunLedger
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.TaskType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ProfileQueueTest {
    @Test
    fun selectsEnabledProfilesInStableOrderAndSkipsCompletedProfiles() = runBlocking {
        val dao = FakeProfileDao(
            listOf(profile("p-c"), profile("p-disabled", enabled = false), profile("p-a"), profile("p-b")),
        )
        val ledger = FakeLedger().apply { completeAll("p-a") }
        val queue = ProfileQueue(dao, ledger)

        assertEquals(ProfileId("p-b"), queue.nextIncomplete(LocalDate.of(2026, 12, 6)))
        ledger.completeAll("p-b")
        assertEquals(ProfileId("p-c"), queue.nextIncomplete(LocalDate.of(2026, 12, 6)))
        ledger.completeAll("p-c")
        assertNull(queue.nextIncomplete(LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun failedProfileRemainsEligibleForRetry() = runBlocking {
        val ledger = FakeLedger().apply {
            recordFailure(ProfileId("retry"), LocalDate.of(2026, 12, 6), TaskType.DAILY_LOGIN, AutomationState.LOGIN_DAILY, "TEST_FAILURE")
        }
        val queue = ProfileQueue(FakeProfileDao(listOf(profile("retry"))), ledger)

        assertEquals(ProfileId("retry"), queue.nextIncomplete(LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun manualNavigationAndQueuePositionFollowConfiguredStableOrder() = runBlocking {
        val queue = ProfileQueue(
            FakeProfileDao(listOf(profile("p-b"), profile("p-a"))),
            FakeLedger(),
        )

        assertEquals(0, queue.currentPosition)
        assertEquals(ProfileId("p-a"), queue.next())
        assertEquals(1, queue.currentPosition)
        assertEquals(ProfileId("p-b"), queue.next())
        assertEquals(2, queue.currentPosition)
        assertEquals(ProfileId("p-a"), queue.previous())
    }

    @Test
    fun resetSelectionClearsStalePointerAndStartsFromUpdatedProfiles() = runBlocking {
        val dao = FakeProfileDao(listOf(profile("old-1"), profile("old-2")))
        val queue = ProfileQueue(dao, FakeLedger())

        assertEquals(ProfileId("old-1"), queue.next())
        assertEquals(1, queue.currentPosition)

        dao.delete("old-1")
        dao.delete("old-2")
        dao.upsert(profile("new-a"))
        dao.upsert(profile("new-b"))
        queue.resetSelection()

        assertNull(queue.currentProfileId)
        assertEquals(0, queue.currentPosition)
        assertEquals(ProfileId("new-a"), queue.next())
        assertEquals(1, queue.currentPosition)
        assertEquals(ProfileId("new-a"), queue.nextIncomplete(LocalDate.of(2026, 12, 8)))
    }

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
        val failures = mutableListOf<String>()
        fun completeAll(profileId: String) {
            TaskType.entries.forEach { completed += Triple(profileId, LocalDate.of(2026, 12, 6), it) }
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
        ) {
            failures += errorCode
        }
    }
}
