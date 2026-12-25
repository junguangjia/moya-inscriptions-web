package com.artvenn.reading.social

import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.ListPrivacy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Settings drafts (r7 B29, B30). 列表隐私 follows the logic of
 * apps/web/features/authors/profile-settings.test.tsx: "keeps privacy drafts within settings but
 * guards exiting the root", "saves only the submitted privacy and clears its exit guard after
 * confirmation", "holds navigation and duplicate submission while saving; failure retains the
 * draft" and "ignores a privacy write from a discarded account generation" (navigation and
 * history are UI cases). 编辑资料 ports apps/web/features/authors/profile-editor.test.tsx: "adds
 * and reopens a custom two-character suffix without guessing its split", "preserves legacy text
 * on unrelated changes, even after opening its editor", "clears a legacy studio only through an
 * explicit action", "replaces a legacy value with a chosen suffix and clears a paired value",
 * "does not submit a populated name with a blank custom suffix and associates the error" and
 * "permits an empty optional name even when the custom suffix is blank". Its surrogate-pair
 * truncation case belongs to the 斋号 field rules (account package).
 */
class SettingsDraftsTest {
    private val account = "user-" + "a".repeat(32)
    private val otherAccount = "user-" + "b".repeat(32)
    private val profilePrivacy = AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PRIVATE)

    /** The 斋号 pair rule as the Web states it, standing in for the account package's composer. */
    private val composer = StudioNameComposer { name, suffix ->
        val base = name.trim()
        val ending = suffix.trim()
        fun points(value: String) = value.codePointCount(0, value.length)
        when {
            base.isEmpty() -> ProfileStudioFields("", "")
            points(base) in 1..5 && points(ending) in 1..2 -> ProfileStudioFields(base + ending, ending)
            else -> null
        }
    }

    // "keeps privacy drafts within settings but guards exiting the root"
    @Test
    fun keepsThePrivacyDraftAndReportsItDirty() {
        val opened = PrivacyDraft.open(account, profilePrivacy)
        assertFalse(opened.dirty)
        assertEquals(PrivacyStatus.NONE, opened.status)
        assertFalse(opened.canSave)
        val edited = opened.choose(PrivacyList.FAVORITES, ListPrivacy.PRIVATE)
        assertTrue(edited.dirty)
        assertEquals(PrivacyStatus.UNSAVED, edited.status)
        assertEquals(ListPrivacy.PRIVATE, edited.value(PrivacyList.FAVORITES))
        assertTrue(edited.canSave)
        // Choosing the saved value again is clean.
        assertFalse(edited.choose(PrivacyList.FAVORITES, ListPrivacy.PUBLIC).dirty)
    }

    // "saves only the submitted privacy and clears its exit guard after confirmation"
    @Test
    fun savesAllFourSubmittedValues() {
        val edited = PrivacyDraft.open(account, profilePrivacy).choose(PrivacyList.FAVORITES, ListPrivacy.PRIVATE)
        val (saving, ticket) = assertNotNull(edited.beginSave())
        assertEquals(account, ticket.accountId)
        assertEquals(profilePrivacy.copy(favorites = ListPrivacy.PRIVATE), ticket.privacy)
        assertTrue(saving.saving)
        val saved = saving.completed(ticket)
        assertFalse(saved.dirty)
        assertFalse(saved.saving)
        assertEquals(PrivacyStatus.SAVED, saved.status)
        assertEquals(ticket.privacy, saved.saved)
    }

    // "holds navigation and duplicate submission while saving; failure retains the draft"
    @Test
    fun holdsDuplicateSubmissionAndKeepsTheDraftOnFailure() {
        val edited = PrivacyDraft.open(account, profilePrivacy).choose(PrivacyList.FAVORITES, ListPrivacy.PRIVATE)
        val (saving, ticket) = assertNotNull(edited.beginSave())
        assertNull(saving.beginSave())
        assertFalse(saving.canSave)
        assertSame(saving, saving.choose(PrivacyList.LIKES, ListPrivacy.PUBLIC))
        val failure = IllegalStateException("保存失败")
        val failed = saving.completed(ticket, failure)
        assertFalse(failed.saving)
        assertSame(failure, failed.failure)
        assertEquals(ListPrivacy.PRIVATE, failed.value(PrivacyList.FAVORITES))
        assertTrue(failed.dirty)
        assertTrue(failed.canSave)
    }

    // "ignores a privacy write from a discarded account generation"
    @Test
    fun ignoresASaveFromADiscardedDraft() {
        val (_, ticket) = assertNotNull(PrivacyDraft.open(account, profilePrivacy).choose(PrivacyList.FAVORITES, ListPrivacy.PRIVATE).beginSave())
        PrivacyDraft.open(otherAccount, null)
        val reopened = PrivacyDraft.open(account, profilePrivacy)
        assertFalse(reopened.accepts(ticket))
        val after = reopened.completed(ticket)
        assertSame(reopened, after)
        assertEquals(ListPrivacy.PUBLIC, after.value(PrivacyList.FAVORITES))
        // A guest has nothing to save.
        assertNull(PrivacyDraft.open(null, null).choose(PrivacyList.LIKES, ListPrivacy.PUBLIC).beginSave())
    }

    // The Web's default without privacy is every list private; an unfamiliar value never reads as public.
    @Test
    fun opensWithPrivateDefaultsAndNeverChoosesUnknown() {
        val defaults = PrivacyDraft.open(account, null)
        assertEquals(PrivacyDraft.DEFAULT, defaults.draft)
        val unknown = PrivacyDraft.open(account, profilePrivacy.copy(followers = ListPrivacy.UNKNOWN))
        assertEquals(ListPrivacy.PRIVATE, unknown.value(PrivacyList.FOLLOWERS))
        assertFalse(unknown.dirty)
        assertSame(unknown, unknown.choose(PrivacyList.FOLLOWERS, ListPrivacy.UNKNOWN))
    }

    private fun ProfileEditorDraft.ready(): ProfileSubmission.Ready = assertIs(submission(composer))

    // "adds and reopens a custom two-character suffix without guessing its split"
    @Test
    fun opensACustomSuffixWithoutGuessingItsSplit() {
        val editor = ProfileEditorDraft.open("访碑者", "", "听雨书屋", "书屋")
        assertEquals("听雨", editor.studioName)
        assertEquals("书屋", editor.studioSuffix)
        assertFalse(editor.legacyStudio)
        assertTrue(editor.editingStudio)
        val ready = editor.withStudio("😀山水听雨", "书屋").ready()
        assertEquals(ProfileStudioFields("😀山水听雨书屋", "书屋"), ready.studio)
    }

    // "preserves legacy text on unrelated changes, even after opening its editor"
    @Test
    fun preservesAnUntouchedLegacyStudioName() {
        val legacy = ProfileEditorDraft.open("访碑者", "", "旧有六字斋号", null)
        assertTrue(legacy.legacyStudio)
        assertFalse(legacy.editingStudio)
        assertTrue(legacy.showsClearStudio)
        val opened = legacy.openStudioEditor()
        assertTrue(opened.showsLegacyNotice)
        // 保存 stays disabled: opening the field is no change.
        assertFalse(opened.dirty)
        val ready = opened.withBio("新的介绍").ready()
        assertNull(ready.studio)
        assertFalse(opened.shouldWriteStudio)
        assertEquals("新的介绍", ready.bio)
    }

    // "clears a legacy studio only through an explicit action"
    @Test
    fun clearsALegacyStudioOnlyExplicitly() {
        val cleared = ProfileEditorDraft.open("访碑者", "", "旧有斋号", null).clearStudio()
        assertTrue(cleared.studioTouched)
        assertTrue(cleared.dirty)
        assertFalse(cleared.showsClearStudio)
        assertEquals(ProfileStudioFields("", ""), cleared.ready().studio)
    }

    // "replaces a legacy value with a chosen suffix and clears a paired value"
    @Test
    fun replacesALegacyValueAndClearsAPairedValue() {
        var editor = ProfileEditorDraft.open("访碑者", "", "旧有斋号", null).openStudioEditor()
        editor = editor.withStudio("听雨", editor.studioSuffix).withStudio("听雨", "堂")
        val first = editor.ready()
        assertEquals(ProfileStudioFields("听雨堂", "堂"), first.studio)
        editor = editor.saved(first)
        assertFalse(editor.dirty)
        editor = editor.withStudio("", "堂")
        assertEquals(ProfileStudioFields("", ""), editor.ready().studio)
    }

    // "does not submit a populated name with a blank custom suffix and associates the error"
    @Test
    fun refusesAPopulatedNameWithABlankSuffix() {
        val editor = ProfileEditorDraft.open("访碑者", "", null, null).withStudio("听雨", "")
        assertEquals(ProfileSubmission.StudioInvalid, editor.submission(composer))
    }

    // "permits an empty optional name even when the custom suffix is blank"
    @Test
    fun permitsAnEmptyNameWithABlankSuffix() {
        val editor = ProfileEditorDraft.open("访碑者", "", null, null).withStudio("", "").withBio("仅修改简介")
        val ready = editor.ready()
        assertEquals(ProfileStudioFields("", ""), ready.studio)
        assertEquals(ProfileEditorDraft.DEFAULT_SUFFIX, ProfileEditorDraft.open("访碑者", "", null, null).studioSuffix)
    }

    // B30: values are sent trimmed; the trimmed values replace the inputs unless typing continued during the save.
    @Test
    fun trimsAndKeepsTypingDuringASave() {
        val editor = ProfileEditorDraft.open("访碑者", "", null, null).withName("  新名  ").withBio(" 简介 ")
        val ready = editor.ready()
        assertEquals("新名", ready.displayName)
        assertEquals("简介", ready.bio)
        val saved = editor.saved(ready)
        assertEquals("新名", saved.name)
        assertFalse(saved.dirty)
        val typed = editor.withBio(" 简介，续写 ")
        val afterTyping = typed.saved(ready)
        assertEquals(" 简介，续写 ", afterTyping.bio)
        assertEquals("  新名  ", afterTyping.name)
        assertTrue(afterTyping.dirty)
    }
}
