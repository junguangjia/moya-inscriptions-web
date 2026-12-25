package com.artvenn.app.signin

import androidx.annotation.StringRes
import com.artvenn.app.R
import com.artvenn.reading.account.SignInMessage
import com.artvenn.reading.account.SignInSubtitle
import com.artvenn.reading.account.SignInTitle

// The sign-in rules answer message keys; these are their Web strings (strings.xml names each
// group's Web source).

@StringRes
internal fun SignInMessage.text(): Int = when (this) {
    SignInMessage.CHANNEL_UNAVAILABLE -> R.string.signin_error_channel_unavailable
    SignInMessage.INVALID_IDENTIFIER -> R.string.signin_error_invalid_identifier
    SignInMessage.INVALID_DISPLAY_NAME -> R.string.signin_error_invalid_display_name
    SignInMessage.INVALID_PASSWORD -> R.string.signin_error_invalid_password
    SignInMessage.INVALID_STUDIO_NAME -> R.string.signin_error_invalid_studio_name
    SignInMessage.INVALID_CREDENTIALS -> R.string.signin_error_invalid_credentials
    SignInMessage.AGREEMENT_REQUIRED -> R.string.signin_error_agreement_required
    SignInMessage.RATE_LIMITED -> R.string.signin_error_rate_limited
    SignInMessage.CODE_EXHAUSTED -> R.string.signin_error_code_exhausted
    SignInMessage.CODE_INVALID -> R.string.signin_error_code_invalid
    SignInMessage.CODE_EXPIRED -> R.string.signin_error_code_expired
    SignInMessage.CODE_SUPERSEDED -> R.string.signin_error_code_superseded
    SignInMessage.PROOF_REJECTED -> R.string.signin_error_proof_rejected
    SignInMessage.ACCOUNT_SUSPENDED -> R.string.signin_error_account_suspended
    SignInMessage.UNAUTHENTICATED -> R.string.signin_error_unauthenticated
    SignInMessage.DELIVERY_FAILED -> R.string.signin_error_delivery_failed
    SignInMessage.DELIVERY_UNKNOWN -> R.string.signin_error_delivery_unknown
    SignInMessage.PROVENANCE_REJECTED -> R.string.signin_error_provenance_rejected
    SignInMessage.NOT_CONFIGURED -> R.string.signin_error_not_configured
    SignInMessage.INVITATION_REQUIRED -> R.string.signin_error_invitation_required
    SignInMessage.INVITATION_INVALID -> R.string.signin_error_invitation_invalid
    SignInMessage.ACCOUNT_LIMIT -> R.string.signin_error_account_limit
    SignInMessage.ACCOUNT_STATE_UNAVAILABLE -> R.string.signin_error_account_state_unavailable
    SignInMessage.GENERIC -> R.string.signin_error_generic
    SignInMessage.VERIFY_RESULT_UNKNOWN -> R.string.signin_error_verify_result_unknown
    SignInMessage.THROWN_SEND -> R.string.signin_error_thrown_send
    SignInMessage.THROWN_VERIFY -> R.string.signin_error_thrown_verify
    SignInMessage.THROWN_CONFIRM -> R.string.signin_error_thrown_confirm
    SignInMessage.THROWN_PASSWORD_LOGIN -> R.string.signin_error_thrown_password_login
    SignInMessage.THROWN_RESET -> R.string.signin_error_thrown_reset
    SignInMessage.SEND_CANNOT_CONTINUE -> R.string.signin_error_send_cannot_continue
    SignInMessage.VERIFY_CANNOT_CONTINUE -> R.string.signin_error_verify_cannot_continue
    SignInMessage.ALREADY_REGISTERED -> R.string.signin_error_already_registered
    SignInMessage.REGISTRATION_UNCONFIRMED -> R.string.signin_error_registration_unconfirmed
    SignInMessage.ENTER_VALID_HANDLE -> R.string.signin_error_enter_valid_handle
    SignInMessage.ENTER_VALID_EMAIL_OR_HANDLE -> R.string.signin_error_enter_valid_email_or_handle
    SignInMessage.ENTER_VALID_EMAIL -> R.string.signin_error_enter_valid_email
    SignInMessage.ENTER_VALID_PHONE -> R.string.signin_error_enter_valid_phone
    SignInMessage.ENTER_VALID_INVITATION -> R.string.signin_error_enter_valid_invitation
    SignInMessage.ENTER_PASSWORD -> R.string.signin_error_enter_password
    SignInMessage.PASSWORD_MISMATCH -> R.string.signin_error_password_mismatch
}

@StringRes
internal fun SignInTitle.text(): Int = when (this) {
    SignInTitle.PROFILE -> R.string.signin_title_profile
    SignInTitle.NEW_PASSWORD -> R.string.signin_title_new_password
    SignInTitle.SET_PASSWORD -> R.string.signin_title_set_password
    SignInTitle.CODE -> R.string.signin_title_code
    SignInTitle.AVATAR -> R.string.signin_title_avatar
    SignInTitle.RESET_COMPLETE -> R.string.signin_title_reset_complete
    SignInTitle.FIND_PASSWORD -> R.string.signin_title_find_password
    SignInTitle.REGISTER -> R.string.signin_title_register
    SignInTitle.ADD_ACCOUNT -> R.string.signin_title_add_account
    SignInTitle.SIGN_IN -> R.string.signin_title_sign_in
}

@StringRes
internal fun SignInSubtitle.text(): Int = when (this) {
    SignInSubtitle.ADD_ACCOUNT -> R.string.signin_subtitle_add_account
    SignInSubtitle.REGISTRATION_CLOSED -> R.string.signin_subtitle_registration_closed
    SignInSubtitle.INVITATION_ONLY -> R.string.signin_subtitle_invitation_only
    SignInSubtitle.DEFAULT -> R.string.signin_subtitle_default
}

/** The primary label's resource; the countdown takes the remaining seconds. */
@StringRes
internal fun PrimaryLabel.text(): Int = when (this) {
    PrimaryLabel.PENDING_SEND -> R.string.signin_pending_send
    PrimaryLabel.PENDING_VERIFY -> R.string.signin_pending_verify
    PrimaryLabel.PENDING_CONFIRM -> R.string.signin_pending_confirm
    PrimaryLabel.PENDING_PASSWORD_LOGIN -> R.string.signin_pending_password_login
    PrimaryLabel.PENDING_RESET -> R.string.signin_pending_reset
    PrimaryLabel.SIGN_IN -> R.string.signin_submit_sign_in
    PrimaryLabel.COUNTDOWN -> R.string.signin_submit_countdown
    PrimaryLabel.SEND -> R.string.signin_submit_send
    PrimaryLabel.RESET -> R.string.signin_submit_reset
    PrimaryLabel.NEXT -> R.string.signin_submit_next
    PrimaryLabel.CREATE -> R.string.signin_submit_create
    PrimaryLabel.CONFIRM_CODE -> R.string.signin_submit_confirm_code
}
