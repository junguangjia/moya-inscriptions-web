package com.artvenn.app.actions

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.media.PostDoubleTap
import com.artvenn.model.ContentTarget

// The double-tap like of the 书法模式 stages (A2b B23, rulings 5 and 17): what a double tap on the
// image stage does, and whether the heart bursts. Ported from apps/web/features/authors/feed-post.tsx
// (work posts: `onDoubleTap = ensureLiked`, burst when `canLike`), apps/web/features/home/
// catalog-feed-post.tsx (Catalog posts; ruling 17 gives them the work post's burst condition and
// `ensureLiked`) and apps/web/features/detail/calligraphy-detail-layout.tsx with the
// `registerLike` of apps/web/features/authors/content-actions.tsx (the 书法模式 Detail stage: a guest
// goes to sign-in). Signed in, a double tap likes and never un-likes; the heart bursts when the
// reader may like (signed in, state known, not busy, not checking), also on a liked content, which
// sends nothing. A guest sees no burst: a post shows 登录后可以喜欢内容, a Detail opens the sign-in
// layer. Without the social state (no session in the composition) the stages keep A1's immediate
// Viewer.

/** The double tap of a 书法模式 work or Catalog post's stage, or null without the social state. */
@Composable
internal fun rememberPostDoubleTap(target: ContentTarget): PostDoubleTap? {
    val social = socialState() ?: return null
    if (!stateful(target)) return null
    val session by social.session.collectAsStateWithLifecycle()
    if (!session.signedIn) {
        val actions = contentActions()
        return PostDoubleTap(burst = false) { actions?.signInToLike() }
    }
    val view = rememberContentState(social, target)
    return PostDoubleTap(burst = view.canLike) { social.ensureLiked(target) }
}

/**
 * The double tap of a 书法模式 Detail stage, or null without the social state. [likeable] is
 * whether the Detail has its actions (a work that is not available has none, so its double tap
 * does nothing, as the Web registers no like there).
 */
@Composable
internal fun rememberDetailDoubleTap(target: ContentTarget, likeable: Boolean = true): PostDoubleTap? {
    val social = socialState() ?: return null
    if (!likeable || !stateful(target)) return PostDoubleTap(burst = false) {}
    val session by social.session.collectAsStateWithLifecycle()
    if (!session.signedIn) {
        val signIn = LocalSignInEntry.current ?: contentActions()?.let { it::signInToLike }
        return PostDoubleTap(burst = false) { signIn?.invoke() }
    }
    val view = rememberContentState(social, target, includeGuestCounts = true)
    return PostDoubleTap(burst = view.canLike) { social.ensureLiked(target) }
}
