package com.finals.lr.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val profileId: String,
    val displayName: String,
    val fileHash: String,
    val enabled: Boolean,
    val importedAtEpochMillis: Long,
)
