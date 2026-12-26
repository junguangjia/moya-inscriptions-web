package com.artvenn.app.profile

import com.artvenn.app.data.ListSlot
import com.artvenn.app.data.recentList
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.catalog.inscriptionsFailureMessage
import com.artvenn.app.data.toCommandFailure
import com.artvenn.app.discover.ListNearEndEffect
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.settings.commandText
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.model.AuthorPerson
import com.artvenn.reading.social.OwnPeopleList
import com.artvenn.reading.social.PeopleOutcome
import com.artvenn.reading.social.PeopleReadFailure

// The own 关注 and 粉丝 lists (A2b B25): the `canManage` branch of apps/web/features/authors/
// people-list.tsx in the page of PeopleList.kt, with the .phase4-people-tools buttons (the footer
// button style), a checkbox before each row and the row's 取关 / 拉黑 after it. The Web's
// `window.confirm` is a dialog with 取消 and 确定 (ruling 18). 返回 (and system Back) wait while a
// run is processing. Paging: 20 per page with the A2a near-end loading and 加载更多.
private const val NEAR_END_DP = 200

/** The test tag of the own people list page. */
internal const val OWN_PEOPLE_LIST_TAG = "own-people-list"

/**
 * The own 关注 ([ProfilePeople.FOLLOWING]: rows are unfollowed) or 粉丝 list (rows are blocked) of
 * [list]. [allowed] is a confirmed own list (`canManage` with the account confirmed): every
 * management control waits for it. A row opens that author's profile ([onOpenProfile]) unless a
 * run is processing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnPeopleListScreen(
    kind: ProfilePeople,
    list: OwnPeopleList,
    allowed: Boolean,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val state by list.state.collectAsStateWithLifecycle()
    val controls = state.controls(allowed)
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val following = kind == ProfilePeople.FOLLOWING
    val title = stringResource(if (following) R.string.people_title_following else R.string.people_title_followers)
    val sectionLabel = stringResource(if (following) R.string.people_label_following else R.string.people_label_followers)
    val action = stringResource(if (following) R.string.people_action_following else R.string.people_action_followers)
    val preview = recentList(if (following) ListSlot.FOLLOWING else ListSlot.FOLLOWERS,
        allowed && state.page == 0L && state.loading && state.items.isEmpty() && state.failure == null)
    var confirming by remember { mutableStateOf<List<AuthorPerson>?>(null) }
    ListNearEndEffect(
        listState,
        itemCount = state.items.size + 3,
        armed = controls.loadMore && state.failure == null,
        onNearEnd = { list.loadMore() },
        thresholdDp = NEAR_END_DP,
    )
    Column(
        modifier
            .testTag(OWN_PEOPLE_LIST_TAG)
            .fillMaxSize()
            .drawBehind { drawRect(colors.getValue("background-page")) },
    ) {
        PeopleHeader(title, onBack, backEnabled = controls.back)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = spacing.getValue(5), end = spacing.getValue(5), top = spacing.getValue(3), bottom = spacing.getValue(7)),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .semantics { contentDescription = sectionLabel },
        ) {
            item(key = "tools", contentType = "tools") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                    FooterButton(
                        stringResource(if (state.selectingAll) R.string.people_selecting_all else R.string.people_select_all),
                        enabled = controls.selectAll,
                        onClick = { list.selectAll() },
                    )
                    FooterButton(stringResource(R.string.people_clear_selection), enabled = controls.clearSelection, onClick = list::clearSelection)
                    FooterButton(
                        stringResource(if (following) R.string.people_apply_following else R.string.people_apply_followers, state.selected.size),
                        enabled = controls.applySelected,
                        onClick = { confirming = state.selectedPeople },
                    )
                }
            }
            item(key = "summary", contentType = "summary") {
                if (state.page > 0) {
                    val shown = stringResource(R.string.people_shown, state.items.size, state.total.toInt())
                    val selected = if (state.selected.isEmpty()) "" else stringResource(R.string.people_selected, state.selected.size)
                    Text(
                        text = shown + selected,
                        color = colors.getValue("text-secondary"),
                        style = ArtVennDesign.type("body-small"),
                        modifier = Modifier.padding(vertical = spacing.getValue(2)),
                    )
                }
                if (state.empty) ArtVennEmptyLine(stringResource(if (following) R.string.people_empty_following else R.string.people_empty_followers))
            }
            items(preview?.people.orEmpty(), key = { "saved:${it.id}" }) { person ->
                PersonRow(person, onOpen = {}, enabled = false)
            }
            items(state.items, key = { "person:${it.id}" }, contentType = { "person" }) { person ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
                ) {
                    val selectLabel = stringResource(R.string.people_select_row, person.displayName, person.handle)
                    Checkbox(
                        checked = person.id in state.selected,
                        onCheckedChange = { list.setSelected(person.id, it) },
                        enabled = controls.rowSelection,
                        colors = CheckboxDefaults.colors(
                            checkedColor = colors.getValue("seal-red"),
                            uncheckedColor = colors.getValue("border-default"),
                            checkmarkColor = colors.getValue("text-inverse"),
                        ),
                        modifier = Modifier.semantics { contentDescription = selectLabel },
                    )
                    PersonRow(person, onOpen = { onOpenProfile(person.id) }, modifier = Modifier.weight(1f), enabled = controls.openPerson)
                    FooterButton(action, enabled = controls.rowAction, onClick = { confirming = listOf(person) })
                }
            }
            item(key = "footer", contentType = "footer") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.hasMore) {
                        FooterButton(stringResource(R.string.inscriptions_load_more), enabled = controls.loadMore, onClick = { list.loadMore() })
                    }
                    if (state.busy) {
                        val status = when {
                            state.processing -> R.string.people_processing
                            state.selectingAll -> R.string.people_selecting_status
                            else -> R.string.people_loading
                        }
                        StatusLine(stringResource(status))
                    }
                    Outcomes(kind, state.outcomes)
                    if (state.stopped) StatusLine(stringResource(R.string.people_stopped), alert = true)
                    val failure = state.failure
                    if (failure != null) {
                        ArtVennErrorLine(
                            message = when (failure) {
                                PeopleReadFailure.ListChanged -> stringResource(R.string.people_list_changed)
                                is PeopleReadFailure.Read -> stringResource(inscriptionsFailureMessage(failure.failure.kind))
                            },
                            retryLabel = stringResource(R.string.retry),
                            onRetry = { if (controls.retry) list.retry() },
                        )
                    }
                }
            }
        }
    }
    confirming?.let { people ->
        val text = if (following) {
            stringResource(R.string.people_confirm_following, people.size)
        } else {
            stringResource(R.string.people_confirm_followers, people.size)
        }
        SettingsConfirmDialog(
            text = text,
            onDismiss = { confirming = null },
            onConfirm = {
                confirming = null
                list.apply(people)
            },
        )
    }
}

@Composable
private fun StatusLine(text: String, alert: Boolean = false) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue(if (alert) "error" else "text-secondary"),
        style = ArtVennDesign.type("body-small"),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = ArtVennDesign.spacing.getValue(2))
            .semantics { liveRegion = if (alert) LiveRegionMode.Assertive else LiveRegionMode.Polite },
    )
}

/** 已完成 X 位，未完成 Y 位 and the list 操作结果 of 「{name}：{已取关|已拉黑|its failure}」. */
@Composable
private fun Outcomes(kind: ProfilePeople, outcomes: List<PeopleOutcome>) {
    if (outcomes.isEmpty()) return
    val colors = ArtVennDesign.colors
    val listLabel = stringResource(R.string.people_outcomes_label)
    val done = stringResource(if (kind == ProfilePeople.FOLLOWING) R.string.people_done_following else R.string.people_done_followers)
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            text = stringResource(R.string.people_outcome_summary, outcomes.count { it.success }, outcomes.count { !it.success }),
            color = colors.getValue("text-primary"),
            style = ArtVennDesign.type("body-small"),
        )
        Column(Modifier.semantics { contentDescription = listLabel }) {
            for (outcome in outcomes) {
                val message = if (outcome.success) done else commandText(outcome.cause?.toCommandFailure(), R.string.people_action_failed)
                Text(
                    text = stringResource(R.string.people_outcome, outcome.name, message),
                    color = colors.getValue("text-secondary"),
                    style = ArtVennDesign.type("body-small"),
                )
            }
        }
    }
}
