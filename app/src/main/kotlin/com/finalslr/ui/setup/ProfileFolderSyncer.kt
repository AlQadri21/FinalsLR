package com.finals.lr.ui.setup

import com.finals.lr.data.db.ProfileEntity

internal class ProfileFolderSyncer(
    private val listExistingIds: suspend () -> List<String>,
    private val importOne: suspend (DiscoveredProfileFolder) -> ProfileEntity,
    private val upsertProfile: suspend (ProfileEntity) -> Unit,
    private val deleteProfile: suspend (String) -> Unit,
    private val resetQueueSelection: suspend () -> Unit,
    private val clearLastSwitchedProfile: () -> Unit = {},
) {
    suspend fun sync(
        folders: List<DiscoveredProfileFolder>,
        replaceExisting: Boolean = true,
    ): FolderImportSummary {
        val importedIds = LinkedHashSet<String>()
        val failed = mutableListOf<String>()

        folders.forEach { folder ->
            val outcome = runCatching {
                val entity = importOne(folder)
                upsertProfile(entity)
                entity.profileId
            }
            outcome.onSuccess { id ->
                importedIds += id
            }.onFailure {
                failed += folder.displayName
            }
        }

        var removedCount = 0
        if (replaceExisting && importedIds.isNotEmpty()) {
            val existingIds = listExistingIds()
            existingIds.forEach { existingId ->
                if (existingId !in importedIds) {
                    deleteProfile(existingId)
                    removedCount++
                }
            }
        }

        if (importedIds.isNotEmpty()) {
            resetQueueSelection()
            clearLastSwitchedProfile()
        }

        return FolderImportSummary(
            importedCount = importedIds.size,
            failedFolders = failed,
            removedCount = removedCount,
        )
    }
}
