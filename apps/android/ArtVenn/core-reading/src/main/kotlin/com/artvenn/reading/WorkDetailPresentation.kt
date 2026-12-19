package com.artvenn.reading

import com.artvenn.model.PublishedLivePhoto
import com.artvenn.model.CardRendition
import com.artvenn.model.UserWork
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkMedia
import com.artvenn.model.WorkMediaKind
import java.time.ZoneId

// Work Detail presentation (N05, N06, N07), ported from `toWorkDetailPresentation` and
// `loadWorkDetail` in apps/web/features/authors/work-detail.tsx, `toWorkAuthorshipPresentation`
// and `toWorkMediaPresentation` in apps/web/features/detail/catalog-detail-presentation.ts and
// `WorkPublication` in apps/web/features/detail/catalog-detail-screen.tsx. Labels are enum
// values; the app shows each through its string resource copied from the same Web source.

/** The heading: the title, or the visually hidden 未命名作品 for an untitled work (nothing visible is invented). */
public sealed interface WorkHeading {
    public data class Titled(public val title: String) : WorkHeading

    /** A heading node named 未命名作品 for assistive technology only. */
    public data object Untitled : WorkHeading
}

/** The 作品性质 reference labels in the Web's order. */
public enum class WorkReferenceLabel {
    /** 参考作品 */
    REFERENCE_TITLE,

    /** 原作者 */
    ORIGINAL_AUTHOR,

    /** 来源 */
    SOURCE,
}

public data class WorkReference(public val label: WorkReferenceLabel, public val value: String)

/**
 * 作品性质: [kind] is shown as 原创 / 临摹或练习 / 素材分享; an original work has no references.
 * [kind] is never [WorkAuthorshipKind.UNKNOWN] (an unfamiliar kind omits the block).
 */
public data class WorkAuthorshipPresentation(
    public val kind: WorkAuthorshipKind,
    public val references: List<WorkReference>,
)

/** The publication line: 编辑于 and the last edit day, otherwise the first publication day. */
public data class WorkPublication(public val day: PublicationDay, public val edited: Boolean)

/**
 * A work image for the stage, the Carousel and the Viewer. Its alt is the work's label (the
 * title, or 未命名作品). [live] marks a Live Photo still (实况照片); a complete published derivative can also be played.
 */
public data class WorkDetailMedia(
    public val id: String,
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val placeholderColor: String? = null,
    public val renditions: List<CardRendition>? = null,
    public val live: Boolean = false,
    public val livePhoto: PublishedLivePhoto? = null,
) {
    public val responsive: ResponsiveMedia
        get() = ResponsiveMedia(src, width.toLong(), height.toLong(), renditions?.map { RenditionCandidate(it.src, it.width, it.height) })
}

/** What the work Detail presents for a loaded work. A work without text has no body; one without images has no image block. */
public data class WorkDetailPresentation(
    public val id: String,
    public val authorId: String,
    public val authorName: String,
    public val authorStudioName: String?,
    public val title: String,
    public val body: String?,
    public val firstPublishedAt: String?,
    public val editedAt: String?,
    public val available: Boolean,
    public val authorship: WorkAuthorshipPresentation?,
    public val media: List<WorkDetailMedia>,
    /** Shown from a work already received, until the Detail's own read confirms it (never recorded in history). */
    public val provisional: Boolean = false,
    /** Null for a reader. An author's edit may differ from a still visible earlier version. */
    public val ownerPublic: Boolean? = null,
) {
    public val interactive: Boolean get() = available && ownerPublic != false

    public val heading: WorkHeading get() = if (title.isEmpty()) WorkHeading.Untitled else WorkHeading.Titled(title)

    /** True when the label (each image's alt and the public reader's share title) is 未命名作品 rather than the title. */
    public val untitled: Boolean get() = title.isEmpty()

    /** The publication line in [zone] (the device time zone), or null when there is none. */
    public fun publication(zone: ZoneId): WorkPublication? {
        val published = PublicationDate.fullDay(firstPublishedAt, zone) ?: return null
        val edited = PublicationDate.fullDay(editedAt, zone)
        return WorkPublication(edited ?: published, edited != null)
    }
}

/** `toWorkDetailPresentation`: pure, never reads or records. */
public object WorkDetailPresenter {
    public fun present(work: UserWork, provisional: Boolean = false): WorkDetailPresentation = WorkDetailPresentation(
        id = work.id,
        authorId = work.authorId,
        authorName = work.authorName,
        authorStudioName = work.authorStudioName,
        title = work.title,
        body = work.text.takeIf { it.isNotEmpty() },
        firstPublishedAt = work.firstPublishedAt,
        editedAt = work.editedAt,
        available = work.available,
        authorship = work.authorship?.let(::authorship),
        media = work.media.map(::media),
        provisional = provisional,
        ownerPublic = if (work.canEdit) work.publiclyVisible == true &&
            work.visibility == com.artvenn.model.PublishingVisibility.PUBLIC else null,
    )

    /**
     * `toWorkAuthorshipPresentation`: references (not for an original work) in the order
     * 参考作品, 原作者, 来源, each trimmed as JavaScript trims and omitted when blank. Null for an
     * unfamiliar kind (D24).
     */
    public fun authorship(authorship: WorkAuthorship): WorkAuthorshipPresentation? {
        if (authorship.kind == WorkAuthorshipKind.UNKNOWN) return null
        val references = if (authorship.kind == WorkAuthorshipKind.ORIGINAL) {
            emptyList()
        } else {
            listOf(
                WorkReferenceLabel.REFERENCE_TITLE to authorship.referenceTitle,
                WorkReferenceLabel.ORIGINAL_AUTHOR to authorship.originalAuthor,
                WorkReferenceLabel.SOURCE to authorship.sourceNote,
            ).mapNotNull { (label, value) ->
                JsText.trim(value.orEmpty()).takeIf { it.isNotEmpty() }?.let { WorkReference(label, it) }
            }
        }
        return WorkAuthorshipPresentation(authorship.kind, references)
    }

    /** `toWorkMediaPresentation`: the still with its renditions; Live only with a motion source. The feed framing is dropped. */
    public fun media(media: WorkMedia): WorkDetailMedia = WorkDetailMedia(
        id = media.id,
        src = media.src,
        width = media.width,
        height = media.height,
        placeholderColor = media.placeholderColor,
        renditions = media.renditions,
        live = media.kind == WorkMediaKind.LIVE && media.motionSrc != null,
        livePhoto = PublishedLivePhoto.of(media),
    )
}

/** A work Detail that is not loaded. */
public enum class WorkDetailFailure {
    /** 未找到这项资料: 404, or an id that cannot name a work (no request is made). */
    NOT_FOUND,

    /** 暂时无法加载资料 with 重试: 401, 403, 5xx, no answer and an invalid payload. */
    UNAVAILABLE,
}

/** The read rules of `loadWorkDetail` and the provisional seed (`peekWorkDetail`). */
public object WorkDetailReading {
    public fun isValidId(workId: String): Boolean = CommunityIdentifiers.isWorkId(workId)

    /** A 200 answer for another work is not this work. */
    public fun answers(requested: String, work: UserWork): Boolean = work.id == requested

    /** Only a 404 is not found; every other failure is unavailable (works have no unexpected-error state). */
    public fun failureOf(failure: ReadingFailure): WorkDetailFailure =
        if (failure == ReadingFailure.NOT_FOUND) WorkDetailFailure.NOT_FOUND else WorkDetailFailure.UNAVAILABLE

    /**
     * Whether a failed read forgets the work kept for instant opens and replaces a cached work
     * on screen: 401, 403 and 404 (the reader may not read it any more). Any other failure keeps
     * it. [status] is the Backend's status when it answered.
     */
    public fun forgetsCached(failure: ReadingFailure, status: Int?): Boolean =
        status == 401 || status == 403 || status == 404 || (status == null && failure == ReadingFailure.NOT_FOUND)
}
