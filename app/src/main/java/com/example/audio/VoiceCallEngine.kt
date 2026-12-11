package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.p2p.PeerE2eeCrypto
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import javax.crypto.SecretKey
import kotlin.math.abs
import kotlin.math.min

class VoiceCallEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onLevelsUpdated: (localLevel: Float, remoteLevel: Float) -> Unit
) {
    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var udpSocket: DatagramSocket? = null
    private var captureJob: Job? = null
    private var playbackJob: Job? = null

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private var ringtone: Ringtone? = null

    private val _remoteVideoFrame = MutableStateFlow<Bitmap?>(null)
    val remoteVideoFrame: StateFlow<Bitmap?> = _remoteVideoFrame.asStateFlow()

    @Volatile
    private var activeRemoteAddress: InetAddress? = null

    @Volatile
    private var activeRemoteUdpPort: Int = 0

    @Volatile
    private var isCallActive = false

    @Volatile
    private var isMuted = false

    @Volatile
    private var localLevel = 0f

    @Volatile
    private var remoteLevel = 0f

    @Volatile
    private var videoFrameSeq = 0

    @Volatile
    private var activeCallKey: SecretKey? = null

    fun ensureSocketOpen(): Int {
        val existing = udpSocket
        if (existing != null && !existing.isClosed) {
            return existing.localPort
        }
        val socket = DatagramSocket(0).apply {
            soTimeout = 0
        }
        udpSocket = socket
        return socket.localPort
    }

    fun startRingtoneAlert() {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(context, uri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    isLooping = true
                }
                play()
            }
        }
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 400, 600), 0)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 400, 600), 0)
            }
        }
    }

    fun stopRingtoneAlert() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.cancel()
        }
    }

    @SuppressLint("MissingPermission")
    fun startAudioSession(
        remoteHost: String,
        remoteUdpPort: Int,
        speakerDefault: Boolean = false,
        sessionCallKey: SecretKey? = null
    ) {
        stopAudioSession()
        if (remoteUdpPort <= 0) return

        ensureSocketOpen()
        activeRemoteAddress = runCatching { InetAddress.getByName(remoteHost) }.getOrNull()
        activeRemoteUdpPort = remoteUdpPort
        activeCallKey = sessionCallKey
        isCallActive = true
        isMuted = false
        localLevel = 0f
        remoteLevel = 0f
        _remoteVideoFrame.value = null

        configureAudioRouting(speakerOn = speakerDefault)

        playbackJob = scope.launch(Dispatchers.IO) {
            runPlaybackLoop()
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMicPermission) {
            captureJob = scope.launch(Dispatchers.IO) {
                runCaptureLoop(remoteHost, remoteUdpPort)
            }
        } else {
            Log.w(TAG, "RECORD_AUDIO permission missing; capture disabled")
        }
    }

    fun sendVideoFrameJpeg(jpegBytes: ByteArray) {
        if (!isCallActive) return
        val addr = activeRemoteAddress ?: return
        val port = activeRemoteUdpPort
        val socket = udpSocket ?: return
        if (port <= 0 || jpegBytes.isEmpty() || jpegBytes.size > 48_000) return

        val key = activeCallKey
        val seq = videoFrameSeq++
        if (key != null) {
            val plain = ByteArray(4 + jpegBytes.size)
            ByteBuffer.wrap(plain, 0, 4).putInt(seq)
            System.arraycopy(jpegBytes, 0, plain, 4, jpegBytes.size)
            val encrypted = PeerE2eeCrypto.encryptBytes(plain, plain.size, key)
            val out = ByteArray(4 + encrypted.size)
            out[0] = EV_MAGIC_0
            out[1] = EV_MAGIC_1
            out[2] = EV_MAGIC_2
            out[3] = EV_MAGIC_3
            System.arraycopy(encrypted, 0, out, 4, encrypted.size)
            runCatching {
                socket.send(DatagramPacket(out, out.size, addr, port))
            }
        } else {
            val packetBuf = ByteArray(HEADER_SIZE + jpegBytes.size)
            packetBuf[0] = V_MAGIC_0
            packetBuf[1] = V_MAGIC_1
            packetBuf[2] = V_MAGIC_2
            packetBuf[3] = V_MAGIC_3
            ByteBuffer.wrap(packetBuf, 4, 4).putInt(seq)
            System.arraycopy(jpegBytes, 0, packetBuf, HEADER_SIZE, jpegBytes.size)

            runCatching {
                socket.send(DatagramPacket(packetBuf, packetBuf.size, addr, port))
            }
        }
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        if (muted) {
            localLevel = 0f
            onLevelsUpdated(0f, remoteLevel)
        }
    }

    @Suppress("DEPRECATION")
    fun setSpeakerphoneOn(enabled: Boolean) {
        configureAudioRouting(speakerOn = enabled)
    }

    @Suppress("DEPRECATION")
    private fun configureAudioRouting(speakerOn: Boolean) {
        val manager = audioManager ?: return
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val targetType = if (speakerOn) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val device = manager.availableCommunicationDevices
                    .firstOrNull { it.type == targetType }
                if (device != null) {
                    manager.setCommunicationDevice(device)
                } else {
                    manager.isSpeakerphoneOn = speakerOn
                }
            } else {
                manager.isSpeakerphoneOn = speakerOn
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runCaptureLoop(remoteHost: String, remoteUdpPort: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 4)

        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        }.getOrNull() ?: return

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }
        audioRecord = record

        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }

        val remoteAddress = runCatching { InetAddress.getByName(remoteHost) }.getOrNull() ?: return
        val pcmBuffer = ByteArray(FRAME_BYTES)
        val packetBuffer = ByteArray(HEADER_SIZE + FRAME_BYTES)
        val plainAudioPayload = ByteArray(4 + FRAME_BYTES)
        var seq = 0
        var lastKeepaliveAt = 0L

        try {
            record.startRecording()
            while (isCallActive && scope.isActive) {
                val read = record.read(pcmBuffer, 0, pcmBuffer.size)
                if (read <= 0) continue

                if (isMuted) {
                    val now = System.currentTimeMillis()
                    if (now - lastKeepaliveAt > 250L) {
                        lastKeepaliveAt = now
                        sendAudioUdpPacket(
                            socket = udpSocket,
                            addr = remoteAddress,
                            port = remoteUdpPort,
                            seq = seq++,
                            pcm = pcmBuffer,
                            length = 0,
                            plainScratch = plainAudioPayload,
                            legacyBuf = packetBuffer
                        )
                    }
                    localLevel = 0f
                    onLevelsUpdated(0f, remoteLevel)
                    continue
                }

                val amplitude = computeNormalizedAmplitude(pcmBuffer, read)
                localLevel = localLevel * 0.5f + amplitude * 0.5f
                onLevelsUpdated(localLevel, remoteLevel)

                sendAudioUdpPacket(
                    socket = udpSocket,
                    addr = remoteAddress,
                    port = remoteUdpPort,
                    seq = seq++,
                    pcm = pcmBuffer,
                    length = read,
                    plainScratch = plainAudioPayload,
                    legacyBuf = packetBuffer
                )
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Capture loop ended: ${t.message}")
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            if (audioRecord === record) {
                audioRecord = null
            }
        }
    }

    private fun sendAudioUdpPacket(
        socket: DatagramSocket?,
        addr: InetAddress,
        port: Int,
        seq: Int,
        pcm: ByteArray,
        length: Int,
        plainScratch: ByteArray,
        legacyBuf: ByteArray
    ) {
        if (socket == null) return
        val key = activeCallKey
        if (key != null) {
            ByteBuffer.wrap(plainScratch, 0, 4).putInt(seq)
            if (length > 0) {
                System.arraycopy(pcm, 0, plainScratch, 4, length)
            }
            val encrypted = PeerE2eeCrypto.encryptBytes(plainScratch, 4 + length, key)
            val out = ByteArray(4 + encrypted.size)
            out[0] = EA_MAGIC_0
            out[1] = EA_MAGIC_1
            out[2] = EA_MAGIC_2
            out[3] = EA_MAGIC_3
            System.arraycopy(encrypted, 0, out, 4, encrypted.size)
            socket.send(DatagramPacket(out, out.size, addr, port))
        } else {
            val packetLen = buildPacket(
                dst = legacyBuf,
                seq = seq,
                pcm = pcm,
                length = length
            )
            socket.send(DatagramPacket(legacyBuf, packetLen, addr, port))
        }
    }

    private fun runPlaybackLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 4)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return
        }
        audioTrack = track

        val recvBuf = ByteArray(64 * 1024)
        try {
            track.play()
            while (isCallActive && scope.isActive) {
                val socket = udpSocket ?: break
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(packet)
                if (!isCallActive) break
                if (packet.length < HEADER_SIZE) continue

                val key = activeCallKey
                if (hasEncVideoMagic(recvBuf)) {
                    if (key == null) continue
                    val plain = PeerE2eeCrypto.decryptBytes(recvBuf, 4, packet.length - 4, key) ?: continue
                    if (plain.size > 68) {
                        val bmp = BitmapFactory.decodeByteArray(plain, 4, plain.size - 4)
                        if (bmp != null) {
                            _remoteVideoFrame.value = bmp
                        }
                    }
                    continue
                }

                if (hasEncAudioMagic(recvBuf)) {
                    if (key == null) continue
                    val plain = PeerE2eeCrypto.decryptBytes(recvBuf, 4, packet.length - 4, key) ?: continue
                    if (plain.size < 4) continue
                    val pcmLen = plain.size - 4
                    if (pcmLen <= 0) {
                        remoteLevel *= 0.6f
                        onLevelsUpdated(localLevel, remoteLevel)
                        continue
                    }
                    val amplitude = computeNormalizedAmplitude(plain, pcmLen, offset = 4)
                    remoteLevel = remoteLevel * 0.5f + amplitude * 0.5f
                    onLevelsUpdated(localLevel, remoteLevel)
                    track.write(plain, 4, pcmLen)
                    continue
                }

                // Reject unencrypted fallback packets when an E2EE session key is active
                if (key != null) continue

                if (hasVideoMagic(recvBuf)) {
                    val jpegLen = packet.length - HEADER_SIZE
                    if (jpegLen > 64) {
                        val bmp = BitmapFactory.decodeByteArray(recvBuf, HEADER_SIZE, jpegLen)
                        if (bmp != null) {
                            _remoteVideoFrame.value = bmp
                        }
                    }
                    continue
                }

                if (!hasMagic(recvBuf)) continue

                val pcmLen = packet.length - HEADER_SIZE
                if (pcmLen <= 0) {
                    remoteLevel *= 0.6f
                    onLevelsUpdated(localLevel, remoteLevel)
                    continue
                }

                val amplitude = computeNormalizedAmplitude(recvBuf, pcmLen, offset = HEADER_SIZE)
                remoteLevel = remoteLevel * 0.5f + amplitude * 0.5f
                onLevelsUpdated(localLevel, remoteLevel)

                track.write(recvBuf, HEADER_SIZE, pcmLen)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Playback loop ended: ${t.message}")
        } finally {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
            if (audioTrack === track) {
                audioTrack = null
            }
        }
    }

    fun stopAudioSession() {
        isCallActive = false
        activeCallKey = null
        activeRemoteAddress = null
        activeRemoteUdpPort = 0
        _remoteVideoFrame.value = null
        captureJob?.cancel()
        playbackJob?.cancel()
        captureJob = null
        playbackJob = null

        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null

        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null

        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null

        runCatching {
            audioManager?.let { manager ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    manager.clearCommunicationDevice()
                }
                @Suppress("DEPRECATION")
                manager.isSpeakerphoneOn = false
                manager.mode = AudioManager.MODE_NORMAL
            }
        }
        localLevel = 0f
        remoteLevel = 0f
    }

    fun releaseAll() {
        stopRingtoneAlert()
        stopAudioSession()
        runCatching { udpSocket?.close() }
        udpSocket = null
    }

    private fun buildPacket(dst: ByteArray, seq: Int, pcm: ByteArray, length: Int): Int {
        dst[0] = MAGIC_0
        dst[1] = MAGIC_1
        dst[2] = MAGIC_2
        dst[3] = MAGIC_3
        ByteBuffer.wrap(dst, 4, 4).putInt(seq)
        if (length > 0) {
            System.arraycopy(pcm, 0, dst, HEADER_SIZE, length)
        }
        return HEADER_SIZE + length
    }

    private fun hasMagic(buf: ByteArray): Boolean =
        buf[0] == MAGIC_0 && buf[1] == MAGIC_1 && buf[2] == MAGIC_2 && buf[3] == MAGIC_3

    private fun hasVideoMagic(buf: ByteArray): Boolean =
        buf[0] == V_MAGIC_0 && buf[1] == V_MAGIC_1 && buf[2] == V_MAGIC_2 && buf[3] == V_MAGIC_3

    private fun hasEncAudioMagic(buf: ByteArray): Boolean =
        buf[0] == EA_MAGIC_0 && buf[1] == EA_MAGIC_1 && buf[2] == EA_MAGIC_2 && buf[3] == EA_MAGIC_3

    private fun hasEncVideoMagic(buf: ByteArray): Boolean =
        buf[0] == EV_MAGIC_0 && buf[1] == EV_MAGIC_1 && buf[2] == EV_MAGIC_2 && buf[3] == EV_MAGIC_3

    private fun computeNormalizedAmplitude(buf: ByteArray, length: Int, offset: Int = 0): Float {
        if (length < 2) return 0f
        var sumAbs = 0L
        val samples = length / 2
        var i = 0
        while (i + 1 < length) {
            val lo = buf[offset + i].toInt() and 0xFF
            val hi = buf[offset + i + 1].toInt()
            val sample = (hi shl 8) or lo
            sumAbs += abs(sample)
            i += 2
        }
        val avg = sumAbs.toFloat() / samples.coerceAtLeast(1)
        return min(1f, avg / 4500f)
    }

    companion object {
        private const val TAG = "VoiceCallEngine"
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SAMPLES = 320 // 20 ms
        private const val FRAME_BYTES = FRAME_SAMPLES * 2
        private const val HEADER_SIZE = 8
        private const val MAGIC_0 = 'E'.code.toByte()
        private const val MAGIC_1 = 'P'.code.toByte()
        private const val MAGIC_2 = '2'.code.toByte()
        private const val MAGIC_3 = 'P'.code.toByte()
        private const val V_MAGIC_0 = 'V'.code.toByte()
        private const val V_MAGIC_1 = 'P'.code.toByte()
        private const val V_MAGIC_2 = '2'.code.toByte()
        private const val V_MAGIC_3 = 'P'.code.toByte()
        private const val EA_MAGIC_0 = 'E'.code.toByte()
        private const val EA_MAGIC_1 = 'C'.code.toByte()
        private const val EA_MAGIC_2 = '2'.code.toByte()
        private const val EA_MAGIC_3 = 'P'.code.toByte()
        private const val EV_MAGIC_0 = 'V'.code.toByte()
        private const val EV_MAGIC_1 = 'C'.code.toByte()
        private const val EV_MAGIC_2 = '2'.code.toByte()
        private const val EV_MAGIC_3 = 'P'.code.toByte()
    }
}
