package com.artvenn.app

import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

/**
 * Phone-size fullscreen displays use upright portrait. Larger displays and multi-window
 * leave rotation to Android. The platform's 600 dp display threshold is independent of the
 * content width that selects the tablet navigation dock.
 */
internal fun appScreenOrientation(smallestDisplayWidthDp: Float, inMultiWindow: Boolean): Int =
    if (!inMultiWindow && smallestDisplayWidthDp > 0 && smallestDisplayWidthDp < 600) {
        SCREEN_ORIENTATION_PORTRAIT
    } else {
        SCREEN_ORIENTATION_UNSPECIFIED
    }
