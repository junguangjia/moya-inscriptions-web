package com.artvenn.network

import com.artvenn.model.PublicApiOperation

// Synthetic A2b fixtures. Every opaque value is a SYNTHETIC_* constant in the
// published 43-character grammar; none is a real credential.

/** A synthetic session credential. */
internal const val SYNTHETIC_SESSION = "synthetic_sssssssssssssssssssssssssssssssss"

/** A second synthetic session credential, as a factor change reissues. */
internal const val SYNTHETIC_ROTATED = "synthetic_rotatedrotatedrotatedrotatedrotat"

/** A synthetic auth proof (continuation, handoff or reauthentication value). */
internal const val SYNTHETIC_PROOF = "synthetic_ppppppppppppppppppppppppppppppppp"

/** A synthetic password. */
internal const val SYNTHETIC_PASSWORD = "synthetic_Password1"

internal val ACCOUNT_ID = "user-" + "0123456789abcdef".repeat(2)
internal val SESSION_WORK_ID = "work-" + "fedcba9876543210".repeat(2)
internal val CHALLENGE_ID = "challenge-" + "a".repeat(32)
internal val MEDIA_ID = "user-media-" + "b".repeat(32)
internal const val REQUEST_ID = "123e4567-e89b-42d3-a456-426614174000"

internal fun sessionJson(credential: String = SYNTHETIC_SESSION): String =
    """{"token":"$credential","expiresAt":"2027-01-02T03:04:05Z",
       "profile":{"id":"$ACCOUNT_ID","handle":"moya","displayName":"墨"}}"""

private val FACTOR_EMAIL = """{"channel":"email","state":"verified","masked":"m***@example.test","usable":true,"version":3}"""
private val FACTOR_PHONE = """{"channel":"phone","state":"unbound","masked":null,"usable":false,"version":0}"""

internal val CAPABILITIES_JSON = """
    {"profile":"full-local","email":{"available":true,"reason":null},"phone":{"available":false,"reason":"未开放"},
     "developmentOnly":true,"password":{"available":true,"identifiers":["email","phone","handle"],"reason":null},
     "registration":{"available":true,"agreement":{"version":"v6","title":"协议","body":"正文"},"reason":null,
                     "invitationRequired":false}}
""".trimIndent()

internal val ACCOUNT_JSON =
    """{"userId":"$ACCOUNT_ID","email":$FACTOR_EMAIL,"phone":$FACTOR_PHONE,"capabilities":$CAPABILITIES_JSON}"""

/** The success body of each A2b operation, or null for the operations A1 and A2a call. */
internal fun sessionOperationBody(operation: PublicApiOperation): String? = when (operation) {
    PublicApiOperation.GET_AUTH_CAPABILITIES -> CAPABILITIES_JSON
    PublicApiOperation.CREATE_SIGN_IN_CHALLENGE ->
        """{"challengeId":"$CHALLENGE_ID","maskedTarget":"m***@example.test",
           "resendAvailableAt":"2026-12-03T00:01:00Z","continuationToken":"$SYNTHETIC_PROOF"}"""
    PublicApiOperation.VERIFY_SIGN_IN_CHALLENGE -> """{"outcome":"reauthenticated","reauthToken":"$SYNTHETIC_PROOF"}"""
    PublicApiOperation.PASSWORD_SIGN_IN -> """{"outcome":"signed_in","session":${sessionJson()}}"""
    PublicApiOperation.REGISTER_PUBLIC_ACCOUNT -> """{"outcome":"registered","session":${sessionJson()}}"""
    PublicApiOperation.RESET_PUBLIC_ACCOUNT_PASSWORD -> """{"reset":true}"""
    PublicApiOperation.COMPLETE_AUTH_FACTOR, PublicApiOperation.UNLINK_AUTH_FACTOR ->
        """{"outcome":"updated","account":$ACCOUNT_JSON,"session":${sessionJson(SYNTHETIC_ROTATED)}}"""
    PublicApiOperation.GET_AUTH_ACCOUNT_SECURITY -> ACCOUNT_JSON
    PublicApiOperation.SIGN_OUT_PUBLIC_SESSION -> ""
    PublicApiOperation.GET_CURRENT_USER -> """{"id":"$ACCOUNT_ID","handle":"moya","displayName":"墨","studioName":"墨斋"}"""
    PublicApiOperation.SET_CONTENT_LIKE, PublicApiOperation.SET_CONTENT_FAVORITE,
    PublicApiOperation.SET_FOLLOWING, PublicApiOperation.SET_BLOCKING,
    PublicApiOperation.UPDATE_OWN_PRIVACY, PublicApiOperation.UPDATE_OWN_PROFILE,
    PublicApiOperation.CHANGE_OWN_BACKGROUND,
    -> """{"saved":true}"""
    PublicApiOperation.MERGE_GUEST_FAVORITES ->
        """{"acknowledged":[{"type":"catalog","id":"catalog-1"},{"type":"future","id":"x"}]}"""
    PublicApiOperation.CHANGE_OWN_AVATAR -> """{"nextChangeAt":"2026-12-04T00:00:00Z"}"""
    PublicApiOperation.UPLOAD_OWNED_MEDIA ->
        """{"id":"$MEDIA_ID","src":"/api/community/media/$MEDIA_ID","width":512,"height":512}"""
    PublicApiOperation.READ_OWN_BLOCKS -> """{"items":[],"total":0,"page":1,"pageSize":20}"""
    else -> null
}
