package com.finals.lr.scheduler

import java.time.ZoneId

data class ScheduleConfig(
    val hour: Int,
    val minute: Int,
    val timezone: String,
    val enabled: Boolean,
) {
    init {
        require(hour in 0..23) { "Schedule hour must be between 0 and 23" }
        require(minute in 0..59) { "Schedule minute must be between 0 and 59" }
        require(timezone.isNotBlank()) { "Schedule timezone must not be blank" }
        try {
            ZoneId.of(timezone)
        } catch (error: Exception) {
            throw IllegalArgumentException("Invalid schedule timezone: $timezone", error)
        }
    }
}
