package com.finals.lr.scheduler

import com.finals.lr.data.db.ProfileDao
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.data.db.RunLedger
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.TaskType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

class ProfileQueue(
    private val profileDao: ProfileDao,
    private val runLedger: RunLedger,
) : com.finals.lr.ui.overlay.ProfileQueue {
    private val mutex = Mutex()
    private var activeDate: LocalDate? = null
    private val dispatchedIds = mutableSetOf<String>()

    @Volatile
    override var currentProfileId: ProfileId? = null
        private set

    @Volatile
    override var currentPosition: Int = 0
        private set

    suspend fun nextIncomplete(date: LocalDate): ProfileId? = mutex.withLock {
        if (activeDate != date) {
            activeDate = date
            dispatchedIds.clear()
        }
        val enabled = enabledProfiles()
        for ((index, profile) in enabled.withIndex()) {
            if (profile.profileId in dispatchedIds) continue
            val id = ProfileId(profile.profileId)
            val incomplete = TaskType.entries.any { taskType ->
                !runLedger.isComplete(id, date, taskType)
            }
            if (incomplete) {
                dispatchedIds += profile.profileId
                currentProfileId = id
                currentPosition = index + 1
                return@withLock id
            }
        }
        null
    }

    suspend fun resetCycle() {
        mutex.withLock {
            dispatchedIds.clear()
        }
    }

    suspend fun resetSelection() {
        mutex.withLock {
            currentProfileId = null
            currentPosition = 0
            activeDate = null
            dispatchedIds.clear()
        }
    }

    override suspend fun previous(): ProfileId? = mutex.withLock {
        navigate(step = -1)
    }

    override suspend fun next(): ProfileId? = mutex.withLock {
        navigate(step = 1)
    }

    private suspend fun navigate(step: Int): ProfileId? {
        val enabled = enabledProfiles()
        if (enabled.isEmpty()) {
            currentProfileId = null
            currentPosition = 0
            return null
        }
        val currentIndex = currentProfileId?.let { current ->
            enabled.indexOfFirst { it.profileId == current.value }
        } ?: -1
        val targetIndex = when {
            currentIndex < 0 -> 0
            else -> (currentIndex + step).coerceIn(0, enabled.lastIndex)
        }
        val selected = ProfileId(enabled[targetIndex].profileId)
        currentProfileId = selected
        currentPosition = targetIndex + 1
        return selected
    }

    private suspend fun enabledProfiles(): List<ProfileEntity> =
        profileDao.getAll()
            .filter { it.enabled }
            .sortedBy { it.profileId }
}
