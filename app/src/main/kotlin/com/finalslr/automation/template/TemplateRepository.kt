package com.finals.lr.automation.template

import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class TemplateRepository(
    private val rootDirectory: File,
) {
    fun store(
        id: String,
        displayProfile: String,
        imageBytes: ByteArray,
    ): Template {
        require(ID_PATTERN.matches(id)) { "Invalid template id" }
        require(DISPLAY_PROFILE_PATTERN.matches(displayProfile)) { "Invalid display profile" }
        require(imageBytes.isNotEmpty() && imageBytes.size <= MAX_TEMPLATE_BYTES) {
            "Template image size is invalid"
        }
        val profileDirectory = File(rootDirectory, displayProfile)
        require(profileDirectory.isDirectory || profileDirectory.mkdirs()) {
            "Could not create template profile directory"
        }
        val directory = profileDirectory.canonicalFile
        require(directory.parentFile == rootDirectory.canonicalFile) {
            "Template path escaped repository"
        }
        val destination = File(directory, "$id.png")
        val temporary = File(directory, ".$id-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(imageBytes)
                stream.fd.sync()
            }
            check(temporary.renameTo(destination)) { "Could not atomically save template" }
        } finally {
            temporary.delete()
        }
        return Template(id, displayProfile, destination.canonicalPath)
    }

    fun find(id: String, displayProfile: String): Template? {
        require(ID_PATTERN.matches(id)) { "Invalid template id" }
        require(DISPLAY_PROFILE_PATTERN.matches(displayProfile)) { "Invalid display profile" }
        val expectedDirectory = File(rootDirectory, displayProfile).canonicalFile
        require(expectedDirectory.parentFile == rootDirectory.canonicalFile) {
            "Template path escaped repository"
        }
        val image = File(expectedDirectory, "$id.png").canonicalFile
        require(image.parentFile == expectedDirectory) { "Template path escaped profile directory" }
        return if (image.isFile && image.length() in 1L..MAX_TEMPLATE_BYTES.toLong()) {
            Template(id, displayProfile, image.path)
        } else {
            null
        }
    }

    fun list(displayProfile: String): List<Template> {
        require(DISPLAY_PROFILE_PATTERN.matches(displayProfile)) { "Invalid display profile" }
        val directory = File(rootDirectory, displayProfile).canonicalFile
        if (directory.parentFile != rootDirectory.canonicalFile || !directory.isDirectory) {
            return emptyList()
        }
        return directory.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".png") && !it.name.startsWith(".") }
            ?.mapNotNull { file ->
                val id = file.name.removeSuffix(".png")
                if (ID_PATTERN.matches(id) && file.length() in 1L..MAX_TEMPLATE_BYTES.toLong()) {
                    Template(id, displayProfile, file.path)
                } else {
                    null
                }
            }
            ?.sortedBy { it.id }
            ?.toList()
            ?: emptyList()
    }

    private companion object {
        const val MAX_TEMPLATE_BYTES = 4 * 1024 * 1024
        val ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
        val DISPLAY_PROFILE_PATTERN = Regex("[0-9]{2,5}x[0-9]{2,5}")
    }
}
