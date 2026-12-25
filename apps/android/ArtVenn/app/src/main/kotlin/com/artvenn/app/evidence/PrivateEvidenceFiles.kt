package com.artvenn.app.evidence

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.artvenn.model.CommunityReport
import com.artvenn.model.CommunityReportAppealStatus
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportStatus
import com.artvenn.model.CommunityReportingDecision
import com.artvenn.model.MAX_REPORT_EVIDENCE_BYTES
import com.artvenn.model.RequestIdentity
import com.artvenn.network.PrivateReportEvidenceContent
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun CommunityReport.canUploadPrivateEvidence(): Boolean =
    status == CommunityReportStatus.OPEN || status == CommunityReportStatus.REVIEWING || status == CommunityReportStatus.APPEALED

internal fun CommunityReportingDecision.canUploadPrivateEvidence(): Boolean =
    decision.reversedAt == null && (kind == CommunityReportKind.RIGHTS_NOTICE || appeal?.status == CommunityReportAppealStatus.PENDING)

internal suspend fun selectPrivateEvidence(resolver: ContentResolver, uri: Uri): CommunityReportEvidenceUploadRequest =
    withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val hint = resolver.getType(uri)?.let(CommunityReportEvidenceMimeType::fromWire)
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        val bytes = checkNotNull(resolver.openInputStream(uri)).use(::readPrivateEvidenceBytes)
        try {
            val type = hint ?: CommunityReportEvidenceMimeType.entries.firstOrNull { it.accepts(bytes) }
                ?: throw IllegalArgumentException("Unsupported evidence format")
            val name = evidenceFileName(displayName, type)
            CommunityReportEvidenceUploadRequest.fromBytes(name, type, bytes, RequestIdentity.next())
        } finally {
            bytes.fill(0)
        }
    }

internal fun readPrivateEvidenceBytes(source: InputStream): ByteArray {
    val buffer = ByteArray(MAX_REPORT_EVIDENCE_BYTES + 1)
    try {
        var count = 0
        while (count < buffer.size) {
            val length = source.read(buffer, count, buffer.size - count)
            if (length < 0) break
            if (length > 0) {
                count += length
            } else {
                val next = source.read()
                if (next < 0) break
                buffer[count++] = next.toByte()
            }
        }
        require(count in 4..MAX_REPORT_EVIDENCE_BYTES)
        return buffer.copyOf(count)
    } finally {
        buffer.fill(0)
    }
}

internal fun evidenceFileName(source: String?, mime: CommunityReportEvidenceMimeType): String {
    val name = source?.replace('\\', '/')?.substringAfterLast('/')
        ?.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }?.trim()?.take(200)
    if (!name.isNullOrBlank() && name != "." && name != "..") return name
    val extension = when (mime) {
        CommunityReportEvidenceMimeType.JPEG -> "jpg"
        CommunityReportEvidenceMimeType.PNG -> "png"
        CommunityReportEvidenceMimeType.WEBP -> "webp"
        CommunityReportEvidenceMimeType.PDF -> "pdf"
    }
    return "evidence.$extension"
}

internal data class EvidencePage(val bitmap: Bitmap, val pageCount: Int) {
    override fun toString() = "EvidencePage"
}

internal suspend fun renderPrivateEvidence(
    cacheDir: File,
    content: PrivateReportEvidenceContent,
    index: Int,
): EvidencePage = withContext(Dispatchers.IO) {
    val bytes = content.copyBytes()
    try {
        if (content.mimeType == CommunityReportEvidenceMimeType.PDF) {
            withAnonymousEvidencePdf(cacheDir, bytes) { pdf ->
                require(index in 0 until pdf.pageCount)
                pdf.openPage(index).use { page ->
                    require(page.width > 0 && page.height > 0)
                    val scale = EVIDENCE_SIDE.toFloat() / maxOf(page.width, page.height)
                    val width = (page.width * scale).roundToInt().coerceAtLeast(1)
                    val height = (page.height * scale).roundToInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    EvidencePage(bitmap, pdf.pageCount)
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            var sample = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / sample > EVIDENCE_SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
            EvidencePage(bitmap, 1)
        }
    } finally {
        bytes.fill(0)
    }
}

private fun <T> withAnonymousEvidencePdf(cacheDir: File, bytes: ByteArray, block: (PdfRenderer) -> T): T {
    // Unlink the empty file before writing. Only the in-process, seekable descriptor sees the PDF.
    val path = File.createTempFile("evidence-", ".tmp", cacheDir)
    try {
        return RandomAccessFile(path, "rw").use { file ->
            check(path.delete())
            file.write(bytes)
            file.seek(0)
            val descriptor = ParcelFileDescriptor.dup(file.fd)
            val renderer = try {
                PdfRenderer(descriptor)
            } catch (failure: Exception) {
                descriptor.close()
                throw failure
            }
            renderer.use(block)
        }
    } finally {
        path.delete()
    }
}

private const val EVIDENCE_SIDE = 1_440
