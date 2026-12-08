package com.finals.lr.scheduler

import java.time.Instant
import java.time.ZoneId

class DailyScheduler(
    private val store: ScheduleStore,
    private val alarm: ScheduleAlarm,
    private val now: () -> Instant = { Instant.now() },
) {
    fun schedule(config: ScheduleConfig) {
        store.save(config)
        if (config.enabled) {
            alarm.schedule(nextTriggerInstant(config, now()))
        } else {
            alarm.cancel()
        }
    }

    fun cancel() {
        store.load()?.let { current ->
            if (current.enabled) {
                store.save(current.copy(enabled = false))
            }
        }
        alarm.cancel()
    }

    fun currentConfig(): ScheduleConfig? = store.load()

    fun nextTriggerInstant(
        config: ScheduleConfig,
        from: Instant = now(),
    ): Instant {
        val zone = ZoneId.of(config.timezone)
        val localNow = from.atZone(zone)
        var candidate = localNow.toLocalDate()
            .atTime(config.hour, config.minute)
            .atZone(zone)
        if (!candidate.toInstant().isAfter(from)) {
            candidate = candidate.plusDays(1)
        }
        return candidate.toInstant()
    }
}
