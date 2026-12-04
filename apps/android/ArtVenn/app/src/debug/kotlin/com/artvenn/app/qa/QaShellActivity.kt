package com.artvenn.app.qa

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.ArtVennApplication
import com.artvenn.app.PreferenceTheme
import com.artvenn.app.appearance
import com.artvenn.app.catalog.LocalListSources
import com.artvenn.app.data.LocalSignInSources
import com.artvenn.app.detail.LocalDetailSources
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.search.LocalSearchSources
import com.artvenn.app.search.SEARCH_MODEL_KEY
import com.artvenn.app.search.SearchViewModel
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellRoute
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.designsystem.ArtVennWindowAppearance
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.HomeFeed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The QA harness (M32, A1 ruling 3; debug build only): the product shell and screens fed by the
 * in-process QA data of one Catalog scenario and one Search scenario, chosen in
 * [QaLauncherActivity]. 碑刻, 书帖 (with the synthetic 墨迹 and 拓本 classification), Detail and
 * Search read [QaSources]; images come from the debug assets through the product image pipeline
 * ([QaMedia]). 发现 and the Settings reads have no QA source here and send nothing. A fresh harness
 * opens 首页 on 碑刻 and applies the Search scenario: Search open or closed, with its keyword typed
 * (and submitted for `search-empty`). The theme and feed layout follow the device preferences.
 */
class QaShellActivity : ComponentActivity() {
    // A2b slice 4: a sign-in entry ([QaSignInEntry]) opens the sign-in layer on the Development
    // runtime; its entry points in the product arrive in slice 5.
    private lateinit var shell: ShellViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        shell = ViewModelProvider(this, ShellFactory)[ShellViewModel::class.java]
        val catalog = QaCatalogScenario.of(intent.getStringExtra(EXTRA_CATALOG))
        val searchScenario = QaSearchScenarioName.of(intent.getStringExtra(EXTRA_SEARCH))
        val signIn = QaSignInEntry.of(intent.getStringExtra(EXTRA_SIGN_IN))
        val graph = (application as ArtVennApplication).graph
        val store = graph.preferenceStore
        val first = store.latest ?: DevicePreferences()
        ArtVennWindowAppearance.apply(window, first.theme.appearance)
        val fresh = savedInstanceState == null
        lifecycleScope.launch {
            val fixtures = QaFixtureStore.load(this@QaShellActivity)
            val sources = QaSources(
                fixtures = fixtures,
                scenario = catalog,
                layout = { store.latest?.effectiveFeedLayout },
                layoutFlow = { store.preferences.map { it.effectiveFeedLayout }.distinctUntilChanged() },
            )
            if (fresh) start(sources, fixtures.search(searchScenario), signIn)
            val images = QaMedia.shared(applicationContext)
            setContent {
                PreferenceTheme(store.preferences, first) {
                    CompositionLocalProvider(
                        LocalImagePipeline provides images,
                        LocalListSources provides lazyOf(sources.list),
                        LocalDetailSources provides lazyOf(sources.detail),
                        LocalSearchSources provides lazyOf(sources.search),
                        // The sign-in layer talks to the Development runtime (A2b slice 4 QA entry).
                        LocalSignInSources provides graph.signInSourcesHandle,
                    ) {
                        ShellRoute(shell)
                    }
                }
            }
        }
    }

    /**
     * 首页 on 碑刻, then the Search scenario, before the first frame. A sign-in entry opens the
     * sign-in layer instead of Search: over 首页, or in add mode over 设置 (its only opener).
     */
    private fun start(sources: QaSources, search: QaSearchScenario, signIn: QaSignInEntry?) {
        shell.dispatch(ShellAction.SelectHomeFeed(HomeFeed.INSCRIPTIONS))
        // The Search model in the shell's store, where the Search layer finds it.
        val factory = viewModelFactory { initializer { SearchViewModel(sources.search) } }
        val model = ViewModelProvider(this, factory)[SEARCH_MODEL_KEY, SearchViewModel::class.java]
        model.edit(search.initialKeyword)
        if (search.showEmptyState) model.submit()
        when (signIn) {
            null -> if (search.initialOpen) shell.dispatch(ShellAction.OpenSearch)
            QaSignInEntry.SIGN_IN -> shell.dispatch(ShellAction.OpenSignIn())
            QaSignInEntry.ADD_ACCOUNT -> {
                shell.dispatch(ShellAction.OpenSettings)
                shell.dispatch(ShellAction.OpenSignIn(addAccount = true))
            }
        }
    }

    companion object {
        const val EXTRA_CATALOG = "com.artvenn.app.qa.CATALOG_SCENARIO"
        const val EXTRA_SEARCH = "com.artvenn.app.qa.SEARCH_SCENARIO"
        const val EXTRA_SIGN_IN = "com.artvenn.app.qa.SIGN_IN"

        fun intent(
            context: Context,
            catalog: QaCatalogScenario,
            search: QaSearchScenarioName,
            signIn: QaSignInEntry? = null,
        ): Intent =
            Intent(context, QaShellActivity::class.java)
                .putExtra(EXTRA_CATALOG, catalog.wireName)
                .putExtra(EXTRA_SEARCH, search.wireName)
                .apply { if (signIn != null) putExtra(EXTRA_SIGN_IN, signIn.wireName) }

        private val ShellFactory = viewModelFactory {
            initializer { ShellViewModel(createSavedStateHandle()) }
        }
    }
}

/** The QA entries of the sign-in layer (A2b slice 4; debug build only). */
enum class QaSignInEntry(val wireName: String, @androidx.annotation.StringRes val label: Int) {
    SIGN_IN("sign-in", com.artvenn.app.R.string.qa_sign_in),
    ADD_ACCOUNT("add-account", com.artvenn.app.R.string.qa_add_account),
    ;

    companion object {
        fun of(value: String?): QaSignInEntry? = entries.firstOrNull { it.wireName == value }
    }
}
