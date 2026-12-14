package com.finals.lr.ui

import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.ui.setup.DiscoveredProfileFolder
import com.finals.lr.ui.setup.ProfileFolderSyncer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileFolderSyncTest {
    @Test
    fun replaceExistingRemovesStaleProfilesAndResetsQueueSelection() = runBlocking {
        val vaultIds = linkedMapOf(
            "Old-1" to entity("Old-1", "h1"),
            "Old-2" to entity("Old-2", "h2"),
        )
        var resets = 0
        var clears = 0

        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { folder -> entity(folder.profileId.value, "new-${folder.profileId.value}") },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id -> vaultIds.remove(id) },
            resetQueueSelection = { resets++ },
            clearLastSwitchedProfile = { clears++ },
        )

        val summary = syncer.sync(
            folders = listOf(folder("New-A"), folder("New-B")),
            replaceExisting = true,
        )

        assertEquals(2, summary.importedCount)
        assertEquals(2, summary.removedCount)
        assertTrue(summary.failedFolders.isEmpty())
        assertEquals(setOf("New-A", "New-B"), vaultIds.keys)
        assertEquals(1, resets)
        assertEquals(1, clears)
    }

    @Test
    fun replaceExistingFalseAppendsWithoutRemovingExistingProfiles() = runBlocking {
        val vaultIds = linkedMapOf("Old-1" to entity("Old-1", "h1"))
        var resets = 0

        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { folder -> entity(folder.profileId.value, "new-${folder.profileId.value}") },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id -> vaultIds.remove(id) },
            resetQueueSelection = { resets++ },
        )

        val summary = syncer.sync(
            folders = listOf(folder("New-A")),
            replaceExisting = false,
        )

        assertEquals(1, summary.importedCount)
        assertEquals(0, summary.removedCount)
        assertEquals(setOf("Old-1", "New-A"), vaultIds.keys)
        assertEquals(1, resets)
    }

    @Test
    fun failsClosedWithoutDeletingOldProfilesWhenAllImportsFail() = runBlocking {
        val vaultIds = linkedMapOf("Old-1" to entity("Old-1", "h1"))
        var resets = 0
        var clears = 0

        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { error("unreadable stream") },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id -> vaultIds.remove(id) },
            resetQueueSelection = { resets++ },
            clearLastSwitchedProfile = { clears++ },
        )

        val summary = syncer.sync(
            folders = listOf(folder("Broken-1"), folder("Broken-2")),
            replaceExisting = true,
        )

        assertEquals(0, summary.importedCount)
        assertEquals(0, summary.removedCount)
        assertEquals(listOf("Broken-1", "Broken-2"), summary.failedFolders)
        assertEquals(setOf("Old-1"), vaultIds.keys)
        assertEquals(0, resets)
        assertEquals(0, clears)
    }

    @Test
    fun updatesSharedProfileIdInPlaceWithoutDeletingIt() = runBlocking {
        val deleted = mutableListOf<String>()
        val vaultIds = linkedMapOf(
            "Shared-1" to entity("Shared-1", "old-hash"),
            "Stale-1" to entity("Stale-1", "stale-hash"),
        )

        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { folder -> entity(folder.profileId.value, "updated-hash") },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id ->
                deleted += id
                vaultIds.remove(id)
            },
            resetQueueSelection = {},
        )

        val summary = syncer.sync(
            folders = listOf(folder("Shared-1"), folder("Fresh-2")),
            replaceExisting = true,
        )

        assertEquals(2, summary.importedCount)
        assertEquals(1, summary.removedCount)
        assertEquals(listOf("Stale-1"), deleted)
        assertEquals("updated-hash".padEnd(64, '0'), vaultIds["Shared-1"]?.fileHash)
        assertEquals(setOf("Shared-1", "Fresh-2"), vaultIds.keys)
    }

    @Test
    fun partialImportFailureDoesNotDeleteStaleProfiles() = runBlocking {
        val vaultIds = linkedMapOf(
            "Old-1" to entity("Old-1", "h1"),
            "Old-2" to entity("Old-2", "h2"),
        )
        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { folder ->
                if (folder.displayName == "Broken-1") error("unreadable")
                entity(folder.profileId.value, "new")
            },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id -> vaultIds.remove(id) },
            resetQueueSelection = {},
        )
        val summary = syncer.sync(
            folders = listOf(folder("New-A"), folder("Broken-1")),
            replaceExisting = true,
        )
        assertEquals(1, summary.importedCount)
        assertEquals(listOf("Broken-1"), summary.failedFolders)
        assertEquals(0, summary.removedCount)
        assertEquals(setOf("Old-1", "Old-2", "New-A"), vaultIds.keys)
    }

    @Test
    fun cancellationIsRethrownAndDeletesNothing() = runBlocking {
        val vaultIds = linkedMapOf("Old-1" to entity("Old-1", "h1"))
        val syncer = ProfileFolderSyncer(
            listExistingIds = { vaultIds.keys.toList() },
            importOne = { throw CancellationException("stop") },
            upsertProfile = { entity -> vaultIds[entity.profileId] = entity },
            deleteProfile = { id -> vaultIds.remove(id) },
            resetQueueSelection = {},
        )
        var thrown = false
        try {
            syncer.sync(folders = listOf(folder("New-A")), replaceExisting = true)
        } catch (_: CancellationException) {
            thrown = true
        }
        assertTrue(thrown)
        assertEquals(setOf("Old-1"), vaultIds.keys)
    }

    private fun folder(name: String): DiscoveredProfileFolder {
        val instance = allocateStub(DiscoveredProfileFolder::class.java) as DiscoveredProfileFolder
        setField(instance, "profileId", ProfileId(name))
        setField(instance, "displayName", name)
        return instance
    }

    private fun entity(id: String, hashSuffix: String) = ProfileEntity(
        profileId = id,
        displayName = id,
        fileHash = hashSuffix.padEnd(64, '0').take(64),
        enabled = true,
        importedAtEpochMillis = 1L,
    )

    private companion object {
        fun setField(target: Any, name: String, value: Any) {
            val field = target::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(target, value)
        }

        fun allocateStub(type: Class<*>): Any {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val field = unsafeClass.getDeclaredField("theUnsafe")
            field.isAccessible = true
            val unsafe = field.get(null)
            return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
        }
    }
}
