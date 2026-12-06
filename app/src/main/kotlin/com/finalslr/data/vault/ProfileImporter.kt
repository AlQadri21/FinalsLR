package com.finals.lr.data.vault

import com.finals.lr.domain.model.ProfileId
import java.io.File
import java.io.InputStream

class ProfileImporter(
    private val vault: ProfileVault,
) {
    fun import(profileId: ProfileId, displayName: String, sourceFile: File): ProfileManifest =
        vault.importProfile(profileId, displayName, sourceFile)

    fun importDocument(
        profileId: ProfileId,
        displayName: String,
        documentName: String,
        input: InputStream,
    ): ProfileManifest = vault.importProfile(profileId, displayName, documentName, input)
}
