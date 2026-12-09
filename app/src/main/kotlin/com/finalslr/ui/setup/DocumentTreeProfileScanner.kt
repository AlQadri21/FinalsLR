package com.finals.lr.ui.setup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.finals.lr.domain.model.ProfileId

data class DiscoveredProfileFolder(
    val profileId: ProfileId,
    val displayName: String,
    val xmlUri: Uri,
)

data class FolderImportSummary(
    val importedCount: Int,
    val failedFolders: List<String>,
    val removedCount: Int = 0,
)

object ProfileIdSanitizer {
    fun fromFolderName(folderName: String, usedIds: MutableSet<String> = mutableSetOf()): ProfileId {
        val cleaned = folderName.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.', '_')
            .take(64)
            .ifEmpty { "profile" }
        val base = if (cleaned.first().isLetterOrDigit()) cleaned else "p-$cleaned".take(64)
        var candidate = base
        var suffix = 2
        while (candidate in usedIds) {
            val suffixText = "-$suffix"
            candidate = base.take(64 - suffixText.length) + suffixText
            suffix++
        }
        usedIds += candidate
        return ProfileId(candidate)
    }
}

internal class DocumentTreeProfileScanner(
    private val contentResolver: ContentResolver,
) {
    fun scan(treeUri: Uri): List<DiscoveredProfileFolder> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val usedIds = mutableSetOf<String>()
        val visitedDocIds = mutableSetOf<String>()
        val discovered = mutableListOf<DiscoveredProfileFolder>()
        val rootName = rootDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "profile-001" }
        scanDirectory(
            treeUri = treeUri,
            docId = rootDocId,
            folderDisplayName = rootName,
            depth = 0,
            usedIds = usedIds,
            visitedDocIds = visitedDocIds,
            discovered = discovered,
        )
        return discovered
    }

    private fun scanDirectory(
        treeUri: Uri,
        docId: String,
        folderDisplayName: String,
        depth: Int,
        usedIds: MutableSet<String>,
        visitedDocIds: MutableSet<String>,
        discovered: MutableList<DiscoveredProfileFolder>,
    ) {
        if (!visitedDocIds.add(docId)) return
        val children = listChildren(treeUri, docId)
        val xmlChild = children.firstOrNull {
            !it.isDirectory && it.displayName == SetupViewModel.EXPECTED_PROFILE_FILENAME
        }
        if (xmlChild != null) {
            discovered += DiscoveredProfileFolder(
                profileId = ProfileIdSanitizer.fromFolderName(folderDisplayName, usedIds),
                displayName = folderDisplayName,
                xmlUri = xmlChild.uri,
            )
            return
        }
        if (depth >= MAX_SCAN_DEPTH) return
        children
            .filter { it.isDirectory }
            .sortedBy { it.displayName.lowercase() }
            .forEach { subfolder ->
                scanDirectory(
                    treeUri = treeUri,
                    docId = subfolder.documentId,
                    folderDisplayName = subfolder.displayName,
                    depth = depth + 1,
                    usedIds = usedIds,
                    visitedDocIds = visitedDocIds,
                    discovered = discovered,
                )
            }
    }

    private fun listChildren(treeUri: Uri, parentDocumentId: String): List<ChildEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val entries = mutableListOf<ChildEntry>()
        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val docId = if (idIndex >= 0) cursor.getString(idIndex) else continue
                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else continue
                val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex) else ""
                entries += ChildEntry(
                    documentId = docId,
                    displayName = name,
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                )
            }
        }
        return entries
    }

    private data class ChildEntry(
        val documentId: String,
        val displayName: String,
        val isDirectory: Boolean,
        val uri: Uri,
    )

    private companion object {
        const val MAX_SCAN_DEPTH = 3
    }
}
