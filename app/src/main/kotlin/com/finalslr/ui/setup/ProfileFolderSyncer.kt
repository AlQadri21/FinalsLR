package com.finals.lr.ui.setup

import com.finals.lr.data.db.ProfileEntity
import kotlinx.coroutines.CancellationException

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
            try {
                val entity = importOne(folder)
                upsertProfile(entity)
                importedIds += entity.profileId
            } catch (cancelled: CancellationException) {
                // Pembatalan bukan kegagalan impor satu folder: teruskan,
                // jangan lanjut menghapus profil apa pun.
                throw cancelled
            } catch (_: Exception) {
                failed += folder.displayName
            }
        }

        var removedCount = 0
        // Impor sebagian gagal: daftar hasil tidak lengkap, jadi profil
        // lama yang tidak ada di hasil TIDAK boleh dianggap stale.
        if (replaceExisting && importedIds.isNotEmpty() && failed.isEmpty()) {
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
