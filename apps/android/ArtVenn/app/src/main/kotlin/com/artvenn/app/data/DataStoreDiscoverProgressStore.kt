package com.artvenn.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.artvenn.reading.DiscoverProgressStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The Discover queue record (M13, M14) as one string in the app's DataStore Preferences file,
 * under the Web's key. It lives only on the device (no backup). Any failure propagates, which
 * the queue session reads as "storage unavailable" and answers by keeping the record in memory.
 * The record's text holds the resume token: it is never logged or put in an exception message.
 */
class DataStoreDiscoverProgressStore(
    private val dataStore: DataStore<Preferences>,
    private val io: CoroutineDispatcher,
) : DiscoverProgressStore {
    override suspend fun read(): String? = withContext(io) { dataStore.data.first()[KEY] }

    override suspend fun write(value: String?) {
        withContext(io) {
            dataStore.edit { stored -> if (value == null) stored.remove(KEY) else stored[KEY] = value }
        }
    }

    companion object {
        /** The Web's storage key (apps/web/features/authors/discover-queue-state.ts). */
        const val STORAGE_KEY: String = "artvenn.discover.queue.v1"

        private val KEY = stringPreferencesKey(STORAGE_KEY)
    }
}
