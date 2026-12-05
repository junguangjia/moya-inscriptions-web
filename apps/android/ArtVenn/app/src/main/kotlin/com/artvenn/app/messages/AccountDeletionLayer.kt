package com.artvenn.app.messages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.AuthChannel
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

@Composable
internal fun AccountDeletionLayer(source: Lazy<AccountDeletionSources>, top: Boolean, close: () -> Unit) {
    val model: AccountDeletionModel = viewModel(factory = remember(source) {
        viewModelFactory { initializer { AccountDeletionModel(source.value) } }
    })
    val identity by model.identity.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val actor = identity.messageActor()
    var confirm by remember(actor) { mutableStateOf(false) }
    var confirmLeave by remember(actor) { mutableStateOf(false) }
    val back = {
        if (!state.inFlight) {
            if (state.uncertain) confirmLeave = true else close()
        }
    }
    BackHandler(enabled = top, onBack = back)
    Column(Modifier.fillMaxSize().imePadding()) {
        MessageHeader(stringResource(R.string.deletion_title), back)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ArtVennDesign.spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        ) {
            if (actor == null) {
                MessageStatus(stringResource(R.string.command_unconfirmed))
            } else {
                when (state.step) {
                    DeletionStep.CONSEQUENCES -> DeletionConsequences(state.inFlight) { model.begin(actor) }
                    DeletionStep.CHANNEL -> DeletionChannels(state) { model.sendCode(actor, it) }
                    DeletionStep.CODE -> DeletionCode(
                        state, verify = { model.verify(actor, it) },
                        resend = { state.channel?.let { model.sendCode(actor, it) } },
                    )
                    DeletionStep.FINAL -> {
                        MessageStatus(stringResource(R.string.deletion_final_help))
                        FooterButton(
                            stringResource(if (state.uncertain) R.string.deletion_retry else R.string.deletion_final_action),
                            !state.inFlight,
                            { if (state.uncertain) model.delete(actor) else confirm = true },
                        )
                    }
                }
                state.notice?.let { MessageStatus(stringResource(it)) }
                if (state.inFlight) MessageStatus(stringResource(R.string.support_submitting))
            }
        }
    }
    if (confirm && actor != null) {
        SettingsConfirmDialog(stringResource(R.string.deletion_final_help), { confirm = false }) {
            confirm = false
            model.delete(actor)
        }
    }
    if (confirmLeave) {
        SettingsConfirmDialog(stringResource(R.string.deletion_leave_unknown), { confirmLeave = false }) {
            confirmLeave = false
            close()
        }
    }
}

@Composable
private fun DeletionConsequences(inFlight: Boolean, proceed: () -> Unit) {
    var understood by remember { mutableStateOf(false) }
    MessageStatus(stringResource(R.string.deletion_consequences))
    MessageStatus(stringResource(R.string.deletion_unfinished))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = understood, onCheckedChange = { understood = it }, enabled = !inFlight)
        MessageStatus(stringResource(R.string.deletion_understood))
    }
    FooterButton(stringResource(R.string.deletion_continue), understood && !inFlight, proceed)
}

@Composable
private fun DeletionChannels(state: DeletionState, choose: (AuthChannel) -> Unit) {
    MessageStatus(stringResource(if (state.channels.isEmpty()) R.string.deletion_ineligible else R.string.deletion_choose))
    state.channels.forEach { channel ->
        val label = if (channel == AuthChannel.EMAIL) R.string.deletion_by_email else R.string.deletion_by_phone
        SettingsAction(stringResource(label), !state.inFlight, { choose(channel) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DeletionCode(state: DeletionState, verify: (String) -> Unit, resend: () -> Unit) {
    val field = remember(state.resendAt) { TextFieldState() }
    var seconds by remember(state.resendAt) { mutableStateOf(0L) }
    LaunchedEffect(state.resendAt) {
        val since = state.resendAt ?: return@LaunchedEffect
        while (true) {
            seconds = (Duration.between(Instant.now(), since).toMillis() + 999L).coerceAtLeast(0) / 1000L
            if (seconds == 0L) break
            delay(1_000L)
        }
    }
    state.masked?.let { MessageStatus(stringResource(R.string.deletion_code_sent, it)) }
    PrivateCommunityTextField(
        field, stringResource(R.string.deletion_code), 6, !state.inFlight, Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
    )
    FooterButton(
        stringResource(R.string.deletion_verify),
        !state.inFlight && field.text.length == 6 && field.text.all { it in '0'..'9' },
        { verify(field.text.toString()) },
    )
    val resendLabel = if (seconds > 0) {
        stringResource(R.string.deletion_resend_wait, seconds)
    } else stringResource(R.string.deletion_resend)
    SettingsAction(resendLabel, !state.inFlight && seconds == 0L, resend)
}
