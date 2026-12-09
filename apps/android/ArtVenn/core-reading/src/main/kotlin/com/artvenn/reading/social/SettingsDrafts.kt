package com.artvenn.reading.social

import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.JsText
import java.util.concurrent.atomic.AtomicLong

// Settings drafts (r7 B29, B30): the 列表隐私 draft of apps/web/features/authors/profile-settings.tsx
// (`privacy` / `saved` / `savePrivacy`) and the 编辑资料 editor state of
// apps/web/features/authors/profile-editor.tsx (the legacy studio rules, `shouldWriteStudio`,
// the dirty snapshot and the save). The 斋号 pair validation and field limits belong to the
// sign-in rules (account package); the editor takes them as a [StudioNameComposer].

/** The four list privacy selects, in the page's order. */
public enum class PrivacyList {
    /** 关注列表 */
    FOLLOWING,

    /** 粉丝列表 */
    FOLLOWERS,

    /** 收藏列表 */
    FAVORITES,

    /** 喜欢列表 */
    LIKES,
}

/** Which status line 列表隐私 shows. */
public enum class PrivacyStatus {
    NONE,

    /** 隐私设置已保存 */
    SAVED,

    /** 更改尚未保存 */
    UNSAVED,
}

/** One privacy save: the four values sent (all of them, B29) and the draft generation it belongs to. */
public data class PrivacySaveTicket(
    public val accountId: String,
    public val privacy: AuthorPrivacy,
    internal val generation: Long,
    internal val run: Long,
)

/**
 * The 列表隐私 draft of one account. It survives child Back; the root lists it as
 * 有未保存的更改, leaving Settings from the root asks 更改尚未保存，放弃这些更改？, and 切换账号
 * names it as 列表隐私有未保存的更改 ([dirty]). A new account opens a new draft ([open]); a save
 * started by an earlier draft is ignored when it answers.
 */
public data class PrivacyDraft(
    public val accountId: String?,
    public val saved: AuthorPrivacy,
    public val draft: AuthorPrivacy,
    public val saving: Boolean = false,
    public val savedNotice: Boolean = false,
    public val failure: Exception? = null,
    internal val generation: Long = 0,
    internal val run: Long = 0,
) {
    public val dirty: Boolean get() = saved != draft

    public val status: PrivacyStatus
        get() = when {
            savedNotice -> PrivacyStatus.SAVED
            dirty -> PrivacyStatus.UNSAVED
            else -> PrivacyStatus.NONE
        }

    /** 保存隐私设置 is enabled. */
    public val canSave: Boolean get() = accountId != null && !saving && dirty

    public fun value(list: PrivacyList): ListPrivacy = draft.of(list)

    /** A select changed; refused while saving (the selects are disabled). */
    public fun choose(list: PrivacyList, value: ListPrivacy): PrivacyDraft {
        if (saving || value == ListPrivacy.UNKNOWN) return this
        return copy(draft = draft.with(list, value))
    }

    /** 保存隐私设置: the draft becomes busy and the ticket carries the four values; null when it cannot save. */
    public fun beginSave(): Pair<PrivacyDraft, PrivacySaveTicket>? {
        val account = accountId ?: return null
        if (!canSave) return null
        val next = copy(saving = true, savedNotice = false, failure = null, run = run + 1)
        return next to PrivacySaveTicket(account, draft, generation, next.run)
    }

    /**
     * The save answered. Success makes the submitted values the saved copy and shows 隐私设置已保存
     * (the app then refreshes the profile and bumps the revision); a failure keeps the draft and
     * shows [cause]'s message (fallback 保存失败，请重试。). An answer for another draft or account
     * changes nothing ([accepts]).
     */
    public fun completed(ticket: PrivacySaveTicket, cause: Exception? = null): PrivacyDraft {
        if (!accepts(ticket)) return this
        return if (cause == null) copy(saved = ticket.privacy, saving = false, savedNotice = true, failure = null)
        else copy(saving = false, failure = cause)
    }

    /** Whether [ticket]'s answer still belongs to this draft (same account, generation and run). */
    public fun accepts(ticket: PrivacySaveTicket): Boolean =
        ticket.accountId == accountId && ticket.generation == generation && ticket.run == run

    public companion object {
        private val generations = AtomicLong()

        /** The Web's default when a profile has no privacy: every list private. */
        public val DEFAULT: AuthorPrivacy = AuthorPrivacy(ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE)

        /**
         * The draft of [accountId]'s profile privacy (null: the default). An unfamiliar value
         * (D24) is shown and kept as 仅自己可见, so it never reads as public.
         */
        public fun open(accountId: String?, privacy: AuthorPrivacy?): PrivacyDraft {
            val value = (privacy ?: DEFAULT).normalized()
            return PrivacyDraft(accountId, value, value, generation = generations.incrementAndGet())
        }

        private fun AuthorPrivacy.normalized(): AuthorPrivacy {
            fun ListPrivacy.known() = if (this == ListPrivacy.PUBLIC) ListPrivacy.PUBLIC else ListPrivacy.PRIVATE
            return AuthorPrivacy(following.known(), followers.known(), favorites.known(), likes.known())
        }
    }
}

private fun AuthorPrivacy.of(list: PrivacyList): ListPrivacy = when (list) {
    PrivacyList.FOLLOWING -> following
    PrivacyList.FOLLOWERS -> followers
    PrivacyList.FAVORITES -> favorites
    PrivacyList.LIKES -> likes
}

private fun AuthorPrivacy.with(list: PrivacyList, value: ListPrivacy): AuthorPrivacy = when (list) {
    PrivacyList.FOLLOWING -> copy(following = value)
    PrivacyList.FOLLOWERS -> copy(followers = value)
    PrivacyList.FAVORITES -> copy(favorites = value)
    PrivacyList.LIKES -> copy(likes = value)
}

/** The studio fields of `updateOwnProfile`. Both empty clears the studio name. */
public data class ProfileStudioFields(public val studioName: String, public val studioNameSuffix: String)

/**
 * The 斋号 pair rule (`studioNameInput`): the fields to send for a 名称 and 称谓, or null when the
 * pair is invalid. Provided by the sign-in rules (account package).
 */
public fun interface StudioNameComposer {
    public fun compose(name: String, suffix: String): ProfileStudioFields?
}

/** The values the dirty check compares (`saved`). */
public data class ProfileEditorSnapshot(
    public val name: String,
    public val bio: String,
    public val studioName: String,
    public val studioSuffix: String,
    public val studioTouched: Boolean,
)

/** A 保存 tap. */
public sealed interface ProfileSubmission {
    /** No request: 斋号名称最多 5 字，称谓需要 1 到 2 字。, with the 名称 field marked invalid. */
    public data object StudioInvalid : ProfileSubmission

    /**
     * Send `updateOwnProfile` with [displayName] and [bio] (trimmed) and, when [studio] is not
     * null, the studio fields; an untouched legacy studio name omits them and is preserved.
     */
    public data class Ready(
        public val displayName: String,
        public val bio: String,
        public val studio: ProfileStudioFields?,
        internal val submitted: ProfileEditorSnapshot,
        internal val edits: Long,
    ) : ProfileSubmission
}

/**
 * The 编辑资料 editor. A legacy studio name (a studio name without a suffix) is shown read-only
 * with 修改斋号 and 清除斋号 until touched; it is written only once touched ([shouldWriteStudio]).
 * [dirty] is any difference from the last saved snapshot (尚未保存 / 已保存; 保存 is enabled only
 * when dirty). The editor stays open after a save.
 */
public data class ProfileEditorDraft(
    /** The profile's legacy studio name, or null when it has none or has a suffix. */
    public val legacyStudioName: String?,
    public val name: String,
    public val bio: String,
    public val studioName: String,
    public val studioSuffix: String,
    public val studioTouched: Boolean,
    public val editingStudio: Boolean,
    public val saved: ProfileEditorSnapshot,
    internal val edits: Long = 0,
) {
    public val legacyStudio: Boolean get() = legacyStudioName != null

    /** `!legacy || touched`: whether the studio fields are sent. */
    public val shouldWriteStudio: Boolean get() = !legacyStudio || studioTouched

    public val snapshot: ProfileEditorSnapshot get() = ProfileEditorSnapshot(name, bio, studioName, studioSuffix, studioTouched)

    public val dirty: Boolean get() = snapshot != saved

    /** 现有斋号：{name}。填写新名称后替换。 above the opened field. */
    public val showsLegacyNotice: Boolean get() = legacyStudio && !studioTouched && editingStudio

    /** 清除斋号. */
    public val showsClearStudio: Boolean get() = legacyStudio && !studioTouched

    public fun withName(value: String): ProfileEditorDraft = copy(name = value, edits = edits + 1)

    public fun withBio(value: String): ProfileEditorDraft = copy(bio = value, edits = edits + 1)

    /** The 斋号 field changed (after its own limits); a new 名称 marks the studio touched. */
    public fun withStudio(name: String, suffix: String): ProfileEditorDraft = copy(
        studioName = name,
        studioSuffix = suffix,
        studioTouched = studioTouched || name != studioName,
        edits = edits + 1,
    )

    /** 修改斋号: open the field without touching the legacy name. */
    public fun openStudioEditor(): ProfileEditorDraft = copy(editingStudio = true, edits = edits + 1)

    /** 清除斋号: open the field empty and touched, so saving clears the studio name. */
    public fun clearStudio(): ProfileEditorDraft =
        copy(studioTouched = true, editingStudio = true, studioName = "", edits = edits + 1)

    public fun submission(composer: StudioNameComposer): ProfileSubmission {
        val studio = composer.compose(studioName, studioSuffix)
        if (shouldWriteStudio && studio == null) return ProfileSubmission.StudioInvalid
        val displayName = JsText.trim(name)
        val trimmedBio = JsText.trim(bio)
        return ProfileSubmission.Ready(
            displayName = displayName,
            bio = trimmedBio,
            studio = if (shouldWriteStudio) studio else null,
            submitted = ProfileEditorSnapshot(displayName, trimmedBio, JsText.trim(studioName), studioSuffix, studioTouched),
            edits = edits,
        )
    }

    /**
     * The save succeeded (then 资料已保存): the submitted values become the saved snapshot, and
     * the trimmed values replace the inputs unless something was typed meanwhile.
     */
    public fun saved(submission: ProfileSubmission.Ready): ProfileEditorDraft {
        val values = submission.submitted
        val replaced = if (edits == submission.edits) copy(name = values.name, bio = values.bio, studioName = values.studioName) else this
        return replaced.copy(saved = values)
    }

    public companion object {
        /** The default 称谓 when the profile has none. */
        public const val DEFAULT_SUFFIX: String = "斋"

        /** The editor for a profile; a custom suffix splits off the end of the studio name without guessing. */
        public fun open(displayName: String, bio: String, studioName: String?, studioNameSuffix: String?): ProfileEditorDraft {
            val suffix = studioNameSuffix.orEmpty()
            val legacy = !studioName.isNullOrEmpty() && suffix.isEmpty()
            val base = if (suffix.isNotEmpty()) studioName.orEmpty().dropLast(suffix.length) else ""
            val shownSuffix = suffix.ifEmpty { DEFAULT_SUFFIX }
            return ProfileEditorDraft(
                legacyStudioName = if (legacy) studioName else null,
                name = displayName,
                bio = bio,
                studioName = base,
                studioSuffix = shownSuffix,
                studioTouched = false,
                editingStudio = !legacy,
                saved = ProfileEditorSnapshot(displayName, bio, base, shownSuffix, false),
            )
        }
    }
}
