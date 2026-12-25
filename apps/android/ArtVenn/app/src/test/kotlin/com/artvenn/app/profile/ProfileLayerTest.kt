package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.shell.Destination
import com.artvenn.model.ContentTarget
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.ProfileListFailure
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ReadingFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityChecks
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The profile layer through the shell on fake reads (N02 to N04, N15): its reads, the people list
 * that Back closes first and whose row opens another profile over this one, and a card that opens
 * its Detail over the profile with Back returning to it; plus the people list's own states against
 * apps/web/features/authors/people-list.test.tsx ("clears loaded identities when a fresh read
 * denies privacy", "consumes the list history entry before navigating to a selected profile").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileLayerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var shell by mutableStateOf(ShellState())

    private val identity = MutableStateFlow(IdentityChecks.initial(null, null))

    private fun shellWith(
        sources: FakeProfileSources,
        initial: ShellState,
        session: Boolean = false,
        user: UserPageSources? = null,
    ) {
        shell = initial
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalProfileSources provides lazyOf(sources),
                    LocalUserPageSources provides user?.let { lazyOf(it) },
                    LocalSessionIdentity provides identity.takeIf { session },
                ) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    // A2b B01: a guest on another author's profile sees 登录后关注, which opens the sign-in layer;
    // a signed-in reader does not (the follow button arrives with the social state).
    @Test
    fun aGuestSignsInToFollowAndASignedInReaderSeesNoSignInEntry() {
        shellWith(sources(), ShellState(layers = listOf(ShellLayer.Profile(OWNER))), session = true)
        rule.onNodeWithText("登录后关注").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.Profile(OWNER), ShellLayer.SignIn()), shell.layers)
        shell = ShellReducer.reduce(shell, ShellAction.CloseLayer(ShellLayer.SignIn().identity))
        identity.value = IdentityChecks.initial(FRIEND, AccountProfile(FRIEND, "synthetic-friend", "友人"))
        rule.waitForIdle()
        rule.onNodeWithText("作者").assertIsDisplayed()
        rule.onAllNodesWithText("登录后关注").assertCountEquals(0)
    }

    private fun sources() = FakeProfileSources().apply {
        authors += Scripted.Value(authorProfile())
        works += Scripted.Value(gridFixture(listOf(profileWork(1))))
        followers += Scripted.Value(peoplePage(listOf(person(7)), total = 2))
    }

    @Test
    fun theProfileReadsItsAuthorAndWorksAndACardOpensItsDetailOverIt() {
        val sources = sources()
        shellWith(sources, ShellState(layers = listOf(ShellLayer.Profile(OWNER))))
        rule.onNodeWithText("作者").assertIsDisplayed()
        rule.onNodeWithTag(PROFILE_LAYER_TAG).assertExists()
        assertTrue("author:$OWNER" in sources.requests)
        assertTrue("works:1" in sources.requests)
        rule.onNodeWithContentDescription("打开作品1").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.Profile(OWNER), ShellLayer.WorkDetail(profileWork(1).id)), shell.layers)
        shell = ShellReducer.reduce(shell, ShellAction.Back)
        rule.waitForIdle()
        rule.onNodeWithText("作者").assertIsDisplayed()
    }

    @Test
    fun aCountOpensThePeopleListWhichBackClosesFirstAndARowOpensThatProfile() {
        val sources = sources()
        shellWith(sources, ShellState(layers = listOf(ShellLayer.Profile(OWNER))))
        rule.onNodeWithText("粉丝 2").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.Profile(OWNER, ProfilePeople.FOLLOWERS)), shell.layers)
        rule.onNodeWithTag(PEOPLE_LIST_TAG).assertIsDisplayed()
        rule.onNodeWithText("已显示 1 / 2 位").assertIsDisplayed()
        rule.onNodeWithText("@synthetic-7").assertIsDisplayed()
        // No follow control in rows (A2b).
        assertEquals(0, rule.onAllNodesWithText("关注", substring = false).fetchSemanticsNodes().size)
        // Back closes the list, not the profile.
        shell = ShellReducer.reduce(shell, ShellAction.Back)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(OWNER)), shell.layers)
        rule.onNodeWithText("粉丝 2").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("读者7").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.Profile(OWNER), ShellLayer.Profile(person(7).id)), shell.layers)
        // Back returns to the first profile without its list.
        shell = ShellReducer.reduce(shell, ShellAction.Back)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(OWNER)), shell.layers)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun theOwnerOverlaySharesTheFourTabsAndTheDestinationReturnsDirectlyFromPeople() {
        val profile = authorProfile()
        val owner = profile.copy(isOwner = true, privacy = profile.privacy.copy(followers = ListPrivacy.PRIVATE))
        val reader = IdentityState(OWNER, AccountProfile(OWNER, "synthetic-owner", "作者"), IdentityStatus.CONFIRMED, 3, 5)
        identity.value = reader
        val visitor = sources()
        var reads = 0
        val user = object : UserPageSources {
            override val identity = this@ProfileLayerTest.identity
            override val cards = ContentCardReader { workCardOf(8) }
            override suspend fun favorites() = emptyList<ContentTarget>()
            override suspend fun history() = listOf(workCardOf(8).target)
            override val currentFeedLayout = FeedLayout.SINGLE
            override val feedLayout = MutableStateFlow(FeedLayout.SINGLE)
            override suspend fun author(authorId: String) = owner
            override suspend fun works(authorId: String, page: Long) =
                gridFixture(listOf(profileWork(9, available = false))).also { reads++ }
        }
        shellWith(visitor, ShellState(destination = Destination.USER), session = true, user = user)
        rule.onNodeWithContentDescription("打开作品9").assertExists()
        rule.onNodeWithText("粉丝 2").performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.Profile(OWNER, ProfilePeople.FOLLOWERS, peopleOnly = true), shell.topLayer)
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
        assertTrue(shell.layers.isEmpty())
        assertEquals(Destination.USER, shell.destination)
        shell = ShellReducer.reduce(shell, ShellAction.OpenProfile(OWNER))
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开作品9").assertExists()
        rule.onNodeWithText("历史").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开临《兰亭序》8").assertExists()
        assertEquals(1, reads)
        assertTrue(visitor.requests.none { it == "works:1" || it == "author:$OWNER" })
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开作品9").assertExists()
        assertEquals(1, reads)
    }

    @Test
    fun thePeopleListShowsItsEmptyLoadingAndPrivateStates() {
        var state by mutableStateOf(ProfileListState<com.artvenn.model.AuthorPerson>(ProfilePageSizes.PEOPLE, loading = true))
        var retries = 0
        var backs = 0
        val opened = mutableListOf<String>()
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                PeopleListScreen(
                    kind = ProfilePeople.FOLLOWING,
                    state = state,
                    onBack = { backs += 1 },
                    onLoadMore = {},
                    onRetry = { retries += 1 },
                    onOpenProfile = { opened += it },
                )
            }
        }
        rule.onNodeWithText("关注").assertIsDisplayed()
        rule.onNodeWithContentDescription("关注列表").assertExists()
        rule.onNodeWithText("读取中…").assertExists()
        state = ProfileListState(ProfilePageSizes.PEOPLE, page = 1, total = 0)
        rule.waitForIdle()
        rule.onNodeWithText("暂无关注").assertExists()
        rule.onNodeWithText("已显示 0 / 0 位").assertExists()
        state = ProfileListState(ProfilePageSizes.PEOPLE, items = listOf(person(1)), page = 1, total = 40)
        rule.waitForIdle()
        rule.onNodeWithText("加载更多").assertExists()
        rule.onNodeWithText("读者1").performClick()
        assertEquals(listOf(person(1).id), opened)
        state = ProfileListState(ProfilePageSizes.PEOPLE, page = 1, failure = ProfileListFailure(ReadingFailure.NOT_FOUND, 404))
        rule.waitForIdle()
        rule.onNodeWithText("内容不可用或此列表未公开").assertExists()
        assertEquals(0, rule.onAllNodesWithText("读者1").fetchSemanticsNodes().size)
        rule.onNodeWithText("重试").performClick()
        rule.onNodeWithContentDescription("返回").performClick()
        assertEquals(1, retries)
        assertEquals(1, backs)
    }
}
