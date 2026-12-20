package app.pwhs.blockads.ui.settings.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.util.UUID

internal const val MAX_FEEDBACK_SCREENSHOTS = 4
internal const val MAX_FEEDBACK_FILES = 3
internal const val MAX_FEEDBACK_FILE_BYTES = 2 * 1024 * 1024

internal data class FeedbackImageAttachment(
    val id: String,
    val jpegBytes: ByteArray,
    val previewBitmap: ImageBitmap,
)

internal data class FeedbackFileAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
)

internal enum class FileReadOutcome { OK, TOO_LARGE, FAILED }

internal fun compressImageUri(context: Context, uri: Uri): FeedbackImageAttachment? = runCatching {
    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
        sample *= 2
    }
    val bitmap = BitmapFactory.decodeByteArray(
        raw,
        0,
        raw.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    val jpegBytes = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)
        out.toByteArray()
    }
    bitmap.recycle()

    val thumbBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, thumbBounds)
    var thumbSample = 1
    while (thumbBounds.outWidth / thumbSample > 200 || thumbBounds.outHeight / thumbSample > 200) {
        thumbSample *= 2
    }
    val thumbBitmap = BitmapFactory.decodeByteArray(
        jpegBytes,
        0,
        jpegBytes.size,
        BitmapFactory.Options().apply { inSampleSize = thumbSample },
    ) ?: return null
    FeedbackImageAttachment(
        id = UUID.randomUUID().toString(),
        jpegBytes = jpegBytes,
        previewBitmap = thumbBitmap.asImageBitmap(),
    )
}.getOrNull()

internal fun readFileAttachment(context: Context, uri: Uri): Pair<FeedbackFileAttachment?, FileReadOutcome> =
    runCatching {
        var displayName = "attachment.bin"
        var reportedSize = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx).ifBlank { displayName }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    reportedSize = cursor.getLong(sizeIdx)
                }
            }
        }
        if (reportedSize > MAX_FEEDBACK_FILE_BYTES) {
            return@runCatching null to FileReadOutcome.TOO_LARGE
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                out.write(buf, 0, read)
                if (out.size() > MAX_FEEDBACK_FILE_BYTES) {
                    return@runCatching null to FileReadOutcome.TOO_LARGE
                }
            }
            out.toByteArray()
        } ?: return@runCatching null to FileReadOutcome.FAILED
        val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
        FeedbackFileAttachment(
            id = UUID.randomUUID().toString(),
            name = displayName,
            mimeType = mimeType,
            bytes = bytes,
        ) to FileReadOutcome.OK
    }.getOrElse { null to FileReadOutcome.FAILED }
