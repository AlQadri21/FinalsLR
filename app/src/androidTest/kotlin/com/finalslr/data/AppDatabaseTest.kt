package com.finals.lr.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.finals.lr.data.db.AppDatabase
import com.finals.lr.data.db.DefaultRunLedger
import com.finals.lr.data.db.RoomTaskRunRepository
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.RunResult
import com.finals.lr.domain.model.TaskType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class AppDatabaseTest {
    private lateinit var database: AppDatabase

    @Before
    fun createDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun uniqueDailyKeyIsIdempotentAndSuccessCannotBeOverwrittenByFailure() = runBlocking {
        val profileId = ProfileId("brown-1")
        val date = LocalDate.parse("2026-12-06")
        val taskType = TaskType.DAILY_LOGIN
        val ledger = DefaultRunLedger(RoomTaskRunRepository(database.taskRunDao()))
        val success = RunResult(
            taskType = taskType,
            succeeded = true,
            completedAtEpochMillis = 1_796_616_000_000,
        )

        ledger.markComplete(profileId, date, taskType, success)
        ledger.markComplete(profileId, date, taskType, success.copy(completedAtEpochMillis = 1_796_616_100_000))
        ledger.recordFailure(profileId, date, taskType, AutomationState.CLAIM_TASKS, "LATE_FAILURE")

        assertTrue(ledger.isComplete(profileId, date, taskType))
        assertEquals(1, database.taskRunDao().count(profileId.value, date.toString(), taskType.name))
        assertEquals(
            success.completedAtEpochMillis,
            database.taskRunDao().find(profileId.value, date.toString(), taskType.name)?.completedAtEpochMillis,
        )
    }
}
