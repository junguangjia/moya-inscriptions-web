package com.artvenn.app.shell

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.data.ResetLanding
import com.artvenn.app.data.SessionReset
import com.artvenn.app.detail.DetailOpenTrace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** [ShellState] to and from the string kept in the saved instance state. */
object ShellStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(state: ShellState): String = json.encodeToString(ShellState.serializer(), state.withoutArticleCreateIntent())

    /** An absent or unreadable value (for example from an older build) is a fresh shell. */
    fun decode(value: String?): ShellState {
        if (value.isNullOrEmpty()) return ShellState()
        return try {
            json.decodeFromString(ShellState.serializer(), value).withoutArticleCreateIntent()
        } catch (_: SerializationException) {
            ShellState()
        } catch (_: IllegalArgumentException) {
            ShellState()
        }
    }

    private fun ShellState.withoutArticleCreateIntent(): ShellState {
        // A public edition or viewer may be above the editor. Never replay a create on Back.
        if (layers.none { it is ShellLayer.ArticleAuthoring && it.entry == ArticleEditorEntry.NEW }) return this
        return copy(layers = layers.map {
            if (it is ShellLayer.ArticleAuthoring && it.entry == ArticleEditorEntry.NEW)
                it.copy(entry = ArticleEditorEntry.DRAFTS) else it
        })
    }
}

/**
 * Owns the [ShellState]. Every change is written to the [SavedStateHandle] as one short
 * string, so rotation keeps the ViewModel and process death restores destination, tabs and
 * open layers with their identities. A saved string is decoded on [decode] (never on the main
 * thread); until it is restored the state is the fresh shell, actions wait in order, and
 * [awaitRestored] lets the first-frame work hold the splash for it.
 */
class ShellViewModel(
    private val handle: SavedStateHandle,
    decode: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ShellState())
    val state: StateFlow<ShellState> = mutableState.asStateFlow()

    private val restored = CompletableDeferred<Unit>()
    private val pending = mutableListOf<ShellAction>()

    /** True once the saved shell (if any) is applied. */
    val isRestored: Boolean get() = restored.isCompleted

    init {
        val saved = handle.get<String>(KEY)
        if (saved.isNullOrEmpty()) {
            restored.complete(Unit)
        } else {
            viewModelScope.launch {
                mutableState.value = withContext(decode) { ShellStateCodec.decode(saved) }
                restored.complete(Unit)
                pending.toList().also { pending.clear() }.forEach(::dispatch)
            }
        }
    }

    suspend fun awaitRestored() {
        restored.await()
    }

    /** The generation of the last session reset applied (in memory: process death starts afresh). */
    private var appliedReset = 0

    /** Applies a session reset (ruling 4) once per generation, also after the activity is recreated. */
    fun applyReset(reset: SessionReset) {
        if (reset.generation <= appliedReset) return
        appliedReset = reset.generation
        dispatch(ShellAction.ResetSession(addAccount = reset.landing == ResetLanding.ACCOUNTS))
    }

    fun dispatch(action: ShellAction) {
        if (!restored.isCompleted) {
            pending += action
            return
        }
        val current = mutableState.value
        val next = ShellReducer.reduce(current, action)
        if (next == current) return
        // P3: the DetailOpen trace runs from the opening action to the Detail's first frame.
        val opened = next.topLayer
        if ((opened is ShellLayer.Detail || opened is ShellLayer.WorkDetail) && opened != current.topLayer) {
            DetailOpenTrace.begin(opened.identity)
        }
        mutableState.value = next
        handle[KEY] = ShellStateCodec.encode(next)
    }

    companion object {
        const val KEY: String = "artvenn.shell"
    }
}
