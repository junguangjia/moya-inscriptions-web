package com.artvenn.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DevicePreferencesCodec
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.ThemePreference
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The preference store drives the codec over DataStore's string map, under the Web's keys. */
class DevicePreferenceStoreTest {
    private val directory: File = Files.createTempDirectory("artvenn-preferences").toFile()

    @After
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun TestScope.store() = PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { File(directory, "device.preferences_pb") },
    ).let { it to DevicePreferenceStore(it, StandardTestDispatcher(testScheduler)) }

    @Test
    fun readsTheDefaultsFromAnEmptyFile() = runTest {
        val (_, store) = store()
        assertNull(store.latest)
        assertEquals(DevicePreferences(), store.preferences.first())
        assertEquals(DevicePreferences(), store.latest)
    }

    @Test
    fun writesUnderTheWebKeysAndReadsBack() = runTest {
        val (data, store) = store()
        val discover = DiscoverPreferences(enabled = false, interests = InterestChoices(script = listOf("楷书")))
        store.setTheme(ThemePreference.DARK)
        store.setFeedLayout(FeedLayout.DOUBLE)
        store.setDiscover(discover)
        assertEquals(DevicePreferences(ThemePreference.DARK, FeedLayout.DOUBLE, discover), store.preferences.first())
        val raw = data.data.first()
        assertEquals("dark", raw[stringPreferencesKey(DevicePreferencesCodec.THEME_KEY)])
        assertEquals("double", raw[stringPreferencesKey(DevicePreferencesCodec.FEED_LAYOUT_KEY)])
    }

    @Test
    fun toleratesStoredGarbage() = runTest {
        val (data, store) = store()
        data.edit {
            it[stringPreferencesKey(DevicePreferencesCodec.THEME_KEY)] = "sepia"
            it[stringPreferencesKey(DevicePreferencesCodec.FEED_LAYOUT_KEY)] = "triple"
            it[stringPreferencesKey(DevicePreferencesCodec.DISCOVER_KEY)] = "{not json"
        }
        assertEquals(DevicePreferences(), store.preferences.first())
    }

    @Test
    fun aWriteThatStorageRefusesStillAppliesForTheProcess() = runTest {
        val refusing = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flowOf(emptyPreferences())

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                throw IOException("synthetic refusal")
        }
        val store = DevicePreferenceStore(refusing, StandardTestDispatcher(testScheduler))
        assertEquals(DevicePreferences(), store.preferences.first())
        assertFalse(store.setTheme(ThemePreference.DARK))
        assertFalse(store.setFeedLayout(FeedLayout.DOUBLE))
        assertEquals(DevicePreferences(ThemePreference.DARK, FeedLayout.DOUBLE), store.preferences.first())
    }
}
