package com.finals.lr.domain.model

data class RunResult(
    val taskType: TaskType,
    val succeeded: Boolean,
    val completedAtEpochMillis: Long,
    val errorCode: String? = null,
) {
    init {
        require(completedAtEpochMillis >= 0L) { "Completion timestamp must not be negative" }
        require(succeeded || !errorCode.isNullOrBlank()) {
            "A failed run must include a non-blank error code"
        }
        require(errorCode.isNullOrBlank() || !succeeded) {
            "A successful run cannot include an error code"
        }
    }
}
