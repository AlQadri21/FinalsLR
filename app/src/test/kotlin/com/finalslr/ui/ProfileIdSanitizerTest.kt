package com.finals.lr.ui

import com.finals.lr.ui.setup.ProfileIdSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileIdSanitizerTest {
    @Test
    fun preservesValidAccountFolderNamesAndDeduplicatesCollisions() {
        val used = mutableSetOf<String>()
        val longName = "Ability-Ultra-Potential-Hyper-Levelup-Evolve-1"

        assertEquals(longName, ProfileIdSanitizer.fromFolderName(longName, used).value)
        assertEquals("Brown-1", ProfileIdSanitizer.fromFolderName("Brown-1", used).value)
        assertEquals("My-Account", ProfileIdSanitizer.fromFolderName("  My Account! ", used).value)
        assertEquals("My-Account-2", ProfileIdSanitizer.fromFolderName("My Account", used).value)
    }

    @Test
    fun truncatesVeryLongFolderNamesWithin64Characters() {
        val id = ProfileIdSanitizer.fromFolderName("A".repeat(90))
        assertTrue(id.value.length <= 64)
        assertEquals(64, id.value.length)
    }
}
