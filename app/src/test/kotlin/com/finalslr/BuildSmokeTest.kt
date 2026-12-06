package com.finals.lr

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildSmokeTest {
    @Test
    fun applicationIdMatchesPackageContract() {
        assertEquals("com.finals.lr", BuildIdentity.applicationId)
    }
}
