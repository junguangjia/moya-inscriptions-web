package com.artvenn.reading

import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import com.artvenn.model.UserWork
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkMedia
import com.artvenn.model.WorkMediaKind
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Work Detail presentation (N05, N06, N07), ported from the `loadWorkDetail` cases of
 * apps/web/features/authors/work-detail.test.tsx ("maps Live media, the edited marker…",
 * "shows an original work's authorship to everyone…", "builds the Detail from the work record
 * alone…", "forgets the work when the account may not read it, and keeps it after a transport
 * failure") and the work cases of apps/web/features/detail/catalog-detail-screen.test.tsx
 * ("marks a real content update as 编辑于…", "names an untitled work only for assistive
 * technology"). Author-only fields (visibility) are not read by a signed-out reader.
 */
class WorkDetailPresentationTest {
    private val author = "user-" + "a".repeat(32)
    private val workId = "work-" + "c".repeat(32)
    private val item = "item-" + "d".repeat(32)

    private fun work(
        title: String = "春日临帖",
        text: String = "正文",
        media: List<WorkMedia> = emptyList(),
        editedAt: String? = null,
        authorship: WorkAuthorship? = null,
        authorStudioName: String? = null,
        canEdit: Boolean = false,
        available: Boolean = true,
        firstPublishedAt: String? = "2026-09-10T08:00:00.000Z",
    ) = UserWork(
        id = workId,
        authorId = author,
        authorName = "临帖人",
        title = title,
        text = text,
        media = media,
        firstPublishedAt = firstPublishedAt,
        version = 1,
        canEdit = canEdit,
        available = available,
        authorStudioName = authorStudioName,
        authorship = authorship,
        editedAt = editedAt,
    )

    private val live = WorkMedia(
        id = item,
        src = "/api/community/publishing/media/$item/display/base",
        width = 800,
        height = 600,
        kind = WorkMediaKind.LIVE,
        motionSrc = "/api/community/publishing/media/$item/motion/base",
    )

    private val copyPractice = WorkAuthorship(
        kind = WorkAuthorshipKind.COPY_PRACTICE,
        referenceTitle = "兰亭序",
        originalAuthor = "  ",
        sourceNote = "故宫博物院藏\n摹本",
    )

    // work-detail.test: maps Live media, the edited marker and the authorship.
    @Test
    fun mapsLiveMediaTheEditedMarkerAndTheAuthorship() {
        val detail = WorkDetailPresenter.present(work(title = "", media = listOf(live), editedAt = "2026-09-12T08:00:00.000Z", authorship = copyPractice))
        assertEquals("", detail.title)
        assertEquals(WorkHeading.Untitled, detail.heading)
        assertTrue(detail.untitled)
        assertEquals("2026-09-10T08:00:00.000Z", detail.firstPublishedAt)
        assertEquals("2026-09-12T08:00:00.000Z", detail.editedAt)
        assertEquals(
            WorkAuthorshipPresentation(
                WorkAuthorshipKind.COPY_PRACTICE,
                listOf(
                    WorkReference(WorkReferenceLabel.REFERENCE_TITLE, "兰亭序"),
                    WorkReference(WorkReferenceLabel.SOURCE, "故宫博物院藏\n摹本"),
                ),
            ),
            detail.authorship,
        )
        assertEquals(WorkDetailMedia(item, live.src, 800, 600, live = true), detail.media.single())
    }

    // work-detail.test: an original work's authorship for everyone; none when the work declares none.
    @Test
    fun showsAnOriginalWorksAuthorshipAndInventsNone() {
        assertEquals(
            WorkAuthorshipPresentation(WorkAuthorshipKind.ORIGINAL, emptyList()),
            WorkDetailPresenter.present(work(authorship = WorkAuthorship(WorkAuthorshipKind.ORIGINAL, referenceTitle = "不显示"))).authorship,
        )
        assertNull(WorkDetailPresenter.present(work()).authorship)
        // D24: an unfamiliar kind omits the block.
        assertNull(WorkDetailPresenter.present(work(authorship = WorkAuthorship(WorkAuthorshipKind.UNKNOWN, referenceTitle = "x"))).authorship)
        // Every reference, trimmed as JavaScript trims (U+3000 and U+FEFF included).
        assertEquals(
            listOf(
                WorkReference(WorkReferenceLabel.REFERENCE_TITLE, "兰亭序"),
                WorkReference(WorkReferenceLabel.ORIGINAL_AUTHOR, "王羲之"),
                WorkReference(WorkReferenceLabel.SOURCE, "来源"),
            ),
            WorkDetailPresenter.authorship(
                WorkAuthorship(WorkAuthorshipKind.MATERIAL_SHARING, "　兰亭序　", " 王羲之\n", "﻿来源 "),
            )!!.references,
        )
    }

    // work-detail.test: builds the Detail from the work record alone, exactly as the read shows it.
    @Test
    fun buildsTheDetailFromTheWorkRecordAlone() {
        val still = WorkMedia(
            id = item,
            src = "/s/display",
            width = 800,
            height = 1200,
            kind = WorkMediaKind.STATIC,
            placeholderColor = "#4a4038",
            renditions = listOf(CardRendition("/s/thumb", 480, 720, CatalogRenditionType.WEBP)),
            feed = FeedFrame(FeedFit.COVER, 0.2),
        )
        assertEquals(
            WorkDetailPresentation(
                id = workId,
                authorId = author,
                authorName = "临帖人",
                authorStudioName = "临池斋",
                title = "",
                body = "正文",
                firstPublishedAt = "2026-09-10T08:00:00.000Z",
                editedAt = "2026-09-12T08:00:00.000Z",
                available = true,
                ownerPublic = false,
                authorship = WorkDetailPresenter.authorship(copyPractice),
                media = listOf(
                    WorkDetailMedia(item, live.src, 800, 600, live = true),
                    // The feed framing is dropped; renditions and the placeholder stay.
                    WorkDetailMedia(item, "/s/display", 800, 1200, "#4a4038", still.renditions, live = false),
                ),
            ),
            WorkDetailPresenter.present(
                work(title = "", authorStudioName = "临池斋", media = listOf(live, still), editedAt = "2026-09-12T08:00:00.000Z", authorship = copyPractice, canEdit = true),
            ),
        )
        // A reader's view: no text, never edited, no images, no authorship.
        val reader = WorkDetailPresenter.present(work(text = ""))
        assertNull(reader.editedAt)
        assertNull(reader.body)
        assertEquals(emptyList(), reader.media)
        assertNull(reader.authorship)
        assertFalse(reader.provisional)
        assertEquals(WorkHeading.Titled("春日临帖"), reader.heading)
        assertTrue(WorkDetailPresenter.present(work(), provisional = true).provisional)
    }

    @Test
    fun anAuthorCanReadAnEditWithoutBeingAllowedToInteractPublicly() {
        val edit = work(canEdit = true).copy(visibility = com.artvenn.model.PublishingVisibility.PUBLIC)
        val pending = WorkDetailPresenter.present(edit.copy(publiclyVisible = false))
        assertTrue(pending.available)
        assertFalse(pending.interactive)
        assertFalse(WorkDetailPresenter.present(edit).interactive)
        val olderPublic = WorkDetailPresenter.present(edit.copy(publiclyVisible = true))
        assertTrue(olderPublic.interactive)
        assertEquals(true, olderPublic.ownerPublic)
        val reader = WorkDetailPresenter.present(work(canEdit = false))
        assertTrue(reader.interactive)
        assertNull(reader.ownerPublic)
    }

    // A Live image needs its motion source; an unfamiliar kind is a still (D24).
    @Test
    fun marksLiveOnlyWithAMotionSource() {
        assertFalse(WorkDetailPresenter.media(live.copy(motionSrc = null)).live)
        assertFalse(WorkDetailPresenter.media(live.copy(kind = WorkMediaKind.UNKNOWN)).live)
        assertFalse(WorkDetailPresenter.media(live.copy(kind = null)).live)
        val responsive = WorkDetailPresenter.media(live).responsive
        assertEquals(ResponsiveMedia(live.src, 800, 600, null), responsive)
    }

    // catalog-detail-screen.test: 编辑于 and the last valid edit date, only for published works.
    @Test
    fun presentsThePublicationLine() {
        val shanghai = ZoneId.of("Asia/Shanghai")
        assertEquals(
            WorkPublication(PublicationDay(2026, 9, 12), edited = true),
            WorkDetailPresenter.present(work(editedAt = "2026-09-12T08:00:00.000Z")).publication(shanghai),
        )
        assertEquals(
            WorkPublication(PublicationDay(2026, 9, 10), edited = false),
            WorkDetailPresenter.present(work(editedAt = "invalid")).publication(shanghai),
        )
        assertEquals(
            WorkPublication(PublicationDay(2026, 9, 13), edited = true),
            WorkDetailPresenter.present(work(editedAt = "2026-09-12T23:00:00Z")).publication(shanghai),
        )
        assertEquals(WorkPublication(PublicationDay(2026, 9, 10), edited = false), WorkDetailPresenter.present(work()).publication(shanghai))
        assertNull(WorkDetailPresenter.present(work(firstPublishedAt = null, editedAt = "2026-09-12T08:00:00.000Z")).publication(shanghai))
        assertNull(WorkDetailPresenter.present(work(firstPublishedAt = "not a date")).publication(shanghai))
        // The year is always shown, and the day follows the device time zone.
        assertEquals(PublicationDay(2026, 9, 11), WorkDetailPresenter.present(work(firstPublishedAt = "2026-09-10T23:30:00Z")).publication(shanghai)!!.day)
        assertEquals(PublicationDay(2026, 9, 10), WorkDetailPresenter.present(work(firstPublishedAt = "2026-09-10T23:30:00Z")).publication(ZoneOffset.UTC)!!.day)
    }

    // work-detail.test: 401, 403 and 404 forget the kept work (404 is not found, the rest unavailable); a transport failure keeps it.
    @Test
    fun mapsReadFailuresAsTheWorkLoaderDoes() {
        for ((status, failure) in listOf(401 to WorkDetailFailure.UNAVAILABLE, 403 to WorkDetailFailure.UNAVAILABLE, 404 to WorkDetailFailure.NOT_FOUND)) {
            val kind = ReadingFailure.fromStatus(status)
            assertEquals(failure, WorkDetailReading.failureOf(kind))
            assertTrue(WorkDetailReading.forgetsCached(kind, status))
        }
        for ((kind, status) in listOf(ReadingFailure.UNAVAILABLE to 503, ReadingFailure.UNEXPECTED to 500, ReadingFailure.CONFLICT to 409,
            ReadingFailure.NETWORK to null, ReadingFailure.INVALID_RESPONSE to null)) {
            assertEquals(WorkDetailFailure.UNAVAILABLE, WorkDetailReading.failureOf(kind))
            assertFalse(WorkDetailReading.forgetsCached(kind, status))
        }
        assertTrue(WorkDetailReading.isValidId(workId))
        assertFalse(WorkDetailReading.isValidId("work-1"))
        assertTrue(WorkDetailReading.answers(workId, work()))
        assertFalse(WorkDetailReading.answers("work-" + "e".repeat(32), work()))
    }
}
