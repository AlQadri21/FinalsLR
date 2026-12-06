package com.finals.lr.platform.root

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RootStatusCheckerTest {
    @Test
    fun authorizedTargetHasMagiskRoot() = runBlocking {
        // Never request root on a device other than the explicitly selected Redmi target.
        assumeTrue(Build.DEVICE.equals("begonia", ignoreCase = true))

        val result = RootStatusChecker(MagiskRootShell()).check()

        assertEquals(RootAccessResult.Granted, result)
    }
}
