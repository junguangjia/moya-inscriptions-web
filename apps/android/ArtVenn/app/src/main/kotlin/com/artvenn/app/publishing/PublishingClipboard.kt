package com.artvenn.app.publishing

import android.content.ClipData
import android.content.ContentResolver
import android.net.Uri

internal fun publishingClipboardImages(clip: ClipData?): List<Uri> {
    if (clip == null || !clip.description.hasMimeType("image/*")) return emptyList()
    return (0 until clip.itemCount).mapNotNull { index ->
        clip.getItemAt(index).uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    }.distinct()
}
