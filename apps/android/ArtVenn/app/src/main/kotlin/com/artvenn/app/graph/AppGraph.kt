package com.artvenn.app.graph

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.artvenn.app.data.DevicePreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The app's dependencies, each created on first use (P5): nothing here runs at process
 * start. Later slices add, each `by lazy`: the one OkHttp client behind the Public API and
 * image Ktor clients, the repositories and the snapshot and queue progress stores, all
 * scoped to the reader identity (`guest` in A1).
 */
class AppGraph(context: Context) {
    private val appContext: Context = context.applicationContext

    val preferenceStore: DevicePreferenceStore by lazy {
        DevicePreferenceStore(
            dataStore = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                // DataStore resolves the file on its own (IO) scope, never on the main thread.
                produceFile = { appContext.preferencesDataStoreFile(PREFERENCES_FILE) },
            ),
            io = Dispatchers.IO,
        )
    }

    private companion object {
        const val PREFERENCES_FILE = "device_preferences"
    }
}
