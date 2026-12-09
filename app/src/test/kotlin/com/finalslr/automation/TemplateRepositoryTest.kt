package com.finals.lr.automation

import com.finals.lr.automation.template.TemplateRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TemplateRepositoryTest {
    @Test
    fun storesFindsAndListsTemplatesPerDisplayProfileInSortedOrder() {
        val dir = Files.createTempDirectory("finalslr-templates").toFile()
        try {
            val repo = TemplateRepository(dir)
            assertTrue(repo.list("1080x2340").isEmpty())

            repo.store("btn-b", "1080x2340", byteArrayOf(1, 2, 3))
            repo.store("btn-a", "1080x2340", byteArrayOf(4, 5, 6))
            repo.store("other-res", "1440x2560", byteArrayOf(7, 8, 9))

            assertNotNull(repo.find("btn-a", "1080x2340"))
            val listed = repo.list("1080x2340")
            assertEquals(listOf("btn-a", "btn-b"), listed.map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }
}
