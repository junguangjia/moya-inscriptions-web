package com.artvenn.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DevicePreferencesCodec
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ThemePreference
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The device preferences (M08 to M10) in one DataStore Preferences file, under the Web's
 * own keys, read and written through [DevicePreferencesCodec]. Reading, parsing and writing
 * all run on [io]; a storage failure reads as the defaults and never throws. A write that device
 * storage refuses still applies for the rest of the process (the Web keeps the session's choice
 * when localStorage throws), until a later write of the same key is stored.
 */
class DevicePreferenceStore(
    private val dataStore: DataStore<Preferences>,
    private val io: CoroutineDispatcher,
) {
    /**
     * The last preferences read in this process, or null before the first read. A recreated
     * activity (rotation, a theme change) uses it to compose its first frame at once.
     */
    @Volatile
    var latest: DevicePreferences? = null
        private set

    /** Entries whose write device storage refused, applied over the stored ones. */
    private val unsaved = MutableStateFlow<Map<String, String>>(emptyMap())

    /** The current preferences, then every change. */
    val preferences: Flow<DevicePreferences> = dataStore.data
        .catch { failure -> if (failure is IOException) emit(emptyPreferences()) else throw failure }
        .map { stored ->
            buildMap {
                for (key in DevicePreferencesCodec.keys) {
                    stored[stringPreferencesKey(key)]?.let { put(key, it) }
                }
            }
        }
        .combine(unsaved) { stored, memory -> stored + memory }
        // Text that is not JSON keeps the last Discover preferences, as on the Web.
        .scan(null as DevicePreferences?) { previous, values ->
            DevicePreferencesCodec.read(values, previous?.discover ?: DiscoverPreferences.DEFAULT)
        }
        .drop(1)
        .map { checkNotNull(it) }
        .distinctUntilChanged()
        .onEach { latest = it }
        .flowOn(io)

    suspend fun setTheme(theme: ThemePreference) = put(DevicePreferencesCodec.writeTheme(theme))

    suspend fun setFeedLayout(layout: FeedLayout) = put(DevicePreferencesCodec.writeFeedLayout(layout))

    suspend fun setDiscover(preferences: DiscoverPreferences) = put(DevicePreferencesCodec.writeDiscover(preferences))

    /** Returns false when device storage is unavailable; the entry then applies in memory. */
    private suspend fun put(entry: Pair<String, String>): Boolean = withContext(io) {
        try {
            dataStore.edit { it[stringPreferencesKey(entry.first)] = entry.second }
            unsaved.update { it - entry.first }
            true
        } catch (_: IOException) {
            unsaved.update { it + entry }
            false
        }
    }
}
