package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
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
import com.example.model.AudioRouteMode
import com.example.p2p.PeerE2eeCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
    private var udpReceiveJob: Job? = null
    private var playbackJob: Job? = null

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private var ringtone: Ringtone? = null

    private val videoDecodeExecutor = Executors.newSingleThreadExecutor()
    private val latestPendingVideoSeq = AtomicInteger(-1)
    private val videoFrameIdGen = AtomicInteger(1)
    private val sessionGen = AtomicLong(0L)
    private val pendingDirectFragments = ConcurrentHashMap<Int, DirectFragmentBuffer>()
    private val audioPlaybackQueue = LinkedBlockingQueue<ByteArray>(48)

    private val _remoteVideoFrame = MutableStateFlow<Bitmap?>(null)
    val remoteVideoFrame: StateFlow<Bitmap?> = _remoteVideoFrame.asStateFlow()

    @Volatile
    private var activeRemotePeerId: String = ""

    @Volatile
    private var activeRemoteAddress: InetAddress? = null

    @Volatile
    private var activeRemoteUdpPort: Int = 0

    @Volatile
    private var preferTunnelTransport: Boolean = false

    @Volatile
    private var tunnelSender: ((ByteArray) -> Boolean)? = null

    @Volatile
    private var lastDirectRxAtMs: Long = 0L

    @Volatile
    private var callStartedAtMs: Long = 0L

    @Volatile
    private var isCallActive = false

    @Volatile
    private var isMuted = false

    @Volatile
    private var currentAudioRoute = AudioRouteMode.AUTO

    @Volatile
    private var noiseSuppressionEnabled = true

    @Volatile
    private var echoCancelerEnabled = true

    @Volatile
    private var localLevel = 0f

    @Volatile
    private var remoteLevel = 0f

    @Volatile
    private var videoFrameSeq = 0

    @Volatile
    private var activeCallKey: SecretKey? = null

    private class DirectFragmentBuffer(
        val totalFrags: Int,
        val createdAtMs: Long = System.currentTimeMillis()
    ) {
        private val parts = arrayOfNulls<ByteArray>(totalFrags)
        private var received = 0

        @Synchronized
        fun addPart(index: Int, data: ByteArray): ByteArray? {
            if (index !in parts.indices) return null
            if (parts[index] == null) {
                parts[index] = data
                received++
            }
            if (received < totalFrags) return null
            val out = ByteArrayOutputStream()
            for (p in parts) {
                if (p == null) return null
                out.write(p)
            }
            return out.toByteArray()
        }
    }

    fun ensureSocketOpen(): Int {
        val existing = udpSocket
        if (existing != null && !existing.isClosed) {
            return existing.localPort
        }
        val socket = DatagramSocket(0).apply {
            soTimeout = SOCKET_POLL_TIMEOUT_MS
            runCatching { receiveBufferSize = 256 * 1024 }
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
        remotePeerId: String,
        remoteHost: String,
        remoteUdpPort: Int,
        speakerDefault: Boolean = false,
        sessionCallKey: SecretKey? = null,
        preferTunnel: Boolean = false,
        tunnelSendFn: ((ByteArray) -> Boolean)? = null
    ) {
        stopAudioSession()
        val hasDirectTarget = remoteHost.isNotBlank() &&
            remoteHost != "0.0.0.0" &&
            !remoteHost.startsWith("127.") &&
            remoteUdpPort > 0

        if (!hasDirectTarget && tunnelSendFn == null) return

        val gen = sessionGen.incrementAndGet()
        ensureSocketOpen()

        activeRemotePeerId = remotePeerId
        activeRemoteAddress = if (hasDirectTarget) {
            runCatching { InetAddress.getByName(remoteHost) }.getOrNull()
        } else {
            null
        }
        activeRemoteUdpPort = if (hasDirectTarget) remoteUdpPort else 0
        activeCallKey = sessionCallKey
        preferTunnelTransport = preferTunnel || activeRemoteAddress == null
        tunnelSender = tunnelSendFn
        lastDirectRxAtMs = 0L
        callStartedAtMs = System.currentTimeMillis()
        isCallActive = true
        isMuted = false
        currentAudioRoute = if (speakerDefault) AudioRouteMode.SPEAKER else AudioRouteMode.AUTO
        localLevel = 0f
        remoteLevel = 0f
        videoFrameSeq = 0
        pendingDirectFragments.clear()
        audioPlaybackQueue.clear()
        _remoteVideoFrame.value = null

        requestCallAudioFocus()
        applyAudioRoute(currentAudioRoute)

        udpReceiveJob = scope.launch(Dispatchers.IO) {
            runUdpReceiveLoop(gen)
        }
        playbackJob = scope.launch(Dispatchers.IO) {
            runAudioPlaybackLoop(gen)
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMicPermission) {
            captureJob = scope.launch(Dispatchers.IO) {
                runCaptureLoop(gen)
            }
        } else {
            Log.w(TAG, "RECORD_AUDIO permission missing; capture disabled")
        }
    }

    fun updateSessionCallKey(sessionCallKey: SecretKey?) {
        if (isCallActive && sessionCallKey != null) {
            activeCallKey = sessionCallKey
        }
    }

    fun handleTunnelMediaPacket(senderPeerId: String, mediaBytes: ByteArray) {
        if (!isCallActive) return
        if (activeRemotePeerId.isNotBlank() && senderPeerId != activeRemotePeerId) return
        processInboundPacket(mediaBytes, mediaBytes.size)
    }

    fun sendVideoFrameJpeg(jpegBytes: ByteArray) {
        if (!isCallActive) return
        if (jpegBytes.isEmpty() || jpegBytes.size > 48_000) return

        val key = activeCallKey
        val seq = videoFrameSeq++
        val payload = if (key != null) {
            val plain = ByteArray(4 + jpegBytes.size)
            ByteBuffer.wrap(plain, 0, 4).putInt(seq)
            System.arraycopy(jpegBytes, 0, plain, 4, jpegBytes.size)
            val encrypted = PeerE2eeCrypto.encryptBytes(plain, plain.size, key)
            ByteArray(4 + encrypted.size).apply {
                this[0] = EV_MAGIC_0
                this[1] = EV_MAGIC_1
                this[2] = EV_MAGIC_2
                this[3] = EV_MAGIC_3
                System.arraycopy(encrypted, 0, this, 4, encrypted.size)
            }
        } else {
            ByteArray(HEADER_SIZE + jpegBytes.size).apply {
                this[0] = V_MAGIC_0
                this[1] = V_MAGIC_1
                this[2] = V_MAGIC_2
                this[3] = V_MAGIC_3
                ByteBuffer.wrap(this, 4, 4).putInt(seq)
                System.arraycopy(jpegBytes, 0, this, HEADER_SIZE, jpegBytes.size)
            }
        }

        sendMediaPayload(payload)
    }

    fun setMuted(muted: Boolean) {
        isMuted = muted
        if (muted) {
            localLevel = 0f
            onLevelsUpdated(0f, remoteLevel)
        }
    }

    fun setAudioRouteMode(mode: AudioRouteMode) {
        currentAudioRoute = mode
        applyAudioRoute(mode)
    }

    @Suppress("DEPRECATION")
    fun setSpeakerphoneOn(enabled: Boolean) {
        setAudioRouteMode(if (enabled) AudioRouteMode.SPEAKER else AudioRouteMode.EARPIECE)
    }

    fun setNoiseSuppressionEnabled(enabled: Boolean) {
        noiseSuppressionEnabled = enabled
        runCatching { noiseSuppressor?.enabled = enabled }
    }

    fun setEchoCancelerEnabled(enabled: Boolean) {
        echoCancelerEnabled = enabled
        runCatching { echoCanceler?.enabled = enabled }
    }

    @Suppress("DEPRECATION")
    fun hasBluetoothOrHeadsetConnected(): Boolean {
        val manager = audioManager ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager.availableCommunicationDevices.any {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                }
            } else {
                manager.isBluetoothScoOn || manager.isWiredHeadsetOn
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun requestCallAudioFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                audioFocusRequest = req
                manager.requestAudioFocus(req)
            } else {
                manager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonCallAudioFocus() {
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { manager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                manager.abandonAudioFocus(null)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyAudioRoute(mode: AudioRouteMode) {
        val manager = audioManager ?: return
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = manager.availableCommunicationDevices
                when (mode) {
                    AudioRouteMode.SPEAKER -> {
                        val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        if (speaker != null) {
                            manager.setCommunicationDevice(speaker)
                        } else {
                            manager.isSpeakerphoneOn = true
                        }
                    }
                    AudioRouteMode.BLUETOOTH -> {
                        val bt = devices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                        }
                        if (bt != null) {
                            manager.setCommunicationDevice(bt)
                        } else {
                            manager.clearCommunicationDevice()
                            manager.isSpeakerphoneOn = false
                        }
                    }
                    AudioRouteMode.EARPIECE -> {
                        val earpiece = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                        if (earpiece != null) {
                            manager.setCommunicationDevice(earpiece)
                        } else {
                            manager.clearCommunicationDevice()
                            manager.isSpeakerphoneOn = false
                        }
                    }
                    AudioRouteMode.AUTO -> {
                        val headset = devices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                        }
                        if (headset != null) {
                            manager.setCommunicationDevice(headset)
                        } else {
                            manager.clearCommunicationDevice()
                            manager.isSpeakerphoneOn = false
                        }
                    }
                }
            } else {
                when (mode) {
                    AudioRouteMode.SPEAKER -> {
                        if (manager.isBluetoothScoOn) manager.stopBluetoothSco()
                        manager.isBluetoothScoOn = false
                        manager.isSpeakerphoneOn = true
                    }
                    AudioRouteMode.BLUETOOTH -> {
                        manager.isSpeakerphoneOn = false
                        runCatching { manager.startBluetoothSco() }
                        manager.isBluetoothScoOn = true
                    }
                    AudioRouteMode.EARPIECE -> {
                        if (manager.isBluetoothScoOn) manager.stopBluetoothSco()
                        manager.isBluetoothScoOn = false
                        manager.isSpeakerphoneOn = false
                    }
                    AudioRouteMode.AUTO -> {
                        manager.isSpeakerphoneOn = false
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runCaptureLoop(gen: Long) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 4)

        val record = createAudioRecordWithFallback(minBuf) ?: return
        audioRecord = record

        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = echoCancelerEnabled
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = noiseSuppressionEnabled
                }
            }
        }

        val pcmBuffer = ByteArray(FRAME_BYTES)
        val packetBuffer = ByteArray(HEADER_SIZE + FRAME_BYTES)
        val plainAudioPayload = ByteArray(4 + FRAME_BYTES)
        var seq = 0
        var lastKeepaliveAt = 0L

        try {
            record.startRecording()
            while (isCallActive && sessionGen.get() == gen && scope.isActive) {
                val read = record.read(pcmBuffer, 0, pcmBuffer.size)
                if (read <= 0) continue

                if (isMuted) {
                    val now = System.currentTimeMillis()
                    if (now - lastKeepaliveAt > 250L) {
                        lastKeepaliveAt = now
                        sendAudioPayload(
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

                sendAudioPayload(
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

    @SuppressLint("MissingPermission")
    private fun createAudioRecordWithFallback(minBuf: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun sendAudioPayload(
        seq: Int,
        pcm: ByteArray,
        length: Int,
        plainScratch: ByteArray,
        legacyBuf: ByteArray
    ) {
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
            sendMediaPayload(out)
        } else {
            val packetLen = buildPacket(
                dst = legacyBuf,
                seq = seq,
                pcm = pcm,
                length = length
            )
            val copy = legacyBuf.copyOf(packetLen)
            sendMediaPayload(copy)
        }
    }

    private fun sendMediaPayload(payload: ByteArray) {
        if (!isCallActive || payload.isEmpty()) return

        val tunnelFn = tunnelSender
        val directAddr = activeRemoteAddress
        val directPort = activeRemoteUdpPort
        val socket = udpSocket

        val sentTunnelFirst = if (preferTunnelTransport && tunnelFn != null) {
            tunnelFn(payload)
        } else {
            false
        }

        if (directAddr != null && directPort > 0 && socket != null && !socket.isClosed) {
            if (payload.size <= MAX_DIRECT_UDP_PAYLOAD_BYTES) {
                runCatching {
                    socket.send(DatagramPacket(payload, payload.size, directAddr, directPort))
                }
            } else {
                val fragments = buildDirectFragments(
                    frameId = videoFrameIdGen.incrementAndGet(),
                    payload = payload
                )
                for (frag in fragments) {
                    runCatching {
                        socket.send(DatagramPacket(frag, frag.size, directAddr, directPort))
                    }
                }
            }
        }

        // Fallback/mirror over tunnel until direct UDP is confirmed working (or if direct drops)
        if (!sentTunnelFirst && tunnelFn != null) {
            val now = System.currentTimeMillis()
            val directUnverified = lastDirectRxAtMs == 0L || (now - lastDirectRxAtMs > 4_000L)
            if (preferTunnelTransport || directUnverified) {
                tunnelFn(payload)
            }
        }
    }

    private fun runUdpReceiveLoop(gen: Long) {
        val recvBuf = ByteArray(64 * 1024)
        var lastCleanupAt = System.currentTimeMillis()

        while (isCallActive && sessionGen.get() == gen && scope.isActive) {
            val socket = udpSocket ?: break
            if (socket.isClosed) break
            val packet = DatagramPacket(recvBuf, recvBuf.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                val now = System.currentTimeMillis()
                if (now - lastCleanupAt > 2000L) {
                    lastCleanupAt = now
                    pendingDirectFragments.entries.removeIf { now - it.value.createdAtMs > DIRECT_FRAG_TTL_MS }
                }
                continue
            } catch (t: Throwable) {
                Log.d(TAG, "UDP receive ended: ${t.message}")
                break
            }

            if (!isCallActive || sessionGen.get() != gen) break
            val len = packet.length
            if (len < 4) continue

            // Remember that peer UDP reached us directly and refresh direct target if needed
            lastDirectRxAtMs = System.currentTimeMillis()
            val pktAddr = packet.address
            if (pktAddr != null && !pktAddr.isLoopbackAddress && packet.port > 0) {
                if (activeRemoteAddress == null || activeRemoteUdpPort <= 0) {
                    activeRemoteAddress = pktAddr
                    activeRemoteUdpPort = packet.port
                }
            }

            processInboundPacket(recvBuf, len)
        }
    }

    private fun runAudioPlaybackLoop(gen: Long) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES * 10)

        val track = runCatching {
            val builder = AudioTrack.Builder()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            builder.build()
        }.getOrNull() ?: return

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return
        }
        audioTrack = track

        try {
            track.play()
            while (isCallActive && sessionGen.get() == gen && scope.isActive) {
                val pcm = audioPlaybackQueue.poll(150L, TimeUnit.MILLISECONDS) ?: continue
                if (!isCallActive || sessionGen.get() != gen) break
                if (pcm.isEmpty()) {
                    remoteLevel *= 0.6f
                    onLevelsUpdated(localLevel, remoteLevel)
                    continue
                }
                val amplitude = computeNormalizedAmplitude(pcm, pcm.size, offset = 0)
                remoteLevel = remoteLevel * 0.5f + amplitude * 0.5f
                onLevelsUpdated(localLevel, remoteLevel)
                track.write(pcm, 0, pcm.size)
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

    private fun processInboundPacket(buf: ByteArray, len: Int) {
        if (len < 4) return

        if (hasFragMagic(buf)) {
            if (len < FRAG_HEADER_SIZE) return
            val meta = ByteBuffer.wrap(buf, 4, 8)
            val frameId = meta.getInt()
            val fragIdx = meta.getShort().toInt() and 0xFFFF
            val totalFrags = meta.getShort().toInt() and 0xFFFF
            if (totalFrags !in 1..64 || fragIdx !in 0 until totalFrags) return

            val chunk = buf.copyOfRange(FRAG_HEADER_SIZE, len)
            val fragBuf = pendingDirectFragments.getOrPut(frameId) {
                DirectFragmentBuffer(totalFrags)
            }
            val assembled = fragBuf.addPart(fragIdx, chunk) ?: return
            pendingDirectFragments.remove(frameId)
            processInboundPacket(assembled, assembled.size)
            return
        }

        if (len < HEADER_SIZE) return
        val key = activeCallKey

        if (hasEncVideoMagic(buf)) {
            if (key == null) return
            val plain = PeerE2eeCrypto.decryptBytes(buf, 4, len - 4, key) ?: return
            if (plain.size > 68) {
                val seq = ByteBuffer.wrap(plain, 0, 4).getInt()
                scheduleVideoDecode(seq, plain, 4, plain.size - 4)
            }
            return
        }

        if (hasEncAudioMagic(buf)) {
            if (key == null) return
            val plain = PeerE2eeCrypto.decryptBytes(buf, 4, len - 4, key) ?: return
            if (plain.size < 4) return
            val pcmLen = plain.size - 4
            val pcmCopy = if (pcmLen > 0) plain.copyOfRange(4, plain.size) else ByteArray(0)
            enqueueAudioPcm(pcmCopy)
            return
        }

        // Reject unencrypted fallback packets when an E2EE session key is active
        if (key != null) return

        if (hasVideoMagic(buf)) {
            val jpegLen = len - HEADER_SIZE
            if (jpegLen > 64) {
                val seq = ByteBuffer.wrap(buf, 4, 4).getInt()
                scheduleVideoDecode(seq, buf, HEADER_SIZE, jpegLen)
            }
            return
        }

        if (!hasMagic(buf)) return
        val pcmLen = len - HEADER_SIZE
        val pcmCopy = if (pcmLen > 0) buf.copyOfRange(HEADER_SIZE, len) else ByteArray(0)
        enqueueAudioPcm(pcmCopy)
    }

    private fun enqueueAudioPcm(pcm: ByteArray) {
        if (!audioPlaybackQueue.offer(pcm)) {
            audioPlaybackQueue.poll()
            audioPlaybackQueue.offer(pcm)
        }
    }

    private fun scheduleVideoDecode(seq: Int, src: ByteArray, offset: Int, length: Int) {
        latestPendingVideoSeq.set(seq)
        val jpegCopy = src.copyOfRange(offset, offset + length)
        val expectedGen = sessionGen.get()
        videoDecodeExecutor.execute {
            if (!isCallActive || sessionGen.get() != expectedGen) return@execute
            // Skip obsolete frames if a newer video frame already arrived
            if (seq != latestPendingVideoSeq.get()) return@execute
            val bmp = runCatching {
                BitmapFactory.decodeByteArray(jpegCopy, 0, jpegCopy.size)
            }.getOrNull()
            if (bmp != null && isCallActive && sessionGen.get() == expectedGen) {
                _remoteVideoFrame.value = bmp
            }
        }
    }

    fun stopAudioSession() {
        isCallActive = false
        sessionGen.incrementAndGet()
        activeCallKey = null
        activeRemotePeerId = ""
        activeRemoteAddress = null
        activeRemoteUdpPort = 0
        preferTunnelTransport = false
        tunnelSender = null
        lastDirectRxAtMs = 0L
        pendingDirectFragments.clear()
        audioPlaybackQueue.clear()
        _remoteVideoFrame.value = null
        captureJob?.cancel()
        udpReceiveJob?.cancel()
        playbackJob?.cancel()
        captureJob = null
        udpReceiveJob = null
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

        abandonCallAudioFocus()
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
        runCatching { videoDecodeExecutor.shutdownNow() }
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

    private fun hasFragMagic(buf: ByteArray): Boolean =
        buf[0] == FRAG_MAGIC_0 && buf[1] == FRAG_MAGIC_1 && buf[2] == FRAG_MAGIC_2 && buf[3] == FRAG_MAGIC_3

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
        private const val FRAG_HEADER_SIZE = 12
        private const val MAX_DIRECT_UDP_PAYLOAD_BYTES = 1050
        private const val DIRECT_FRAG_CHUNK_BYTES = 960
        private const val SOCKET_POLL_TIMEOUT_MS = 350
        private const val DIRECT_FRAG_TTL_MS = 2500L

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
        private const val FRAG_MAGIC_0 = 'C'.code.toByte()
        private const val FRAG_MAGIC_1 = 'F'.code.toByte()
        private const val FRAG_MAGIC_2 = '2'.code.toByte()
        private const val FRAG_MAGIC_3 = 'P'.code.toByte()

        internal fun buildDirectFragments(frameId: Int, payload: ByteArray): List<ByteArray> {
            val totalFrags = (payload.size + DIRECT_FRAG_CHUNK_BYTES - 1) / DIRECT_FRAG_CHUNK_BYTES
            if (totalFrags <= 0 || totalFrags > 64) return emptyList()
            val out = ArrayList<ByteArray>(totalFrags)
            var offset = 0
            for (idx in 0 until totalFrags) {
                val len = minOf(DIRECT_FRAG_CHUNK_BYTES, payload.size - offset)
                val pkt = ByteArray(FRAG_HEADER_SIZE + len)
                pkt[0] = FRAG_MAGIC_0
                pkt[1] = FRAG_MAGIC_1
                pkt[2] = FRAG_MAGIC_2
                pkt[3] = FRAG_MAGIC_3
                val meta = ByteBuffer.wrap(pkt, 4, 8)
                meta.putInt(frameId)
                meta.putShort(idx.toShort())
                meta.putShort(totalFrags.toShort())
                System.arraycopy(payload, offset, pkt, FRAG_HEADER_SIZE, len)
                offset += len
                out += pkt
            }
            return out
        }
    }
}
