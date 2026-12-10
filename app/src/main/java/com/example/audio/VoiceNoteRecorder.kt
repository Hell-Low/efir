package com.example.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File
import java.util.UUID

data class RecordedVoiceNote(
    val file: File,
    val durationMs: Long,
    val sizeBytes: Long
)

class VoiceNoteRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L

    @Volatile
    var isRecording: Boolean = false
        private set

    fun startRecording(): Boolean {
        if (isRecording) return false
        val dir = File(context.filesDir, "p2p_media").apply {
            if (!exists()) mkdirs()
        }
        val dest = File(dir, "voice_${UUID.randomUUID()}.m4a")
        val mr = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        }.getOrNull() ?: return false

        return runCatching {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(48_000)
            mr.setAudioSamplingRate(24_000)
            mr.setOutputFile(dest.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            outputFile = dest
            startedAtMs = System.currentTimeMillis()
            isRecording = true
            true
        }.getOrElse {
            runCatching { mr.release() }
            runCatching { dest.delete() }
            false
        }
    }

    fun pollAmplitude(): Float {
        if (!isRecording) return 0f
        val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        return (amp / 18000f).coerceIn(0f, 1f)
    }

    fun elapsedMs(): Long {
        if (!isRecording) return 0L
        return (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
    }

    fun stopAndFinish(): RecordedVoiceNote? {
        if (!isRecording) return null
        isRecording = false
        val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val file = outputFile
        val mr = recorder
        recorder = null
        outputFile = null

        runCatching { mr?.stop() }
        runCatching { mr?.release() }

        if (file == null || !file.exists() || durationMs < 400L || file.length() < 256L) {
            runCatching { file?.delete() }
            return null
        }
        return RecordedVoiceNote(
            file = file,
            durationMs = durationMs,
            sizeBytes = file.length()
        )
    }

    fun cancel() {
        isRecording = false
        val file = outputFile
        val mr = recorder
        recorder = null
        outputFile = null
        runCatching { mr?.stop() }
        runCatching { mr?.release() }
        runCatching { file?.delete() }
    }
}
