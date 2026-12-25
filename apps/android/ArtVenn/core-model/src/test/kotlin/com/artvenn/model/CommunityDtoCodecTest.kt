package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

class CommunityDtoCodecTest {
    @Test
    fun authorProfilesReadRelayRenditionsNullCountsAndUnfamiliarPrivacy() {
        val profile = PublicApiDtoCodec.decodeAuthor(author())
        assertEquals(AUTHOR_ID, profile.id)
        assertEquals("/api/community/media/$USER_MEDIA", profile.avatar?.src)
        assertEquals(
            listOf("/api/community/media/$USER_MEDIA/avatar-128", "https://media.example.test/a512.webp"),
            profile.avatar?.renditions?.map { it.src },
        )
        assertNull(profile.background)
        assertNull(profile.ipLocation)
        assertEquals("墨斋", profile.studioName)
        assertEquals("斋", profile.studioNameSuffix)
        assertEquals(ListPrivacy.PUBLIC, profile.privacy.following)
        assertEquals(ListPrivacy.PRIVATE, profile.privacy.favorites)
        assertEquals(ListPrivacy.UNKNOWN, profile.privacy.likes)
        assertEquals(AuthorTotals(works = 3, following = 2, followers = 0, favorites = null, likes = null), profile.totals)
        assertNull(profile.nextAvatarChangeAt)

        val bare = PublicApiDtoCodec.decodeAuthor(author().replace(AVATAR, "null"))
        assertNull(bare.avatar)
    }

    @Test
    fun authorProfilesKeepRequiredPropertiesStrict() {
        val valid = author()
        val broken = listOf(
            valid.replace("\"nextAvatarChangeAt\":null,", ""),
            valid.replace("\"avatar\":$AVATAR,", ""),
            valid.replace("\"works\":3", "\"works\":\"3\""),
            valid.replace("\"following\":false,", ""),
            valid.replace("\"bio\":\"\"", "\"bio\":null"),
            valid.replace("\"likes\":\"friends\"", "\"likes\":1"),
        )
        for (body in broken) assertSanitized { PublicApiDtoCodec.decodeAuthor(body) }
    }

    @Test
    fun workCoverSourceDistinguishesAbsenceFromNull() {
        assertEquals(WorkCoverSource.Unstated, PublicApiDtoCodec.decodeWork(work(cover = null)).coverSrc)
        assertEquals(WorkCoverSource.None, PublicApiDtoCodec.decodeWork(work(cover = "null")).coverSrc)
        assertEquals(
            WorkCoverSource.Source(PUBLISHING_DISPLAY),
            PublicApiDtoCodec.decodeWork(work(cover = "\"$PUBLISHING_DISPLAY\"")).coverSrc,
        )
        assertSanitized { PublicApiDtoCodec.decodeWork(work(cover = "5")) }
        // Snapshots are written with the default Json, which omits the unstated default.
        for (cover in listOf(null, "null", "\"$PUBLISHING_DISPLAY\"")) {
            val decoded = PublicApiDtoCodec.decodeWork(work(cover = cover))
            val written = Json.encodeToString(UserWork.serializer(), decoded)
            assertEquals(decoded, PublicApiDtoCodec.decodeWith(written, UserWork.serializer()))
        }
    }

    @Test
    fun worksReadMediaAuthorshipAndUnfamiliarValues() {
        val work = PublicApiDtoCodec.decodeWork(work())
        assertEquals(WORK_ID, work.id)
        assertEquals("", work.title)
        assertEquals(listOf(WorkMediaKind.LIVE, WorkMediaKind.UNKNOWN, null), work.media.map { it.kind })
        assertEquals(PUBLISHING_MOTION, work.media.first().motionSrc)
        assertEquals("/api/community/media/$USER_MEDIA", work.media.last().src)
        assertEquals(FeedFit.COVER, work.media.first().feed?.fit)
        assertEquals(WorkAuthorshipKind.COPY_PRACTICE, work.authorship?.kind)
        assertEquals("兰亭序", work.authorship?.referenceTitle)
        assertNull(work.authorship?.sourceNote)
        assertNull(work.editedAt)
        assertEquals("2026-11-30T08:00:00Z", work.firstPublishedAt)

        val future = PublicApiDtoCodec.decodeWork(work().replace("\"copy_practice\"", "\"commission\""))
        assertEquals(WorkAuthorshipKind.UNKNOWN, future.authorship?.kind)

        val broken = listOf(
            work().replace("\"text\":\"正文\",", ""),
            work().replace("\"version\":4", "\"version\":4.5"),
            work().replace("\"available\":true", "\"available\":\"true\""),
            work().replace("\"firstPublishedAt\":\"2026-11-30T08:00:00Z\",", ""),
        )
        for (body in broken) assertSanitized { PublicApiDtoCodec.decodeWork(body) }
    }

    @Test
    fun listPagesReadWorksCardsAndPeople() {
        val works = PublicApiDtoCodec.decodeAuthorWorks(
            """{"items":[${work()},${work(cover = "null")}],"total":14,"page":2,"pageSize":12}""",
        )
        assertEquals(listOf(WorkCoverSource.Source(PUBLISHING_DISPLAY), WorkCoverSource.None), works.items.map { it.coverSrc })
        assertEquals(14, works.total)

        val favorites = PublicApiDtoCodec.decodeContentCollection(
            """{"items":[${card()},${card(type = "future", kind = "\"seal\"")}],"total":2,"page":1,
               "pageSize":9007199254740991,"filters":{"kind":"all"}}""",
        )
        assertEquals(listOf(ContentTargetType.CATALOG, ContentTargetType.UNKNOWN), favorites.items.map { it.target.type })
        assertEquals(ContentKind.UNKNOWN, favorites.items.last().kind)
        assertEquals(9_007_199_254_740_991L, favorites.pageSize)

        val people = PublicApiDtoCodec.decodeAuthorPeople(
            """{"items":[{"id":"$AUTHOR_ID","handle":"h","displayName":"名","avatar":null,"follows":true},
               {"id":"$AUTHOR_ID","handle":"h2","displayName":"","avatar":$AVATAR,"studioName":"斋"}],
               "total":2,"page":1,"pageSize":20}""",
        )
        assertEquals(listOf(null, "斋"), people.items.map { it.studioName })
        assertNull(people.items.first().avatar)
        assertSanitized { PublicApiDtoCodec.decodeAuthorPeople("""{"items":[{"id":"x","handle":"h","displayName":"n"}],"total":1,"page":1,"pageSize":20}""") }
    }

    @Test
    fun contentStateAndProductAccessReadStrictlyWithUnknownStandings() {
        val state = PublicApiDtoCodec.decodeContentState(
            """{"favorite":false,"liked":false,"favoriteCount":12,"likeCount":3,"commentCount":0,"bookmarked":null}""",
        )
        assertEquals(12L, state.favoriteCount)
        assertSanitized { PublicApiDtoCodec.decodeContentState("""{"favorite":false,"liked":false,"favoriteCount":1,"commentCount":0}""") }

        val access = PublicApiDtoCodec.decodeProductAccess("""{"mode":"closed_beta","access":"sign_in_required"}""")
        assertEquals(ProductAccess(ProductAccessMode.CLOSED_BETA, ProductAccessStanding.SIGN_IN_REQUIRED), access)
        val future = PublicApiDtoCodec.decodeProductAccess("""{"mode":"open","access":"waitlisted","extra":1}""")
        assertEquals(ProductAccess(ProductAccessMode.UNKNOWN, ProductAccessStanding.UNKNOWN), future)
        assertSanitized { PublicApiDtoCodec.decodeProductAccess("""{"mode":"public"}""") }
        assertSanitized { PublicApiDtoCodec.decodeProductAccess("""{"mode":null,"access":"granted"}""") }
    }

    private fun assertSanitized(decode: () -> Unit) {
        val error = assertFailsWith<InvalidPublicApiPayload>(block = decode)
        assertNull(error.cause)
    }
}

private val AUTHOR_ID = "user-" + "0123456789abcdef".repeat(2)
private val WORK_ID = "work-" + "fedcba9876543210".repeat(2)
private val USER_MEDIA = "user-media-" + "a".repeat(32)
private val MEDIA_ITEM = "media-item-" + "b".repeat(32)
private val PUBLISHING_DISPLAY = "/api/community/publishing/media/$MEDIA_ITEM/display/base"
private val PUBLISHING_MOTION = "/api/community/publishing/media/$MEDIA_ITEM/motion/base"

private val AVATAR = """
    {"id":"$USER_MEDIA","src":"/api/community/media/$USER_MEDIA","width":512,"height":512,
     "renditions":[{"src":"/api/community/media/$USER_MEDIA/avatar-128","width":128,"height":128,"contentType":"image/webp"},
                   {"src":"https://media.example.test/a512.webp","width":512,"height":512,"contentType":"image/avif"}]}
""".trimIndent().replace("\n", "")

private fun author(): String = """
    {"id":"$AUTHOR_ID","handle":"moya","displayName":"墨","bio":"","avatar":$AVATAR,"background":null,
     "isOwner":false,"following":false,"ipLocation":null,"studioName":"墨斋","studioNameSuffix":"斋",
     "privacy":{"following":"public","followers":"public","favorites":"private","likes":"friends"},
     "totals":{"works":3,"following":2,"followers":0,"favorites":null,"likes":null},
     "nextAvatarChangeAt":null,"future":{"x":[1]}}
""".trimIndent()

/** A third-party work; [cover] is the raw coverSrc JSON value, or null to leave the field out. */
private fun work(cover: String? = "\"$PUBLISHING_DISPLAY\""): String = """
    {"id":"$WORK_ID","authorId":"$AUTHOR_ID","authorName":"墨","title":"","text":"正文",
     "media":[{"id":"$MEDIA_ITEM","src":"$PUBLISHING_DISPLAY","width":600,"height":800,"kind":"live",
               "motionSrc":"$PUBLISHING_MOTION","hasAudio":true,"placeholderColor":"#aabbcc",
               "feed":{"fit":"cover","y":0.5},
               "renditions":[{"src":"/api/community/publishing/media/$MEDIA_ITEM/thumb/base","width":300,"height":400,
                              "contentType":"image/webp"}]},
              {"id":"$MEDIA_ITEM","src":"https://media.example.test/w.webp","width":10,"height":10,"kind":"panorama"},
              {"id":"$USER_MEDIA","src":"/api/community/media/$USER_MEDIA","width":10,"height":10}],
     "firstPublishedAt":"2026-11-30T08:00:00Z","version":4,"canEdit":false,"available":true,"editedAt":null,
     "authorship":{"kind":"copy_practice","referenceTitle":"兰亭序","sourceNote":null},
     "coverMediaId":"$MEDIA_ITEM",${if (cover == null) "" else "\"coverSrc\":$cover,"}
     "coverFeed":{"fit":"contain"},"visibility":"public","publiclyVisible":true}
""".trimIndent()
