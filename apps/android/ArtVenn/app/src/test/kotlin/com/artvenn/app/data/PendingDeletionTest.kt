package com.artvenn.app.data

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingDeletionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun confirmedDeletionRunsEveryStepAndRetriesOnlyUnfinishedAccounts() = runTest {
        val id = "user-" + "a".repeat(32)
        val marker = File(folder.root, id)
        var attempts = 0
        var laterSteps = 0
        val cleanup = PendingDeletion(folder.root, listOf(
            { if (attempts++ == 0) throw java.io.IOException() else true },
            { laterSteps++; true },
        ))
        assertFalse(cleanup.finish(id))
        assertTrue(marker.isFile)
        assertEquals(1, laterSteps)
        cleanup.resume()
        assertFalse(marker.exists())
        cleanup.resume()
        assertEquals(2, laterSteps)
        assertFalse(cleanup.finish("../invalid"))
        assertEquals(2, attempts)
    }
}
