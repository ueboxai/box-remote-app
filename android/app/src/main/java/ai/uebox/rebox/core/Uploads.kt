package ai.uebox.rebox.core

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** 单个文件上限，和电脑那边一致 */
const val MAX_UPLOAD_BYTES = 50L * 1024 * 1024

/** 一片的原始字节。base64 再加密后约 680KB，塞得进中转一帧（1MB） */
const val UPLOAD_CHUNK_BYTES = 384 * 1024

/** 照片传之前缩到这个长边：电脑那边本来也要压，没必要把原图整个推过去 */
private const val PHOTO_EDGE = 2048

/** 输入框上方等着发的一个附件 */
data class Attachment(
    val key: String,
    val uri: Uri,
    val name: String,
    val size: Long,
    val mime: String,
    val progress: Float = 0f,
    val uploadId: String? = null,
    val failed: Boolean = false,
) {
    val isImage: Boolean get() = mime.startsWith("image/")
    val ready: Boolean get() = uploadId != null
}

/** 从系统选择器给的 uri 读出名字、大小、类型 */
fun describeAttachment(resolver: ContentResolver, uri: Uri): Attachment? {
    var name: String? = null
    var size = -1L
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                name = cursor.getString(0)
                if (!cursor.isNull(1)) size = cursor.getLong(1)
            }
        }
    }
    val mime = resolver.getType(uri) ?: "application/octet-stream"
    return Attachment(
        key = "a${System.nanoTime()}",
        uri = uri,
        name = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file",
        size = size,
        mime = mime,
    )
}

/** 要传的字节：照片缩过、转成 JPEG；别的原样读 */
class UploadSource(val name: String, val mime: String, val size: Long, val open: () -> InputStream)

fun uploadSource(resolver: ContentResolver, item: Attachment): UploadSource {
    if (item.isImage && item.mime != "image/gif") {
        shrinkPhoto(resolver, item.uri)?.let { bytes ->
            val name = item.name.substringBeforeLast('.', item.name) + ".jpg"
            return UploadSource(name, "image/jpeg", bytes.size.toLong(), { bytes.inputStream() })
        }
    }
    val size = if (item.size >= 0) item.size else measure(resolver, item.uri)
    return UploadSource(item.name, item.mime, size, { resolver.openInputStream(item.uri) ?: error("unreadable") })
}

private fun measure(resolver: ContentResolver, uri: Uri): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    resolver.openInputStream(uri)?.use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
        }
    }
    return total
}

private fun shrinkPhoto(resolver: ContentResolver, uri: Uri): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_EDGE) sample *= 2
    val decoded = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val rotation = resolver.openInputStream(uri)?.use { input ->
        when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } ?: 0f
    val scale = minOf(1f, PHOTO_EDGE.toFloat() / maxOf(decoded.width, decoded.height))
    val matrix = Matrix().apply {
        postScale(scale, scale)
        postRotate(rotation)
    }
    val bitmap = if (scale < 1f || rotation != 0f) {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    } else {
        decoded
    }
    ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        out.toByteArray()
    }
}.getOrNull()

/** 读满一片；读到头返回实际读到的字节数 */
fun InputStream.readChunk(buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

private val VIDEO = setOf("mp4", "mov", "webm", "mkv", "avi", "m4v")
private val AUDIO = setOf("mp3", "wav", "flac", "ogg", "m4a", "aac", "opus", "aiff")

/** 和电脑那边气泡上的附件种类一致 */
fun fileKind(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    in VIDEO -> "video"
    in AUDIO -> "audio"
    "xlsx", "xls" -> "excel"
    else -> "document"
}
