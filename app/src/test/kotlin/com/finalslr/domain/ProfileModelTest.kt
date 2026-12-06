package com.finals.lr.domain

import com.finals.lr.domain.model.Profile
import com.finals.lr.domain.model.ProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ProfileModelTest {
    @Test
    fun profileIdTrimsAndAcceptsStableIdentifier() {
        assertEquals(ProfileId("brown-1"), ProfileId(" brown-1 "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun profileIdRejectsBlankValue() {
        ProfileId("  ")
    }

    @Test
    fun profileEqualityUsesItsStableProfileIdAndValues() {
        val first = Profile(ProfileId("brown-1"), "Brown 1", "a".repeat(64), true)
        val same = Profile(ProfileId("brown-1"), "Brown 1", "a".repeat(64), true)
        val different = Profile(ProfileId("brown-2"), "Brown 1", "a".repeat(64), true)

        assertEquals(first, same)
        assertNotEquals(first, different)
    }

    @Test(expected = IllegalArgumentException::class)
    fun profileRejectsMalformedSha256Hash() {
        Profile(ProfileId("brown-1"), "Brown 1", "not-a-hash", true)
    }
}
