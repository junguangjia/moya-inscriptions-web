package com.artvenn.app.profile

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.AuthorPerson
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.social.OwnPeopleList
import com.artvenn.reading.social.PeopleCommand
import com.artvenn.reading.social.PeopleListKind
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The own 关注 and 粉丝 lists (A2b B25), against apps/web/features/authors/people-list.tsx and
 * people-list.test.tsx: the selection tools and their copy, the per-row 取关 / 拉黑, the
 * confirmation dialogs, sequential processing with its progress and outcome list, the stop line
 * when the account changes mid-run, and 返回 held while processing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnPeopleListScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val people = listOf(named(1, "甲"), named(2, "乙"), named(3, "丙"))
    private val commands = CopyOnWriteArrayList<Pair<PeopleListKind, String>>()
    private val failing = HashSet<String>()
    private var gate: CompletableDeferred<Unit>? = null
    private var allowed = true
    private var epoch = 1L
    private val blocked = CopyOnWriteArrayList<String>()
    private var changes = 0
    private var backs = 0

    @After
    fun stop() {
        scope.cancel()
    }

    private fun named(n: Int, name: String) = AuthorPerson(
        id = "user-" + n.toString().padStart(32, '0'),
        handle = "synthetic-$n",
        displayName = name,
        avatar = null,
    )

    private fun list(kind: PeopleListKind, items: List<AuthorPerson> = people): OwnPeopleList {
        val remaining = items.toMutableList()
        return OwnPeopleList(
            scope = scope,
            kind = kind,
            source = ProfilePageSource { page, size ->
                val from = ((page - 1) * size).toInt()
                ProfilePage(remaining.drop(from).take(size), remaining.size.toLong())
            },
            command = PeopleCommand { applied, _, targetId ->
                commands += applied to targetId
                gate?.let {
                    gate = null
                    it.await()
                }
                if (targetId in failing) throw CommandFailure(CommandMessage.NOT_FOUND, 404)
                remaining.removeAll { it.id == targetId }
            },
            allowed = { allowed },
            accountEpoch = { epoch },
            onBlocked = { blocked += it },
            onChanged = { changes++ },
        ).also { it.load() }
    }

    private fun show(kind: ProfilePeople, list: OwnPeopleList) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                OwnPeopleListScreen(kind, list, allowed = allowed, onBack = { backs++ }, onOpenProfile = {})
            }
        }
        rule.waitWithMainLooper(WAIT_MS) { list.state.value.page > 0 }
        rule.waitForIdle()
    }

    @Test
    fun theToolsAndRowsOfTheFollowingListWithTheSelectionCopy() {
        val list = list(PeopleListKind.FOLLOWING)
        show(ProfilePeople.FOLLOWING, list)
        rule.onNodeWithText("全选").assertIsEnabled()
        rule.onNodeWithText("取消选择").assertIsNotEnabled()
        rule.onNodeWithText("取关所选（0）").assertIsNotEnabled()
        rule.onNodeWithText("已显示 3 / 3 位").assertExists()
        rule.onAllNodesWithText("取关").assertCountEquals(3)
        rule.onNodeWithContentDescription("选择 甲（@synthetic-1）").performClick()
        rule.onNodeWithContentDescription("选择 丙（@synthetic-3）").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("已显示 3 / 3 位 · 已选择 2 位").assertExists()
        rule.onNodeWithText("取关所选（2）").assertIsEnabled()
        rule.onNodeWithText("取消选择").assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("取关所选（0）").assertIsNotEnabled()
    }

    @Test
    fun selectedPeopleAreUnfollowedOneByOneAfterTheConfirmationWithTheirOutcomes() {
        val list = list(PeopleListKind.FOLLOWING)
        failing += people[2].id
        show(ProfilePeople.FOLLOWING, list)
        rule.onNodeWithContentDescription("选择 甲（@synthetic-1）").performClick()
        rule.onNodeWithContentDescription("选择 丙（@synthetic-3）").performClick()
        rule.onNodeWithText("取关所选（2）").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("取消关注这 2 位用户？").assertExists()
        // Nothing is sent before 确定.
        assertEquals(0, commands.size)
        rule.onNodeWithText("确定").performClick()
        rule.waitWithMainLooper(WAIT_MS) { !list.state.value.processing && list.state.value.outcomes.size == 2 }
        rule.waitForIdle()
        assertEquals(listOf(PeopleListKind.FOLLOWING to people[0].id, PeopleListKind.FOLLOWING to people[2].id), commands.toList())
        rule.onNodeWithText("已完成 1 位，未完成 1 位").assertExists()
        rule.onNodeWithText("甲：已取关").assertExists()
        rule.onNodeWithText("丙：内容不可用或此列表未公开").assertExists()
        // The unfollowed row left; the failed one stays selected.
        rule.onNodeWithText("已显示 2 / 2 位 · 已选择 1 位").assertExists()
        assertEquals(1, changes)
    }

    @Test
    fun aFollowerIsBlockedFromItsRowWithTheBlockConfirmation() {
        val list = list(PeopleListKind.FOLLOWERS)
        show(ProfilePeople.FOLLOWERS, list)
        rule.onNodeWithText("拉黑所选（0）").assertIsNotEnabled()
        rule.onAllNodesWithText("拉黑")[1].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("拉黑这 1 位用户？双方的关注关系将移除。").assertExists()
        rule.onNodeWithText("确定").performClick()
        rule.waitWithMainLooper(WAIT_MS) { list.state.value.outcomes.isNotEmpty() && !list.state.value.processing }
        rule.waitForIdle()
        assertEquals(listOf(PeopleListKind.FOLLOWERS to people[1].id), commands.toList())
        assertEquals(listOf(people[1].id), blocked.toList())
        rule.onNodeWithText("乙：已拉黑").assertExists()
    }

    @Test
    fun anAccountChangeStopsTheRunWithTheWebLineAndBackWaitsWhileProcessing() {
        val list = list(PeopleListKind.FOLLOWING)
        show(ProfilePeople.FOLLOWING, list)
        rule.onNodeWithText("全选").performClick()
        rule.waitWithMainLooper(WAIT_MS) { list.state.value.selected.size == 3 }
        rule.waitForIdle()
        val held = CompletableDeferred<Unit>()
        gate = held
        rule.onNodeWithText("取关所选（3）").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("确定").performClick()
        rule.waitWithMainLooper(WAIT_MS) { commands.size == 1 }
        rule.waitForIdle()
        rule.onNodeWithText("正在逐一处理，请稍候…").assertExists()
        rule.onNodeWithContentDescription("返回").assertIsNotEnabled()
        // The account changes while the first command is in flight.
        epoch++
        held.complete(Unit)
        rule.waitWithMainLooper(WAIT_MS) { !list.state.value.processing }
        rule.waitForIdle()
        assertEquals(1, commands.size)
        rule.onNodeWithText("账户状态已变化，未继续处理剩余用户。请确认账户后重新读取名单。").assertExists()
        rule.onNodeWithContentDescription("返回").assertIsEnabled().performClick()
        assertEquals(1, backs)
    }

    @Test
    fun withoutAConfirmedAccountNoManagementControlIsEnabled() {
        allowed = false
        val list = list(PeopleListKind.FOLLOWING)
        show(ProfilePeople.FOLLOWING, list)
        rule.onNodeWithText("全选").assertIsNotEnabled()
        rule.onAllNodesWithText("取关")[0].assertIsNotEnabled()
        rule.onNodeWithContentDescription("选择 甲（@synthetic-1）").assertIsNotEnabled()
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
