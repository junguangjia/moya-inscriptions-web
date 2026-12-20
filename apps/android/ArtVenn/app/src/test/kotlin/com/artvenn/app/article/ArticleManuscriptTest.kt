package com.artvenn.app.article

import com.artvenn.model.ArticleDraft
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleManuscriptTest {
    private val link = "https://example.test/ink?part=2#stone"
    private val item = "media-item-" + "a".repeat(32)
    private fun line(vararg runs: Ink) = ArticleBlock.blank().withRuns(runs.toList())
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun roundTrip(copy: ArticleCopy): ArticleCopy =
        Json.decodeFromString(ArticleCopy.serializer(), Json.encodeToString(ArticleCopy.serializer(), copy))

    @Test fun selectedFormattingUsesUtf16OffsetsAcrossRunsWithoutFlatteningStylesOrLinks() {
        val middle = Ink("𠀀墨", json("""{"italic":true,"textColor":"brown"}"""), link)
        val block = line(Ink("刻"), middle, Ink("拓"))
        val marked = block.format(0, 3) { it.toggle("bold", true) }
        assertEquals("刻𠀀墨拓", marked.text)
        assertEquals(listOf("刻", "𠀀", "墨", "拓"), marked.runs.map { it.text })
        assertEquals(listOf(true, true, false, false), marked.runs.map { it.has("bold") })
        assertEquals(middle.copy(text = "𠀀").toggle("bold", true), marked.runs[1])
        assertEquals(middle.copy(text = "墨"), marked.runs[2])
        assertEquals(block, marked.format(0, 3) { it.toggle("bold", false) })
        assertTrue(ArticleCopy().rearrange(listOf(marked)).valid())
        val whole = block.format(1, 3) { it.toggle("underline", true) }
        assertEquals(whole, block.format(1, 2) { it.toggle("underline", true) })
        assertEquals(whole, block.format(2, 3) { it.toggle("underline", true) })
        assertEquals(block, block.format(2, 2) { it.toggle("underline", true) })
    }

    @Test fun imeAnchorsRepeatedTextAtTheInsertionAndDeletionCursor() {
        val plain = Ink("甲")
        val italic = plain.toggle("italic", true)
        val bold = plain.toggle("bold", true)
        val old = line(plain, italic)
        val inserted = old.replace("甲甲甲", 2, bold)
        assertEquals(listOf(plain, bold, italic), inserted.runs)
        assertEquals(old, inserted.replace("甲甲", 1))
        assertEquals(listOf(bold, plain, italic), old.replace("甲甲甲", 1, bold).runs)
        assertEquals(listOf(plain, italic, bold), old.replace("甲甲甲", 3, bold).runs)
    }

    @Test fun imeDoesNotSplitSupplementaryCharactersWithASharedHighOrLowSurrogate() {
        val typing = Ink("").toggle("underline", true)
        for ((old, replacement) in listOf("😀" to "😁", "\uD840\uDC00" to "\uD841\uDC00")) {
            val changed = line(Ink("甲" + old + "乙")).replace("甲" + replacement + "乙", 3, typing)
            assertEquals(listOf(Ink("甲"), typing.copy(text = replacement), Ink("乙")), changed.runs)
            assertTrue(ArticleCopy().rearrange(listOf(changed)).valid())
        }
        val inserted = line(Ink("𠀀𠀀")).replace("𠀀𠀀𠀀", 4, typing)
        assertEquals(listOf(Ink("𠀀"), typing.copy(text = "𠀀"), Ink("𠀀")), inserted.runs)
    }

    @Test fun linksExtendOnlyInsideTheirExistingBoundaries() {
        val linked = Ink("石刻", href = link)
        val block = line(linked)
        assertEquals(listOf(linked.copy(text = "石上刻")), block.replace("石上刻", 2).runs)
        assertEquals(listOf(Ink("古"), linked), block.replace("古石刻", 1).runs)
        assertEquals(listOf(linked, Ink("记")), block.replace("石刻记", 3).runs)
        assertTrue(safeArticleLink(link))
        for (unsafe in listOf("javascript:alert(1)", "file:///tmp/image", "http:///missing", "https://name@example.test", "https://example.test/a b")) {
            assertFalse(safeArticleLink(unsafe))
            val copy = ArticleCopy().rearrange(listOf(line(linked.copy(href = unsafe))))
            assertFalse(copy.supported)
            assertFalse(copy.valid())
        }
    }

    @Test fun cloudMetadataCanonicalLinksAndLayoutSurviveNativeStorageAndEdits() {
        val rich = ArticleBlock(json(
            """{"id":"p","type":"numberedListItem","props":{"start":4,"textAlignment":"justify","lineSpacing":"relaxed"},
                "children":[],"content":[{"type":"link","href":"$link","content":[
                {"type":"text","text":"上","styles":{"bold":true}},
                {"type":"text","text":"下","styles":{"underline":true,"backgroundColor":"gray"}}]}]}""",
        ))
        val remote = ArticleDraft(
            id = "article-" + "a".repeat(32), ownerId = "user-" + "a".repeat(32), version = 7,
            title = "题记", coverRefId = null, document = ArticleCopy().rearrange(listOf(rich)).document,
            status = "draft", publicVersion = 2, updatedAt = "2026-12-01T10:00:00Z", fingerprint = "b".repeat(64),
        )
        val copy = remote.asCopy()
        assertFalse(copy.modified)
        assertEquals(remote.id, copy.remote)
        assertEquals(remote.version, copy.version)
        assertEquals(remote.fingerprint, copy.fingerprint)
        assertEquals(remote.status, copy.status)
        assertTrue(copy.supported)
        assertEquals(copy, roundTrip(copy))
        assertEquals(remote.document, copy.update(rich.withRuns(rich.runs)).document)
        val heading = rich.style("heading")
        assertEquals(JsonPrimitive(2), heading.props["level"])
        assertNull(heading.props["start"])
        assertEquals("justify", heading.prop("textAlignment"))
        assertEquals("relaxed", heading.prop("lineSpacing"))
        assertEquals(rich.runs, heading.runs)
        assertNull(heading.style("paragraph").props["level"])
        assertTrue(copy.update(heading).valid())
        assertTrue(copy.rearrange(listOf(ArticleBlock.blank("heading"))).valid())
    }

    @Test fun complexValidDraftsRemainIntactAndAreEditableNatively() {
        val nested = ArticleBlock(json(
            """{"id":"top","type":"bulletListItem","props":{},"content":[],"children":[
                {"id":"inner","type":"numberedListItem","props":{"start":3},"content":[],"children":[]}]}""",
        ))
        val seed = ArticleCopy()
        val image = seed.insert(seed.blocks.single().id, item)
        val picture = image.blocks.single { it.ref != null }
        val crop = json("""{"cropX":0.1,"cropY":0,"cropWidth":0.8,"cropHeight":1}""")
        val cropped = image.update(ArticleBlock(JsonObject(picture.raw + ("props" to JsonObject(picture.props + crop)))))
        val group = ArticleBlock(json("""{"id":"grid","type":"imageGallery","props":{"groupId":"g"},"children":[]}"""))
        val galleries = json("""{"g":{"referenceIds":["${picture.ref}"]}}""")
        val gallery = image.rearrange(listOf(group)).let { it.copy(document = JsonObject(it.document + ("galleries" to galleries))) }
        val afterRemoval = gallery.rearrange(image.blocks + group).remove(picture)
        assertEquals(item, afterRemoval.image(afterRemoval.cover))
        assertTrue(afterRemoval.valid())
        val catalog = ArticleBlock(json("""{"id":"record","type":"catalogReference","props":{"catalogId":"catalog-1"},"children":[]}"""))
        assertTrue(cropped.supported && cropped.valid())
        assertEquals(0.8, roundTrip(cropped).blocks.first { it.ref != null }.crop!!.width, 0.0)
        for (copy in listOf(seed.rearrange(listOf(nested)), gallery, seed.rearrange(listOf(catalog)))) {
            assertTrue(copy.valid())
            assertTrue(copy.supported && copy.recoverable())
            assertEquals(copy.document, roundTrip(copy).document)
        }
    }

    @Test fun managedImagesKeepTheCoverIndependentOfTheFinalBodyUse() {
        val seed = ArticleCopy()
        val first = seed.insert(seed.blocks.single().id, item)
        assertEquals(listOf("paragraph", "managedImage", "paragraph"), first.blocks.map { it.kind })
        val photo = first.blocks[1]
        assertEquals(photo.ref, first.cover)
        assertEquals(item, first.image(first.cover))
        val captioned = first.update(photo.withProp("caption", "题记").withProp("alt", "石刻"))
        val edited = captioned.insert(photo.id, "media-item-" + "b".repeat(32))
        val second = edited.blocks[2]
        assertNotEquals(photo.ref, second.ref)
        assertEquals(photo.ref, edited.cover)
        assertEquals("题记", edited.blocks[1].prop("caption"))
        assertEquals("石刻", edited.blocks[1].prop("alt"))
        assertTrue(edited.valid() && edited.supported)
        assertEquals(edited, roundTrip(edited))
        assertEquals(captioned, edited.remove(second))
        val duplicate = ArticleBlock.blank("managedImage", photo.ref)
        val shared = first.rearrange(first.blocks + duplicate).remove(photo)
        assertEquals(item, shared.image(shared.cover))
        val removed = shared.remove(duplicate)
        assertEquals(photo.ref, removed.cover)
        assertEquals(item, removed.image(removed.cover))
        val withoutCover = shared.copy(cover = null).remove(duplicate)
        assertTrue(withoutCover.refs.isEmpty())
        assertTrue(removed.valid())
    }

    @Test fun documentLimitsUseCodePointsAndRejectMissingReferencesAndDuplicateIds() {
        val seed = ArticleCopy()
        assertTrue(seed.valid())
        assertTrue(seed.copy(title = "𠀀".repeat(120)).valid())
        assertFalse(seed.copy(title = "𠀀".repeat(121)).valid())
        assertFalse(seed.copy(cover = "missing").valid())
        assertFalse(seed.rearrange(listOf(ArticleBlock.blank("managedImage", "missing"))).valid())
        val block = line(Ink("𠀀".repeat(40_000)))
        assertTrue(seed.rearrange(listOf(block)).valid())
        assertFalse(seed.rearrange(listOf(block, line(Ink("一")))).valid())
        assertFalse(seed.rearrange(seed.blocks + seed.blocks).valid())
        assertFalse(seed.rearrange(listOf(line(Ink("\uD800")))).valid())
        val divider = seed.insert(seed.blocks.single().id, divider = true)
        assertEquals(listOf("paragraph", "divider", "paragraph"), divider.blocks.map { it.kind })
        val blank = seed.remove(seed.blocks.single()).blocks.single()
        assertTrue(blank.textual)
        assertEquals(JsonArray(emptyList()), blank.raw["content"])
    }
}
