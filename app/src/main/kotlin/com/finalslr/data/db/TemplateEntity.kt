package com.finals.lr.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey val templateId: String,
    val displayProfile: String,
    val imagePath: String,
    val updatedAtEpochMillis: Long,
)
