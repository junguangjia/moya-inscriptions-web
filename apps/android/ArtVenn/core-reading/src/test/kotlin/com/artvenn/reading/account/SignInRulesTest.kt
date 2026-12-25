package com.artvenn.reading.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Input rules of the sign-in layer and 编辑资料. Password cases come from
 * tests/unit/backend/auth-profile-policy.test.ts, studio-name pairs from
 * tests/unit/backend/profile-studio-name.test.ts (the shared `authPasswordSchema` and
 * `studioNameInputSchema` boundaries), the field limits from studio-name-field.tsx and the
 * identifier rules from auth-flow.tsx `normalizedIdentifier` and its tests.
 */
class SignInRulesTest {
    // auth-profile-policy: "counts scalar code points at both boundaries without trimming password bytes"
    @Test
    fun countsPasswordCodePointsWithoutTrimming() {
        val valid = listOf("A1雪🌿_!", " A1ab ", "A1" + "🌿".repeat(18), "A1" + "雪".repeat(18), "A1é!_")
        val invalid = listOf("A1雪🌿_", " A1ab", "A1" + "🌿".repeat(19), "a1雪🌿_!", "A雪🌿_!字", "Ａ1雪🌿_!", "A１雪🌿_!")
        valid.forEach { assertTrue(PasswordPolicy.isValid(it), it) }
        invalid.forEach { assertFalse(PasswordPolicy.isValid(it), it) }
        assertTrue(PasswordPolicy.isValid(" A1ab "))
        assertFalse(PasswordPolicy.isValid(" A1ab ".trim()))
    }

    // auth-profile-policy: "rejects NUL, lone surrogates and non-text without rejecting valid surrogate pairs"
    @Test
    fun rejectsNulAndLoneSurrogatesInPasswords() {
        for (bad in listOf("\u0000", "\ud800", "\udfff")) assertFalse(PasswordPolicy.isValid("A1abc$bad"))
        assertTrue(PasswordPolicy.isValid("A1abc🌿"))
    }

    // profile-studio-name: "accepts 5+2 Unicode code points, trims inputs, and clears explicitly"
    @Test
    fun acceptsFivePlusTwoCodePointPairsTrimmedAndClearing() {
        assertEquals(StudioNameWrite("山水斋", "斋"), StudioNames.pair(" 山水斋 ", " 斋 "))
        assertEquals(StudioNameWrite("🌿".repeat(5) + "书斋", "书斋"), StudioNames.pair("🌿".repeat(5) + "书斋", "书斋"))
        assertEquals(StudioNameWrite("山é斋", "斋"), StudioNames.pair("山é斋", "斋"))
        assertEquals(StudioNameWrite("", ""), StudioNames.pair("", ""))
        assertEquals(StudioNameWrite("", ""), StudioNames.pair("  ", "  "))
        assertTrue(StudioNames.pair("", "")!!.clears)
    }

    // profile-studio-name: "rejects incomplete, mismatched, overlong and invalid scalar pairs at all write boundaries"
    @Test
    fun rejectsIncompleteMismatchedOverlongAndInvalidPairs() {
        val invalid = listOf(
            "斋" to "斋", "" to "斋", "山斋" to "", "山阁" to "斋", "山 斋" to "斋",
            "🌿".repeat(6) + "斋" to "斋", "山藏书楼" to "藏书楼", "山\u0000斋" to "斋",
            "山\ud800斋" to "斋", "山\udfff" to "\udfff",
        )
        invalid.forEach { (name, suffix) -> assertNull(StudioNames.pair(name, suffix), "$name/$suffix") }
    }

    // studioNameInput(name, suffix): the editors compose the pair from the two fields.
    @Test
    fun composesThePairFromTheEditorFields() {
        assertEquals(StudioNameWrite("听雨斋", "斋"), StudioNames.input(" 听雨 ", "斋"))
        assertEquals(StudioNameWrite("听雨书屋", "书屋"), StudioNames.input("听雨", " 书屋 "))
        // A blank name clears both, whatever the suffix.
        assertEquals(StudioNameWrite("", ""), StudioNames.input("  ", "堂"))
        // A name with an empty custom suffix is invalid.
        assertNull(StudioNames.input("听雨", ""))
        assertNull(StudioNames.input("六个字的名字", "斋"))
        assertNull(StudioNames.input("听雨", "三个字"))
        assertEquals("听雨斋", StudioNames.preview("听雨", "斋"))
        assertNull(StudioNames.preview("", "斋"))
        assertNull(StudioNames.preview("听雨", ""))
    }

    // studio-name-field.tsx: 名称 ≤5 and 自定义称谓 ≤2 code points, applied after composition.
    @Test
    fun limitsTheFieldsByCodePoints() {
        assertEquals("🌿🌿🌿🌿🌿", StudioNames.limitName("🌿".repeat(7)))
        assertEquals("听雨", StudioNames.limitName("听雨"))
        assertEquals("书屋", StudioNames.limitSuffix("书屋楼"))
        assertEquals("🌿🌿", StudioNames.limitSuffix("🌿🌿🌿"))
        assertTrue(StudioNames.isCustomSuffix("书屋"))
        assertFalse(StudioNames.isCustomSuffix("庐"))
        assertEquals("斋", StudioNames.initialSuffix(null))
        assertEquals("堂", StudioNames.initialSuffix("堂"))
    }

    // 昵称: trimmed, 1–40 UTF-16 units (ruling 27).
    @Test
    fun countsNicknamesInUtf16Units() {
        assertEquals("读者", Nicknames.normalize("  读者 "))
        assertNull(Nicknames.normalize("   "))
        assertEquals("a".repeat(40), Nicknames.normalize("a".repeat(40)))
        assertNull(Nicknames.normalize("a".repeat(41)))
        // 20 emoji are 40 units.
        assertEquals("🌿".repeat(20), Nicknames.normalize("🌿".repeat(20)))
        assertNull(Nicknames.normalize("🌿".repeat(20) + "a"))
    }

    // auth-flow.tsx normalizedIdentifier, email.
    @Test
    fun normalizesEmailTrimmedWithItsCase() {
        assertEquals("Tester@Example.com", SignInInputs.email("  Tester@Example.com "))
        assertNull(SignInInputs.email("tester@example"))
        assertNull(SignInInputs.email("te ster@example.com"))
        assertNull(SignInInputs.email("tester@exa　mple.com"))
        assertNull(SignInInputs.email("a@b@c.com"))
        val long = "a".repeat(254 - "@example.com".length) + "@example.com"
        assertEquals(long, SignInInputs.email(long))
        assertNull(SignInInputs.email("a$long"))
    }

    // auth-flow.tsx normalizedIdentifier, phone: sent as +86 plus 11 digits.
    @Test
    fun normalizesMainlandMobileNumbers() {
        assertEquals("+8613800138000", SignInInputs.phone("13800138000"))
        assertEquals("+8613800138000", SignInInputs.phone(" +86 138-0013-8000 "))
        assertEquals("+8613800138000", SignInInputs.phone("0086 (138) 0013 8000"))
        assertNull(SignInInputs.phone("12800138000"))
        assertNull(SignInInputs.phone("1380013800"))
        assertNull(SignInInputs.phone("+85213800138000"))
        assertNull(SignInInputs.phone("１３８００１３８０００"))
        assertEquals("13800138000", SignInInputs.typedPhone("+8613800138000"))
        assertEquals("13800138000", SignInInputs.typedPhone("008613800138000"))
        assertEquals(AuthChannel.PHONE.other, AuthChannel.EMAIL)
    }

    // B03: handle `^[a-z][a-z0-9-]{2,31}$` after trim, no case folding.
    @Test
    fun acceptsHandlesWithoutCaseFolding() {
        assertEquals("tester", SignInInputs.handle(" tester "))
        assertEquals("a-1", SignInInputs.handle("a-1"))
        assertNull(SignInInputs.handle("Tester"))
        assertNull(SignInInputs.handle("1tester"))
        assertNull(SignInInputs.handle("ab"))
        assertNull(SignInInputs.handle("a" + "b".repeat(32)))
    }

    @Test
    fun acceptsTwentyTwoCharacterInvitations() {
        assertEquals("A".repeat(11) + "_-" + "9".repeat(9), SignInInputs.invitation(" " + "A".repeat(11) + "_-" + "9".repeat(9) + " "))
        assertNull(SignInInputs.invitation("A".repeat(21)))
        assertNull(SignInInputs.invitation("A".repeat(21) + "!"))
    }

    // auth-flow.test.tsx "uses one native field for pasted digits and waits for manual keyboard
    // confirmation": digits only, the first six; full-width digits are not ASCII digits.
    @Test
    fun sanitizesCodesToTheFirstSixAsciiDigits() {
        assertEquals("123456", SignInInputs.code("12 34-56 78"))
        assertEquals("123", SignInInputs.code("１２３123"))
        assertTrue(SignInInputs.isCode("012345"))
        assertFalse(SignInInputs.isCode("12345"))
        assertFalse(SignInInputs.isCode("１２３４５６"))
    }

    @Test
    fun trimsAsJavaScriptDoes() {
        assertEquals("山", JsText.trim(" ﻿山　 "))
        // U+001C is whitespace to Java but not to JavaScript.
        assertEquals("\u001c山", JsText.trim("\u001c山"))
        assertEquals(2, JsText.codePoints("🌿a"))
        assertEquals(1, JsText.codePoints("\ud800"))
    }
}
