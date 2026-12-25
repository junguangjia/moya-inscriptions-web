package com.artvenn.app

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import org.junit.Assert.assertEquals
import org.junit.Test

class AppScreenOrientationTest {
    @Test
    fun locksPhoneAndFoldCoverDisplaysToPortrait() {
        assertEquals(SCREEN_ORIENTATION_PORTRAIT, appScreenOrientation(412f, inMultiWindow = false))
        assertEquals(SCREEN_ORIENTATION_PORTRAIT, appScreenOrientation(599.5f, inMultiWindow = false))
    }

    @Test
    fun leavesDisplayRotationToAndroidAtThePlatformLargeScreenBoundary() {
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, appScreenOrientation(600f, inMultiWindow = false))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, appScreenOrientation(673f, inMultiWindow = false))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, appScreenOrientation(800f, inMultiWindow = false))
    }

    @Test
    fun letsAndroidHandleMultiWindowAndUnknownDisplayBounds() {
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, appScreenOrientation(412f, inMultiWindow = true))
        assertEquals(SCREEN_ORIENTATION_UNSPECIFIED, appScreenOrientation(0f, inMultiWindow = false))
    }
}
