package com.artvenn.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.RankingVersion
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverQueueApi
import com.artvenn.reading.DiscoverQueueSession
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SYNTHETIC_RECORD = """{"queue":"queue-1","token":"synthetic_resume","owner":null,"after":3,"passed":[5]}"""

/** The Discover queue record in the app's DataStore file, and its storage-unavailable path. */
class DataStoreDiscoverProgressStoreTest {
    private val directory: File = Files.createTempDirectory("artvenn-progress").toFile()

    @After
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun TestScope.dataStore() = PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { File(directory, "device.preferences_pb") },
    )

    @Test
    fun storesOneStringUnderTheWebKeyBesideThePreferences() = runTest {
        val data = dataStore()
        val io = StandardTestDispatcher(testScheduler)
        val store = DataStoreDiscoverProgressStore(data, io)
        val preferences = DevicePreferenceStore(data, io)
        assertNull(store.read())
        store.write(SYNTHETIC_RECORD)
        assertEquals(SYNTHETIC_RECORD, store.read())
        assertEquals(SYNTHETIC_RECORD, data.data.first()[stringPreferencesKey("artvenn.discover.queue.v1")])
        // The preferences do not see the record.
        assertEquals(DevicePreferences(), preferences.preferences.first())
        store.write(null)
        assertNull(store.read())
    }

    @Test
    fun aFailingStorageIsReportedAndTheSessionKeepsTheRecordInMemory() = runTest {
        val store = DataStoreDiscoverProgressStore(BrokenDataStore, StandardTestDispatcher(testScheduler))
        var readFailed = false
        try {
            store.read()
        } catch (_: IOException) {
            readFailed = true
        }
        assertTrue(readFailed)

        val page = DiscoverQueuePage(emptyList(), emptyList(), false, "queue-1", RankingVersion.OPEN, "synthetic_resume")
        val session = DiscoverQueueSession(store, DiscoverQueueApi { page })
        assertNull(session.storedProgress())
        assertFalse(session.storageAvailable)
        // The feed still pages from memory.
        session.load(cursor = null, start = null, reset = false, preferences = DiscoverPreferences.DEFAULT)
        assertEquals("queue-1", session.storedProgress()?.queue)
    }

    private object BrokenDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("storage unavailable") }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("storage unavailable")
    }
}
