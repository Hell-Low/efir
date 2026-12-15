package com.example.p2p

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.model.ChatMessage
import com.example.model.MessageMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

sealed class MediaSaveResult {
    data class SavedToGallery(val displayLabel: String) : MediaSaveResult()
    data class RequiresShareFallback(val file: File, val mimeType: String) : MediaSaveResult()
    data class Failed(val reason: String) : MediaSaveResult()
}

object MediaStorageHelper {

    suspend fun saveMessageMediaToDevice(
        context: Context,
        message: ChatMessage
    ): MediaSaveResult = withContext(Dispatchers.IO) {
        val localPath = message.mediaLocalPath
        if (localPath.isNullOrBlank()) {
            return@withContext MediaSaveResult.Failed("Файл недоступен")
        }
        val sourceFile = File(localPath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return@withContext MediaSaveResult.Failed("Локальный файл не найден")
        }

        val mimeType = message.mediaMimeType ?: when (message.mediaType) {
            MessageMediaType.IMAGE -> "image/jpeg"
            MessageMediaType.GIF -> "image/gif"
            MessageMediaType.VIDEO -> "video/mp4"
            MessageMediaType.AUDIO -> "audio/mp4"
            MessageMediaType.FILE, MessageMediaType.TEXT -> "application/octet-stream"
        }
        val displayName = message.mediaFileName?.takeIf { it.isNotBlank() } ?: sourceFile.name

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext MediaSaveResult.RequiresShareFallback(sourceFile, mimeType)
        }

        return@withContext runCatching {
            val resolver = context.contentResolver
            val (collection, relativeDir) = when (message.mediaType) {
                MessageMediaType.IMAGE, MessageMediaType.GIF ->
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/Эфир"
                MessageMediaType.VIDEO ->
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Эфир"
                MessageMediaType.AUDIO, MessageMediaType.FILE, MessageMediaType.TEXT ->
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/Эфир"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val itemUri = resolver.insert(collection, values)
                ?: return@runCatching MediaSaveResult.Failed("Не удалось создать запись MediaStore")

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 16 * 1024)
                    }
                } ?: throw IllegalStateException("OutputStream unavailable")

                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                MediaSaveResult.SavedToGallery(relativeDir)
            } catch (t: Throwable) {
                runCatching { resolver.delete(itemUri, null, null) }
                throw t
            }
        }.getOrElse { err ->
            MediaSaveResult.Failed(err.localizedMessage ?: "Ошибка сохранения")
        }
    }
}
