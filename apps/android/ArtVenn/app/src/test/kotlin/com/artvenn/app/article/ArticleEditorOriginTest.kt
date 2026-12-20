package com.artvenn.app.article

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleEditorOriginTest {
    private val origin = checkNotNull(ArticleEditorOrigin.from("https://editor.example.test", allowLoopback = false))

    @Test
    fun onlyTheStandaloneWorkspaceCanLoadInTheEditor() {
        for (suffix in listOf("", "?mode=drafts", "?mode=new")) {
            assertEquals(ArticleNavigation.BLOCK,
                origin.navigation(origin.baseUrl + ArticleEditorOrigin.EDITOR + suffix, true))
        }
        assertEquals(ArticleNavigation.EDITOR, origin.navigation(origin.connectionsUrl, false))
        assertEquals(ArticleNavigation.EXIT, origin.navigation("https://editor.example.test/article-authoring/embedded/exit", false))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation("https://editor.example.test/article-authoring/embedded/exit?mode=new", false))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation("https://editor.example.test/article-authoring/embedded?mode=new&mode=new", false))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation("https://editor.example.test.evil.test/article-authoring/embedded", false))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation("https://editor.example.test@other.example.test/article-authoring/embedded", false))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation("file:///article-authoring/embedded", true))
    }

    @Test
    fun consentAndExternalPagesOpenOutsideOnlyFromAnExplicitClick() {
        val approval = "https://editor.example.test/article-authoring/approval"
        val link = "https://other.example.test/info"
        assertEquals(ArticleNavigation.BROWSER, origin.navigation(approval, true))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation(approval, false))
        assertEquals(ArticleNavigation.BROWSER, origin.navigation(link, true))
        assertEquals(ArticleNavigation.BLOCK, origin.navigation(link, false))
    }

    @Test
    fun aCookieBearingHostCannotLoadThroughAnotherPort() {
        val loopback = checkNotNull(ArticleEditorOrigin.from("http://127.0.0.1:3017", allowLoopback = true))
        assertTrue(loopback.allowsResource("http://127.0.0.1:3017/api/community/articles"))
        assertFalse(loopback.allowsResource("http://127.0.0.1:3001/catalog"))
        assertFalse(origin.allowsResource("https://editor.example.test:444/assets/image.png"))
        assertTrue(origin.allowsResource("https://media.example.test/assets/image.png"))
        assertNull(ArticleEditorOrigin.from("http://127.0.0.1:3017", allowLoopback = false))
        assertNull(ArticleEditorOrigin.from("http://other.example.test", allowLoopback = true))
    }
}
