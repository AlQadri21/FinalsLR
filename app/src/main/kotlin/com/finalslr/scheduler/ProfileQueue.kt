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
    /** Akun dicentang NEW + urutannya; null = belum pernah diatur (migrasi). */
    private val checkedIdsProvider: () -> List<String>? = { null },
    private val skipDoneTodayProvider: () -> Boolean = { true },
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
        val skipDone = skipDoneTodayProvider()
        val completed = mutableSetOf<String>()
        for (profile in profileDao.getAll()) {
            val id = ProfileId(profile.profileId)
            if (TaskType.entries.all { runLedger.isComplete(id, date, it) }) completed += profile.profileId
        }
        val enabled = orderedProfiles(completed, skipDone)
        for ((index, profile) in enabled.withIndex()) {
            if (profile.profileId in dispatchedIds) continue
            val id = ProfileId(profile.profileId)
            val incomplete = !skipDone || profile.profileId !in completed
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
        orderedProfiles(emptySet(), skipDoneToday = false)

    private suspend fun orderedProfiles(completed: Set<String>, skipDoneToday: Boolean): List<ProfileEntity> =
        selectOrdered(profileDao.getAll(), checkedIdsProvider(), completed, skipDoneToday)

    companion object {
        /**
         * Antrean NEW = akun dicentang sesuai urutan centang (termasuk yang
         * nonaktif di Profil, sesuai janji UI "dicentang = ikut").
         * [checkedIds] null/kosong = belum pernah diatur: fallback profil
         * aktif urut id agar jadwal lama tidak berhenti total.
         * skipDoneToday=false berarti akun selesai hari ini tetap diulang.
         */
        fun selectOrdered(
            profiles: List<ProfileEntity>,
            checkedIds: List<String>?,
            completedIds: Set<String>,
            skipDoneToday: Boolean,
        ): List<ProfileEntity> {
            val byId = profiles.associateBy { it.profileId }
            val ordered = if (checkedIds.isNullOrEmpty()) {
                profiles.filter { it.enabled }.sortedBy { it.profileId }
            } else {
                checkedIds.distinct().mapNotNull { byId[it] }
            }
            return if (skipDoneToday) ordered.filter { it.profileId !in completedIds } else ordered
        }
    }
}
