package com.artvenn.app.article

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArticleBrowserIntentTest {
    @Test
    fun aPublicEditorLinkSelectsABrowserInsteadOfTheAppsVerifiedLinkHandler() {
        val target = Uri.parse("https://archive.example/?catalogId=catalog-one")
        val intent = articleBrowserIntent(target)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(target, intent.data)
        assertEquals(Intent.ACTION_MAIN, intent.selector?.action)
        assertEquals(setOf(Intent.CATEGORY_APP_BROWSER), intent.selector?.categories)
        assertNull(intent.extras)
    }
}
