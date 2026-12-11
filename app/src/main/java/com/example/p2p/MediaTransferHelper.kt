package com.example.p2p

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import com.example.model.MessageMediaType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class PreparedMediaAttachment(
    val mediaType: MessageMediaType,
    val mimeType: String,
    val fileName: String,
    val localFile: File,
    val bytes: ByteArray,
    val durationMs: Long = 0L
)

sealed interface MediaPrepareResult {
    data class Ready(val attachment: PreparedMediaAttachment) : MediaPrepareResult
    data object TooLarge : MediaPrepareResult
    data object Failed : MediaPrepareResult
}

object MediaTransferHelper {

    const val MAX_MEDIA_BYTES = 25 * 1024 * 1024L // 25 MB limit for mobile P2P
    const val CHUNK_SIZE_BYTES = 20 * 1024

    fun mediaDir(context: Context): File {
        return File(context.filesDir, "p2p_media").apply {
            if (!exists()) mkdirs()
        }
    }

    fun prepareOutgoingMedia(
        context: Context,
        uri: Uri,
        forceDocumentMode: Boolean = false
    ): MediaPrepareResult {
        return runCatching {
            val resolver = context.contentResolver
            val rawMime = resolver.getType(uri).orEmpty().lowercase()
            val originalName = queryDisplayName(context, uri)
            val extFromName = originalName.substringAfterLast('.', "").lowercase()

            val mediaType = when {
                forceDocumentMode -> MessageMediaType.FILE
                rawMime == "image/gif" || extFromName == "gif" -> MessageMediaType.GIF
                rawMime.startsWith("video/") || extFromName in setOf("mp4", "mkv", "webm", "3gp", "mov") ->
                    MessageMediaType.VIDEO
                rawMime.startsWith("image/") || extFromName in setOf("jpg", "jpeg", "png", "webp", "heic") ->
                    MessageMediaType.IMAGE
                rawMime.startsWith("audio/") -> MessageMediaType.AUDIO
                else -> MessageMediaType.FILE
            }

            if (mediaType == MessageMediaType.IMAGE) {
                val optimized = prepareOptimizedImageFromUri(resolver, uri, rawMime.ifBlank { "image/jpeg" })
                    ?: return MediaPrepareResult.Failed
                val (finalBytes, finalMime, finalExt) = optimized
                if (finalBytes.size > MAX_MEDIA_BYTES) {
                    return MediaPrepareResult.TooLarge
                }
                val id = UUID.randomUUID().toString()
                val cleanName = originalName.ifBlank { "$id.$finalExt" }
                val destFile = File(mediaDir(context), "$id.$finalExt")
                FileOutputStream(destFile).use { it.write(finalBytes) }

                return MediaPrepareResult.Ready(
                    PreparedMediaAttachment(
                        mediaType = MessageMediaType.IMAGE,
                        mimeType = finalMime,
                        fileName = cleanName,
                        localFile = destFile,
                        bytes = finalBytes
                    )
                )
            }

            val rawBytes = resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_MEDIA_BYTES) {
                        return MediaPrepareResult.TooLarge
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: return MediaPrepareResult.Failed

            val (finalBytes, finalMime, finalExt) = when (mediaType) {
                MessageMediaType.IMAGE -> return MediaPrepareResult.Failed
                MessageMediaType.GIF -> Triple(rawBytes, "image/gif", "gif")
                MessageMediaType.VIDEO -> {
                    val ext = extFromName.ifBlank {
                        MimeTypeMap.getSingleton().getExtensionFromMimeType(rawMime) ?: "mp4"
                    }
                    Triple(rawBytes, rawMime.ifBlank { "video/mp4" }, ext)
                }
                MessageMediaType.AUDIO -> {
                    val ext = extFromName.ifBlank { "m4a" }
                    Triple(rawBytes, rawMime.ifBlank { "audio/mp4" }, ext)
                }
                MessageMediaType.FILE -> {
                    val ext = extFromName.ifBlank {
                        MimeTypeMap.getSingleton().getExtensionFromMimeType(rawMime) ?: "bin"
                    }
                    Triple(rawBytes, rawMime.ifBlank { "application/octet-stream" }, ext)
                }
                MessageMediaType.TEXT -> return MediaPrepareResult.Failed
            }

            if (finalBytes.size > MAX_MEDIA_BYTES) {
                return MediaPrepareResult.TooLarge
            }

            val id = UUID.randomUUID().toString()
            val cleanName = originalName.ifBlank { "$id.$finalExt" }
            val destFile = File(mediaDir(context), "$id.$finalExt")
            FileOutputStream(destFile).use { it.write(finalBytes) }

            MediaPrepareResult.Ready(
                PreparedMediaAttachment(
                    mediaType = mediaType,
                    mimeType = finalMime,
                    fileName = cleanName,
                    localFile = destFile,
                    bytes = finalBytes
                )
            )
        }.getOrElse {
            MediaPrepareResult.Failed
        }
    }

    fun prepareVoiceAttachment(
        file: File,
        durationMs: Long
    ): MediaPrepareResult {
        return runCatching {
            if (!file.exists() || file.length() <= 0L) return MediaPrepareResult.Failed
            if (file.length() > MAX_MEDIA_BYTES) return MediaPrepareResult.TooLarge
            val bytes = file.readBytes()
            MediaPrepareResult.Ready(
                PreparedMediaAttachment(
                    mediaType = MessageMediaType.AUDIO,
                    mimeType = "audio/mp4",
                    fileName = file.name,
                    localFile = file,
                    bytes = bytes,
                    durationMs = durationMs
                )
            )
        }.getOrElse {
            MediaPrepareResult.Failed
        }
    }

    fun saveIncomingMedia(
        context: Context,
        transferId: String,
        mediaType: MessageMediaType,
        mimeType: String,
        fileName: String,
        bytes: ByteArray
    ): File {
        val ext = fileName.substringAfterLast('.', "").lowercase().ifBlank {
            when (mediaType) {
                MessageMediaType.GIF -> "gif"
                MessageMediaType.AUDIO -> "m4a"
                MessageMediaType.VIDEO -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "mp4"
                MessageMediaType.FILE -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
                else -> "jpg"
            }
        }
        val dest = File(mediaDir(context), "${transferId.take(36)}.$ext")
        FileOutputStream(dest).use { it.write(bytes) }
        return dest
    }

    fun encodeChunk(bytes: ByteArray, offset: Int, length: Int): String {
        return Base64.encodeToString(bytes, offset, length, Base64.NO_WRAP)
    }

    fun decodeChunk(base64: String): ByteArray? {
        return runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
    }

    private fun prepareOptimizedImageFromUri(
        resolver: ContentResolver,
        uri: Uri,
        fallbackMime: String
    ): Triple<ByteArray, String, String>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null

        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        val knownSize = queryFileSize(resolver, uri)

        // Small image fast path: preserve original bytes without re-encoding
        if (maxDim in 1..1600 && knownSize in 1L..900_000L) {
            val raw = readStreamCapped(resolver, uri, 950_000L)
            if (raw != null) {
                val ext = if (fallbackMime.contains("png")) "png" else "jpg"
                return Triple(raw, fallbackMime, ext)
            }
        }

        if (maxDim <= 0) {
            val raw = readStreamCapped(resolver, uri, MAX_MEDIA_BYTES) ?: return null
            return Triple(raw, fallbackMime, "jpg")
        }

        var sampleSize = 1
        while (maxDim / sampleSize > 1600) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val curMax = maxOf(decoded.width, decoded.height)
        val finalBitmap = if (curMax > 1600) {
            val scale = 1600f / curMax.toFloat()
            val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        finalBitmap.recycle()
        return Triple(out.toByteArray(), "image/jpeg", "jpg")
    }

    private fun readStreamCapped(resolver: ContentResolver, uri: Uri, maxBytes: Long): ByteArray? {
        return resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun queryFileSize(resolver: ContentResolver, uri: Uri): Long {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
                }.orEmpty()
        }.getOrDefault("")
    }
}
