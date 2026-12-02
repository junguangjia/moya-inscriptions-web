package com.artvenn.app.shell

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** [ShellState] to and from the string kept in the saved instance state. */
object ShellStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(state: ShellState): String = json.encodeToString(ShellState.serializer(), state)

    /** An absent or unreadable value (for example from an older build) is a fresh shell. */
    fun decode(value: String?): ShellState {
        if (value.isNullOrEmpty()) return ShellState()
        return try {
            json.decodeFromString(ShellState.serializer(), value)
        } catch (_: SerializationException) {
            ShellState()
        } catch (_: IllegalArgumentException) {
            ShellState()
        }
    }
}

/**
 * Owns the [ShellState]. Every change is written to the [SavedStateHandle] as one short
 * string, so rotation keeps the ViewModel and process death restores destination, tabs and
 * open layers with their identities.
 */
class ShellViewModel(private val handle: SavedStateHandle) : ViewModel() {
    private val mutableState = MutableStateFlow(ShellStateCodec.decode(handle.get<String>(KEY)))
    val state: StateFlow<ShellState> = mutableState.asStateFlow()

    fun dispatch(action: ShellAction) {
        val current = mutableState.value
        val next = ShellReducer.reduce(current, action)
        if (next == current) return
        mutableState.value = next
        handle[KEY] = ShellStateCodec.encode(next)
    }

    companion object {
        const val KEY: String = "artvenn.shell"
    }
}
