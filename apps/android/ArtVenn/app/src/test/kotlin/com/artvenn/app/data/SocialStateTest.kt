package com.artvenn.app.data

import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SwitchResult
import com.artvenn.reading.social.ContentActionNotice
import com.artvenn.reading.social.ContentStateLease
import com.artvenn.reading.social.ContentRelation
import com.artvenn.reading.social.FollowResult
import com.artvenn.reading.social.PeopleListKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The signed-in social state on the session transport (A2b B21, B24 to B26; rulings 8, 15 and
 * 17), against apps/web/features/authors/content-actions.test.tsx ("never invents a total for a
 * failed toggle or an unavailable read-back", "keeps controls unchanged until the command
 * answers"), feed-post-author.test.tsx (the follow guard) and author-profile.tsx (block): each
 * command is one request as the confirmed account, nothing changes before it answers, a toggle
 * reads its content back, and a block drops the author's held works and revalidates 发现.
 */
private val SWITCHED_ID = "user-" + "b".repeat(32)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SocialStateTest {
    private val backend = ScriptedBackend()
    private val graph = sessionGraph(backend)
    private val bearer = "Bearer $SYNTHETIC_SESSION_VALUE"
    private val target = SOCIAL_WORK
    private val feedback get() = graph.contentActionsHandle.value.feedback.value

    private fun signedIn(): SocialState {
        signInAndConfirm(graph, backend)
        return graph.socialStateHandle.value.also { social -> idleUntil { social.session.value.signedIn && !social.session.value.checking } }
    }

    @Test
    fun aLegacyGridUsesTheActualCroppedCoverIdAndNeverPersistsTheUnverifiedRevision() {
        signedIn()
        val item = "media-item-" + "1".repeat(32)
        val original = "user-media-" + "2".repeat(32)
        val url = "/api/community/publishing/media/$item/cover/${"3".repeat(32)}"
        val path = "/v1/community/authors/$READER_ID/works"
        backend.answer(path, 422, """{"error":{"code":"INVALID_INPUT","message":"unsupported","requestId":"test"}}""")
        backend.answer(path, 200, """
            {"items":[{"id":"${target.id}","title":"待审修改","authorId":"$READER_ID","authorName":"测试",
            "text":"摘要","media":[{"id":"$original","src":"/api/community/media/$original","width":600,"height":800}],
            "coverMediaId":"$original","coverSrc":"$url","version":2,"firstPublishedAt":null,
            "available":true,"canEdit":true,"visibility":"public","publiclyVisible":true}],
            "total":1,"page":1,"pageSize":12}
        """.trimIndent())
        val rows = runBlocking {
            graph.sessionTransportHandle.value.reading { api, credential -> api.authorWorkCards(READER_ID, 1, credential) }
        }
        val row = rows.items.single()
        assertEquals(2, backend.calls(path).size)
        assertEquals(item, row.card.media?.id)
        assertTrue(row.ownerVersion)
        assertNull(ListPreview.works(READER_ID, rows.items).cards.single().media)
    }

    @Test
    fun aLikeIsOneCommandAsTheConfirmedAccountThenTheStateIsReadBack() {
        val social = signedIn()
        backend.answer(statePath(target), 200, stateJson(likeCount = 4))
        backend.answer(statePath(target), 200, stateJson(liked = true, likeCount = 5))
        backend.answer(LIKE, 200, SAVED)
        val lease = social.contents.compose(target)
        idleUntil { social.contents.state(target).known }
        assertEquals(4L, social.contents.state(target).likeCount)
        assertEquals(bearer, backend.calls(statePath(target)).single().authorization)
        val revision = graph.revisions.revision.value
        val likes = graph.revisions.likesRevision.value
        val content = graph.revisions.contentRevision.value
        val revalidations = graph.revisions.revalidations.value

        social.toggle(target, ContentRelation.LIKE)
        idleUntil { social.contents.state(target).liked && social.contents.state(target).likeCount == 5L }
        val like = backend.calls(LIKE).single()
        assertEquals(bearer, like.authorization)
        assertEquals(READER_ID, like.assertion)
        assertTrue(like.body!!.contains("\"enabled\":true"))
        assertTrue(like.body!!.contains(target.id))
        // The composed read and one read-back; only the reader’s likes list is invalidated.
        assertEquals(2, backend.calls(statePath(target)).size)
        assertEquals(revision, graph.revisions.revision.value)
        assertEquals(likes + 1, graph.revisions.likesRevision.value)
        assertEquals(content, graph.revisions.contentRevision.value)
        // Ruling 15: a like makes 发现 revalidate nothing.
        assertEquals(revalidations, graph.revisions.revalidations.value)
        // No success toast.
        assertNull(feedback.social)
        lease.release()
    }

    @Test
    fun aFailedLikeChangesNothingAndShowsTheTransportCopy() {
        val social = signedIn()
        backend.answer(statePath(target), 200, stateJson(likeCount = 4))
        backend.answer(LIKE, 404)
        val lease = social.contents.compose(target)
        idleUntil { social.contents.state(target).known }
        social.toggle(target, ContentRelation.LIKE)
        idleUntil { feedback.social != null }
        val failed = feedback.social as SocialMessage.Failed
        assertEquals(CommandMessage.NOT_FOUND, failed.failure.kind)
        assertEquals(SocialFallback.LIKE, failed.fallback)
        val state = social.contents.state(target)
        assertFalse(state.liked)
        assertEquals(4L, state.likeCount)
        assertFalse(state.busy)
        assertEquals(1, backend.calls(statePath(target)).size)
        lease.release()
    }

    @Test
    fun aFailedReadBackHidesThatCountInsteadOfGuessing() {
        val social = signedIn()
        backend.answer(statePath(target), 200, stateJson(likeCount = 4, favoriteCount = 7))
        backend.answer(statePath(target), 503)
        backend.answer(LIKE, 200, SAVED)
        val lease = social.contents.compose(target)
        idleUntil { social.contents.state(target).known }
        social.toggle(target, ContentRelation.LIKE)
        idleUntil { social.contents.state(target).liked && !social.contents.state(target).busy }
        assertNull(social.contents.state(target).likeCount)
        assertEquals(7L, social.contents.state(target).favoriteCount)
        lease.release()
    }

    @Test
    fun anUnfavoriteOffersTheUndoWithTheAndroidLineAndTheUndoRestores() {
        val social = signedIn()
        backend.answer(statePath(target), 200, stateJson(favorite = true, favoriteCount = 2))
        backend.answer(statePath(target), 200, stateJson(favorite = false, favoriteCount = 1))
        backend.answer(statePath(target), 200, stateJson(favorite = true, favoriteCount = 2))
        backend.answer(FAVORITE, 200, SAVED)
        val lease = social.contents.compose(target)
        idleUntil { social.contents.state(target).known }

        social.toggle(target, ContentRelation.FAVORITE)
        idleUntil { feedback.accountUndo != null }
        assertEquals(SocialMessage.Notice(ContentActionNotice.FAVORITE_REMOVED), feedback.social)
        val offer = feedback.accountUndo!!
        assertEquals(target, offer.target)
        assertEquals(READER_ID, offer.accountId)
        idleUntil { social.contents.state(target).favoriteCount == 1L }

        assertTrue(graph.contentActionsHandle.value.undoOffered())
        idleUntil { feedback.social == SocialMessage.Notice(ContentActionNotice.FAVORITE_RESTORED) }
        assertNull(feedback.accountUndo)
        idleUntil { social.contents.state(target).favorite }
        val writes = backend.calls(FAVORITE)
        assertEquals(2, writes.size)
        assertTrue(writes[0].body!!.contains("\"enabled\":false"))
        assertTrue(writes[1].body!!.contains("\"enabled\":true"))
        writes.forEach { assertEquals(READER_ID, it.assertion) }
        // Ruling 15: favorites make 发现 revalidate nothing.
        assertEquals(0L, graph.revisions.revalidations.value)
        lease.release()
    }

    /** Unfavorites [target] as the confirmed reader: 撤销取消收藏 is offered. Returns the content lease. */
    private fun armAccountUndo(social: SocialState): ContentStateLease {
        backend.answer(statePath(target), 200, stateJson(favorite = true, favoriteCount = 2))
        backend.answer(statePath(target), 200, stateJson(favorite = false, favoriteCount = 1))
        backend.answer(FAVORITE, 200, SAVED)
        val lease = social.contents.compose(target)
        idleUntil { social.contents.state(target).known }
        social.toggle(target, ContentRelation.FAVORITE)
        idleUntil { feedback.accountUndo != null && !social.contents.state(target).busy }
        assertTrue(feedback.undoOffered)
        return lease
    }

    /** After an identity change the account offer is gone and a tap on the bar sends nothing. */
    private fun assertUndoWithdrawn() {
        idleUntil { feedback.accountUndo == null }
        assertFalse(feedback.undoOffered)
        assertFalse(graph.contentActionsHandle.value.undoOffered())
        settle { backend.seen.size }
        assertEquals(1, backend.calls(FAVORITE).size)
    }

    @Test
    fun aSignOutWithdrawsTheAccountUndo() {
        val social = signedIn()
        val lease = armAccountUndo(social)
        backend.answer(SIGN_OUT, 204, "")
        assertEquals(SignOutCurrentResult.SIGNED_OUT, runBlocking { graph.sessionTransportHandle.value.signOutCurrent(READER_ID) })
        assertUndoWithdrawn()
        lease.release()
    }

    @Test
    fun aRefusedCurrentAccountWithdrawsTheAccountUndo() {
        val social = signedIn()
        val lease = armAccountUndo(social)
        val transport = graph.sessionTransportHandle.value
        backend.answer(ME, 401, """{"error":{"code":"UNAUTHENTICATED","message":"AUTH_UNAUTHENTICATED","requestId":"r"}}""")
        backend.answer(SIGN_OUT, 204, "")
        // The scripted queue answers the confirmed reader once more, then refuses.
        runBlocking {
            transport.checkIdentity().await()
            assertNotNull(transport.checkIdentity().await()!!.refusedAccountId)
        }
        assertUndoWithdrawn()
        lease.release()
    }

    @Test
    fun aSwitchToAnotherAccountWithdrawsTheAccountUndo() {
        val transport = graph.sessionTransportHandle.value
        val other = AccountProfile(SWITCHED_ID, "other", "读者乙")
        runBlocking {
            transport.completeSignIn(SessionGrant(SessionCredential(SYNTHETIC_OTHER_VALUE, "2026-12-10T00:00:00.000Z"), other), SignInKind.ORDINARY, emptySet())
            transport.completeSignIn(
                SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), AccountProfile(READER_ID, "reader", "读者甲")),
                SignInKind.ADD,
                emptySet(),
            )
            // The reader's identity check, then the switch's target check of the other account.
            backend.answer(ME, 200, READER_JSON)
            backend.answer(ME, 200, """{"id":"$SWITCHED_ID","handle":"other","displayName":"读者乙"}""")
            assertTrue(transport.checkIdentity().await()!!.confirmed)
        }
        val social = graph.socialStateHandle.value
        idleUntil { social.session.value.signedIn && !social.session.value.checking }
        val lease = armAccountUndo(social)
        assertTrue(runBlocking { transport.switchTo(SWITCHED_ID) } is SwitchResult.Switched)
        assertUndoWithdrawn()
        lease.release()
    }

    @Test
    fun aFastDoubleFollowSendsOneCommandAndEveryHeaderOfTheAuthorFollows() {
        val social = signedIn()
        backend.answer(authorPath(SOCIAL_AUTHOR), 200, authorJson(following = false))
        backend.answer(FOLLOW, 200, SAVED)
        social.headers.load(READER_ID, graph.revisions.revision.value, SOCIAL_AUTHOR)
        idleUntil { social.headers.state.value.headers[SOCIAL_AUTHOR]?.value != null }
        val revision = graph.revisions.revision.value
        val revalidations = graph.revisions.revalidations.value

        val heldResponse = backend.holdNextResponse(FOLLOW)
        val first = social.followAsync(SOCIAL_AUTHOR)
        try {
            idleUntil {
                backend.calls(FOLLOW).isNotEmpty() && social.headers.state.value.isFollowing(SOCIAL_AUTHOR)
            }
            assertEquals(FollowResult.Ignored, runBlocking { social.follow(SOCIAL_AUTHOR) })
        } finally {
            heldResponse.countDown()
        }
        idleUntil { first.isCompleted }
        assertFalse(social.headers.state.value.isFollowing(SOCIAL_AUTHOR))
        val follow = backend.calls(FOLLOW).single()
        assertEquals(READER_ID, follow.assertion)
        assertTrue(follow.body!!.contains("\"enabled\":true"))
        assertTrue(social.headers.state.value.headers.getValue(SOCIAL_AUTHOR).value!!.following)
        assertEquals(revision + 1, graph.revisions.revision.value)
        // Ruling 15: a follow makes 发现 revalidate nothing.
        assertEquals(revalidations, graph.revisions.revalidations.value)
    }

    @Test
    fun aFailedFollowShowsItsToastAndChangesNoHeader() {
        val social = signedIn()
        backend.answer(authorPath(SOCIAL_AUTHOR), 200, authorJson(following = false))
        backend.answer(FOLLOW, 409, conflictJson("状态已变化"))
        social.headers.load(READER_ID, graph.revisions.revision.value, SOCIAL_AUTHOR)
        idleUntil { social.headers.state.value.headers[SOCIAL_AUTHOR]?.value != null }
        social.followAsync(SOCIAL_AUTHOR)
        idleUntil { feedback.social != null }
        val failed = feedback.social as SocialMessage.Failed
        assertEquals(CommandMessage.CONFLICT, failed.failure.kind)
        assertEquals("状态已变化", failed.failure.serverText)
        assertEquals(SocialFallback.FOLLOW, failed.fallback)
        assertFalse(social.headers.state.value.headers.getValue(SOCIAL_AUTHOR).value!!.following)
    }

    @Test
    fun aBlockDropsTheAuthorsHeldWorksBumpsTheRevisionAndRevalidatesDiscover() {
        val social = signedIn()
        val work = userWork(target.id, "正文", authorId = SOCIAL_AUTHOR)
        val other = userWork("work-" + "e".repeat(32), "正文", authorId = READER_ID)
        val details = graph.workDetailSourcesHandle.value
        runBlocking {
            details.store(work)
            details.store(other)
        }
        backend.answer(BLOCK, 200, SAVED)
        val revision = graph.revisions.revision.value
        val revalidations = graph.revisions.revalidations.value
        var closed = false

        social.blockAsync(SOCIAL_AUTHOR) { closed = true }
        idleUntil { closed && details.known(work.id) == null }
        val block = backend.calls(BLOCK).single()
        assertEquals(READER_ID, block.assertion)
        assertTrue(block.body!!.contains("\"enabled\":true"))
        assertTrue(block.body!!.contains(SOCIAL_AUTHOR))
        assertNull(runBlocking { details.stored(work.id) })
        // Another author's work stays.
        assertNotNull(details.known(other.id))
        assertEquals(revision + 1, graph.revisions.revision.value)
        assertEquals(revalidations + 1, graph.revisions.revalidations.value)
        // No success toast.
        assertNull(feedback.social)
    }

    // UI-02: a work Detail an earlier process stored (on disk, never held in this process) is
    // dropped too, and the stored 发现 cards of the author with it.
    @Test
    fun aBlockAlsoDropsTheAuthorsWorkDetailsStoredByAnEarlierProcess() {
        val social = signedIn()
        val work = userWork(target.id, "正文", authorId = SOCIAL_AUTHOR)
        val other = userWork("work-" + "e".repeat(32), "正文", authorId = READER_ID)
        val details = graph.workDetailSourcesHandle.value
        runBlocking {
            graph.snapshots.writeWork(work)
            graph.snapshots.writeWork(other)
        }
        assertNull(details.known(work.id))
        backend.answer(BLOCK, 200, SAVED)
        var closed = false
        social.blockAsync(SOCIAL_AUTHOR) { closed = true }
        idleUntil { closed && runBlocking { details.stored(work.id) } == null }
        assertNotNull(runBlocking { details.stored(other.id) })
    }

    @Test
    fun aFailedBlockShowsItsToastAndKeepsEverything() {
        val social = signedIn()
        backend.answer(BLOCK, 500)
        val revalidations = graph.revisions.revalidations.value
        var closed = false
        social.blockAsync(SOCIAL_AUTHOR) { closed = true }
        idleUntil { feedback.social != null }
        val failed = feedback.social as SocialMessage.Failed
        assertEquals(CommandMessage.GENERIC, failed.failure.kind)
        assertEquals(SocialFallback.BLOCK, failed.fallback)
        assertFalse(closed)
        assertEquals(revalidations, graph.revisions.revalidations.value)
    }

    @Test
    fun theOwnListCommandsUnfollowAndBlockAsTheConfirmedAccount() {
        val social = signedIn()
        backend.answer(FOLLOW, 200, SAVED)
        backend.answer(BLOCK, 200, SAVED)
        runBlocking {
            social.peopleCommand.apply(PeopleListKind.FOLLOWING, "11111111-1111-4111-8111-111111111111", SOCIAL_AUTHOR)
            social.peopleCommand.apply(PeopleListKind.FOLLOWERS, "22222222-2222-4222-8222-222222222222", SOCIAL_AUTHOR)
        }
        assertTrue(backend.calls(FOLLOW).single().body!!.contains("\"enabled\":false"))
        assertTrue(backend.calls(BLOCK).single().body!!.contains("\"enabled\":true"))
        (backend.calls(FOLLOW) + backend.calls(BLOCK)).forEach {
            assertEquals(bearer, it.authorization)
            assertEquals(READER_ID, it.assertion)
        }
    }

    @Test
    fun aGuestReadsCountsOnlyForTheDetailAndWithoutACredential() {
        val social = graph.socialStateHandle.value
        backend.answer(statePath(target), 200, stateJson(likeCount = 3, favoriteCount = 2))
        val card = social.contents.compose(target)
        settle { backend.seen.size }
        assertTrue(backend.calls(statePath(target)).isEmpty())
        val detail = social.contents.compose(target, includeGuestCounts = true)
        idleUntil { social.contents.state(target).likeCount == 3L }
        assertNull(backend.calls(statePath(target)).single().authorization)
        // A guest never likes: the like is refused locally with the sign-in toast.
        social.toggle(target, ContentRelation.LIKE)
        idleUntil { feedback.social != null }
        assertEquals(SocialMessage.Notice(ContentActionNotice.SIGN_IN_TO_LIKE), feedback.social)
        assertTrue(backend.calls(LIKE).isEmpty())
        card.release()
        detail.release()
    }

    @Test
    fun withoutAConfirmedAccountACommandIsRefusedWithoutARequest() {
        val social = graph.socialStateHandle.value
        val result = runBlocking { social.follow(SOCIAL_AUTHOR, enabled = true) }
        assertEquals(FollowResult.Ignored, result)
        val failed = feedback.social as SocialMessage.Failed
        assertEquals(CommandMessage.SIGN_IN_REQUIRED, failed.failure.kind)
        assertTrue(backend.calls(FOLLOW).isEmpty())
    }
}
