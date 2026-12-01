package ai.uebox.rebox.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** 存到手机公共目录的哪一类 */
enum class SaveTarget(val directory: String) {
    Photo(Environment.DIRECTORY_PICTURES),
    Audio(Environment.DIRECTORY_MUSIC),
    Video(Environment.DIRECTORY_MOVIES),
    Download(Environment.DIRECTORY_DOWNLOADS),
}

/** 文件名后缀 → 类型和存放位置 */
fun saveTargetOf(name: String): Pair<SaveTarget, String> = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> SaveTarget.Photo to "image/png"
    "jpg", "jpeg" -> SaveTarget.Photo to "image/jpeg"
    "webp" -> SaveTarget.Photo to "image/webp"
    "gif" -> SaveTarget.Photo to "image/gif"
    "bmp" -> SaveTarget.Photo to "image/bmp"
    "mp3" -> SaveTarget.Audio to "audio/mpeg"
    "wav" -> SaveTarget.Audio to "audio/wav"
    "flac" -> SaveTarget.Audio to "audio/flac"
    "ogg", "opus" -> SaveTarget.Audio to "audio/ogg"
    "m4a", "aac" -> SaveTarget.Audio to "audio/mp4"
    "mp4", "m4v" -> SaveTarget.Video to "video/mp4"
    "mov" -> SaveTarget.Video to "video/quicktime"
    "webm" -> SaveTarget.Video to "video/webm"
    "mkv" -> SaveTarget.Video to "video/x-matroska"
    "glb" -> SaveTarget.Download to "model/gltf-binary"
    "gltf" -> SaveTarget.Download to "model/gltf+json"
    else -> SaveTarget.Download to "application/octet-stream"
}

/** 按文件头认图片格式，认不出当 JPEG */
fun imageExtension(head: ByteArray): String = when {
    head.size >= 4 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() -> "png"
    head.size >= 3 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte() -> "gif"
    head.size >= 12 && String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
    head.size >= 2 && head[0] == 'B'.code.toByte() && head[1] == 'M'.code.toByte() -> "bmp"
    else -> "jpg"
}

/** Android 9 及以下写公共目录要存储权限；10 起走 MediaStore 不用 */
val saveNeedsPermission: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

object MediaSaver {
    /** 复制到相册 / 音乐 / 影片 / 下载 下的 Rebox 文件夹。回存好的位置，失败抛异常 */
    fun save(context: Context, source: File, name: String): SaveTarget {
        val (target, mime) = saveTargetOf(name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = when (target) {
                SaveTarget.Photo -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                SaveTarget.Audio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                SaveTarget.Video -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                SaveTarget.Download -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${target.directory}/Rebox")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: error("insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } } ?: error("no stream")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(target.directory), "Rebox").apply { mkdirs() }
            val file = uniqueFile(folder, name)
            source.copyTo(file)
            MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(mime), null)
        }
        return target
    }

    private fun uniqueFile(folder: File, name: String): File {
        var file = File(folder, name)
        var n = 1
        while (file.exists()) {
            file = File(folder, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.', "bin")}")
            n++
        }
        return file
    }
}
