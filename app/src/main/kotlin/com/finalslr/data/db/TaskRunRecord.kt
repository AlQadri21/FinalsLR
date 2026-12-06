package com.finals.lr.data.db

data class TaskRunRecord(
    val profileId: String,
    val localDate: String,
    val taskType: String,
    val succeeded: Boolean,
    val completedAtEpochMillis: Long,
    val failureState: String? = null,
    val errorCode: String? = null,
)
