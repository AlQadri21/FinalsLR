package com.finals.lr.scheduler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DailySchedulerTest {
    @Test
    fun schedulePersistsConfigAndTargetsNextLocalOccurrence() {
        val store = FakeStore()
        val alarm = FakeAlarm()
        val scheduler = DailyScheduler(
            store = store,
            alarm = alarm,
            now = { Instant.parse("2026-12-06T20:00:00Z") },
        )
        val config = ScheduleConfig(6, 30, "UTC", enabled = true)

        scheduler.schedule(config)

        assertEquals(config, store.value)
        assertEquals(Instant.parse("2026-12-07T06:30:00Z"), alarm.scheduledFor)
    }

    @Test
    fun disabledScheduleIsSavedAndAlarmIsCancelled() {
        val store = FakeStore()
        val alarm = FakeAlarm()
        val scheduler = DailyScheduler(store, alarm)

        scheduler.schedule(ScheduleConfig(7, 0, "UTC", enabled = true))
        scheduler.schedule(ScheduleConfig(7, 0, "UTC", enabled = false))

        assertEquals(false, store.value?.enabled)
        assertNull(alarm.scheduledFor)
        assertEquals(1, alarm.cancelCalls)
    }

    @Test
    fun configRejectsInvalidClockAndTimezone() {
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleConfig(24, 0, "UTC", enabled = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleConfig(7, 60, "UTC", enabled = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleConfig(7, 0, "Mars/Olympus", enabled = true)
        }
    }

    private class FakeStore : ScheduleStore {
        var value: ScheduleConfig? = null
        override fun save(config: ScheduleConfig) {
            value = config
        }
        override fun load(): ScheduleConfig? = value
    }

    private class FakeAlarm : ScheduleAlarm {
        var scheduledFor: Instant? = null
        var cancelCalls = 0
        override fun schedule(at: Instant) {
            scheduledFor = at
        }
        override fun cancel() {
            scheduledFor = null
            cancelCalls++
        }
    }
}
