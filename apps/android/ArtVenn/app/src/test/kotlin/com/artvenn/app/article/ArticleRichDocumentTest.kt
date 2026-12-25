package com.artvenn.app.article

import com.artvenn.model.PublishingCrop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleRichDocumentTest {
    private val href = "https://例子.test/拓片?年=甲子"
    private fun item(i: Int) = "media-item-" + i.toString(16).padStart(32, '0')
    private fun list(text: String) = ArticleBlock.blank("bulletListItem").withRuns(listOf(Ink(text)))
    private fun roundTrip(copy: ArticleCopy): ArticleCopy =
        Json.decodeFromString(ArticleCopy.serializer(), Json.encodeToString(ArticleCopy.serializer(), copy))

    @Test fun mixedListsKeepStableIdsAndUneditedBranchesThroughIndentReorderAndOutdent() {
        val top = list("甲")
        val second = list("乙").style("numberedListItem").number("start", 8)
        val child = list("丙")
        val nested = list("丁")
        val tail = list("戊")
        val seed = ArticleCopy().rearrange(listOf(top, second, child, nested, tail))
        val grouped = seed.indent(second.id).indent(child.id).indent(nested.id)
        val deep = grouped.indent(nested.id)
        assertEquals(listOf(0, 1, 1, 2, 0), deep.flat.map { it.depth })
        assertEquals(child.id, deep.row(nested.id)!!.parentId)
        assertFalse(deep.canStyle(child.id, "paragraph"))
        assertFalse(deep.canStyle(top.id, "quote"))
        assertFalse(deep.canStyle(nested.id, "heading"))
        assertFalse(deep.canIndent(child.id))
        assertEquals(deep, deep.indent(child.id))
        assertEquals(grouped.document, deep.outdent(nested.id).document)
        assertEquals(seed.flat.map { it.id }, grouped.outdent(second.id).flat.map { it.id })
        val moved = deep.move(child.id, -1)
        assertEquals(listOf("甲", "丙", "丁", "乙", "戊"), moved.flat.map { it.text })
        assertEquals(child.id, moved.row(nested.id)!!.parentId)
        assertTrue(moved.canMove(child.id, 1))
        assertFalse(moved.canMove(nested.id, -1))
        assertEquals(deep, moved.move(child.id, 1))
        assertEquals(tail.raw, moved.blocks.last().raw)
        val edited = deep.update(deep.row(nested.id)!!.replace("丁𠀀", 3))
        val changed = edited.update(deep.blocks.first().replace("甲乙", 2))
        assertEquals("丁𠀀", changed.row(nested.id)!!.text)
        assertEquals("8", changed.row(second.id)!!.prop("start"))
        assertTrue(changed.recoverable() && changed.valid())
        assertEquals(changed, roundTrip(changed))
        val removed = changed.remove(child)
        assertEquals(top.id, removed.row(nested.id)!!.parentId)
        assertEquals("丁𠀀", removed.row(nested.id)!!.text)
        assertTrue(removed.valid())
        val divider = removed.insert(nested.id, divider = true)
        assertEquals(listOf("bulletListItem", "divider", "bulletListItem"), divider.blocks.map { it.kind })
        assertEquals(removed.flat.map { it.id }, divider.flat.filter { it.kind != "divider" }.map { it.id })
    }

    @Test fun nestedSplitAndBackspaceRespectSiblingBoundariesLayoutAndStyles() {
        val top = list("父")
        val ink = Ink("𠀀石", href = href).toggle("bold", true)
            .color("textColor", "brown").color("backgroundColor", "red")
        val row = list("子").style("numberedListItem").number("start", 100)
            .withProp("lineSpacing", "compact").withProp("textAlignment", "center").withRuns(listOf(ink))
        val seed = ArticleCopy().rearrange(listOf(top, row)).indent(row.id)
        val current = seed.flat.last()
        assertTrue(seed.supported && seed.valid())
        assertEquals(seed, seed.mergePrevious(current))
        assertEquals(seed, seed.split(current, 1))
        val split = seed.split(current, 2)
        assertEquals(listOf("父", "𠀀", "石"), split.flat.map { it.text })
        val following = split.flat.last()
        assertEquals(top.id, following.parentId)
        assertEquals("numberedListItem", following.kind)
        assertEquals("center", following.prop("textAlignment"))
        assertEquals("compact", following.prop("lineSpacing"))
        assertNull(following.prop("start"))
        assertEquals("brown", following.runs.single().color("textColor"))
        assertEquals(href, following.runs.single().href)
        assertEquals(seed, split.mergePrevious(following))
        val unmarked = current.format(0, 1) { it.color("backgroundColor", "default") }
        assertEquals(listOf("default", "red"), unmarked.runs.map { it.color("backgroundColor") })
        assertTrue(unmarked.runs.all { it.href == href && it.has("bold") })
        assertTrue(seed.update(unmarked).valid())
        assertFalse(safeArticleLink("https://name@例子.test"))
        assertEquals(href, current.replace("题记", 2).runs.single().href)
    }

    @Test fun mergingListParentsKeepsChildrenAndUnsafeMergeLeavesDocumentUntouched() {
        val parent = list("甲")
        val next = list("乙")
        val child = list("丙")
        val seed = ArticleCopy().rearrange(listOf(parent, next, child)).indent(child.id)
        val merged = seed.mergePrevious(seed.blocks.last())
        assertEquals(listOf("甲乙", "丙"), merged.flat.map { it.text })
        assertEquals(parent.id, merged.row(child.id)!!.parentId)
        val unsafe = seed.update(parent.style("paragraph"))
        assertEquals(unsafe, unsafe.mergePrevious(unsafe.blocks.last()))
        assertTrue(merged.valid() && unsafe.valid())
    }

    @Test fun mixedGalleryEditsShareMediaWithFiguresAndForkSharedGroupsOnlyOnChange() {
        val seed = ArticleCopy()
        val first = seed.addToGallery(seed.blocks.single().id, item(1), uploaded = true)
        val group = first.blocks[1]
        val a = first.members(group).single()
        assertEquals(a, first.cover)
        assertEquals(setOf(a), first.temporaryImages)
        assertEquals(first, first.addToGallery(group.id, item(1)))
        val mixed = first.addCatalogToGallery(group.id, "catalog-1", "photo-2")
        val b = mixed.members(group).last()
        assertEquals("catalog-1", mixed.catalog(b))
        assertEquals("photo-2", mixed.media(b))
        assertNull(mixed.image(b))
        val reordered = mixed.moveMember(group, b, -1)
        assertEquals(group.groupId, reordered.blocks[1].groupId)
        assertEquals(listOf(b, a), reordered.members(group))
        assertEquals(mixed, reordered.moveMember(group, b, 1))
        val other = ArticleBlock.blank("imageGallery").withProp("groupId", group.groupId!!)
        val shared = mixed.insertAfter(group.id, other)
        val changed = shared.moveMember(other, b, -1)
        assertNotEquals(group.groupId, changed.row(other.id)!!.groupId)
        assertEquals(listOf(a, b), changed.members(group))
        assertEquals(listOf(b, a), changed.members(changed.row(other.id)!!))
        val single = changed.removeMember(other, b)
        assertEquals("photo-2", single.media(b))
        val original = single.removeMember(other, a)
        assertEquals(mixed, original)
        val figure = original.insertCatalog(group.id, "catalog-1", "photo-2")
        assertEquals(b, figure.blocks[2].ref)
        assertEquals(2, figure.refs.size)
        val record = figure.insertCatalog(group.id, "catalog-1")
        assertEquals("catalog-1", record.blocks[2].catalogId)
        val removed = record.remove(group)
        assertEquals(a, removed.cover)
        assertEquals(setOf(a), removed.temporaryImages)
        assertEquals(setOf(a, b), removed.refs.keys)
        val detached = record.copy(cover = null).remove(group)
        assertTrue(detached.temporaryImages.isEmpty())
        assertEquals(setOf(b), detached.refs.keys)
        assertTrue(removed.galleries.isEmpty())
        assertTrue(removed.valid() && removed.supported)
        assertEquals(removed, roundTrip(removed))
    }

    @Test fun catalogFigureMetadataAndInactiveAttachmentsSurviveUnrelatedEditsAndRetrySnapshots() {
        val blank = ArticleCopy()
        val start = blank.blocks.single().id
        val added = blank.insertCatalog(start, "catalog-1", "photo-1")
        val image = added.blocks[1]
        val crop = PublishingCrop(0.1, 0.25, 0.8, 0.75)
        val edited = added.update(image.withCrop(crop).number("displayWidth", 0.5)
            .withProp("caption", "临摹").withProp("alt", "石壁一隅"))
        assertEquals(crop, edited.blocks[1].crop)
        val cleared = edited.blocks[1].withoutCrop().withoutProp("displayWidth")
        assertNull(cleared.crop)
        assertEquals("临摹", cleared.prop("caption"))
        assertEquals("石壁一隅", cleared.prop("alt"))
        assertTrue(edited.update(cleared).valid())
        val hidden = edited.addToGallery(start, item(7)).let { it.rearrange(edited.blocks) }
        val saved = hidden.copy(saving = SaveAttempt(hidden.saveId, hidden.title, hidden.document, hidden.cover))
        val external = saved.insert(start, item(8))
        val after = external.remove(external.blocks[1]).update(blank.blocks.single().replace("山石", 2))
        assertEquals(hidden.galleries, after.galleries)
        assertEquals(hidden.refs, after.refs)
        assertEquals(hidden.cover, after.cover)
        assertEquals(hidden.blocks[1].raw, after.blocks[1].raw)
        assertEquals(hidden.document, after.saving!!.document)
        assertEquals(after, roundTrip(after))
        assertTrue(after.valid() && after.recoverable())
    }

    @Test fun limitsRejectWholeEditsWithoutCreatingInvisibleAssetsOrTruncatingText() {
        val seed = ArticleCopy()
        val start = seed.blocks.single().id
        val refs = (1..60).fold(seed) { copy, i -> copy.insert(start, item(i)) }
        assertEquals(60, refs.refs.size)
        assertEquals(refs, refs.insert(start, item(61), uploaded = true))
        assertEquals(refs, refs.addToGallery(start, item(62), uploaded = true))
        assertTrue(refs.insert(start, item(1)).valid())
        val catalogs = (1..30).fold(seed) { copy, i -> copy.insertCatalog(start, "catalog-$i") }
        assertEquals(30, catalogs.catalogIds.size)
        assertEquals(catalogs, catalogs.insertCatalog(start, "catalog-31"))
        assertEquals(catalogs, catalogs.addCatalogToGallery(start, "catalog-31", "photo-1"))
        assertTrue(catalogs.insertCatalog(start, "catalog-30", "photo-1").valid())
        val first = seed.addToGallery(start, item(1))
        val gallery = first.blocks[1]
        val filled = (2..20).fold(first) { copy, i -> copy.addToGallery(gallery.id, item(i)) }
        assertEquals(filled, filled.addToGallery(gallery.id, item(21)))
        val another = filled.addToGallery(gallery.id, item(21), newGroup = true)
        assertEquals(2, another.galleries.size)
        assertTrue(another.valid())
        val rows = List(399) { list("字") }
        val almost = seed.rearrange(rows).indent(rows.last().id)
        val full = almost.insert(rows.last().id, item(13))
        assertEquals(400, full.flat.size)
        assertTrue(full.valid())
        assertEquals(full, full.insert(rows.first().id, divider = true))
        assertEquals(full, full.split(rows.first(), 0))
        assertEquals(full, full.addToGallery(rows.first().id, item(14)))
    }

    @Test fun recoverLocalOverLimitTypingButNeverCoerceFutureOrMalformedDocuments() {
        val seed = ArticleCopy().rearrange(listOf(list("文".repeat(40_001))))
        assertTrue(roundTrip(seed).recoverable())
        assertFalse(seed.valid())
        val row = seed.blocks.single()
        val unknown = row.copy(raw = JsonObject(row.raw + ("type" to JsonPrimitive("future"))))
        assertFalse(seed.rearrange(listOf(unknown)).recoverable())
        assertFalse(seed.copy(document = JsonObject(seed.document + ("version" to JsonPrimitive(2)))).recoverable())
        assertFalse(seed.copy(status = "future").recoverable())
        assertFalse(seed.copy(cover = "missing").recoverable())
        assertFalse(seed.copy(saving = SaveAttempt(articleId(), "", seed.document, null)).recoverable())
        assertFalse(seed.rearrange(listOf(row, row)).recoverable())
    }
}
