package com.example

import com.example.model.CallState
import com.example.model.LocalNodeInfo
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import com.example.p2p.DecodedCodeType
import com.example.p2p.NetworkAddressHelper
import com.example.p2p.NodeCodeCodec
import com.example.update.GitHubReleaseInfo
import com.example.update.GitHubUpdateChecker
import com.example.vpn.MeshCrypto
import com.example.vpn.StunClient
import com.example.vpn.StunEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ExampleUnitTest {
    @Test
    fun inviteCodeEncodesAndDecodesLocalAndGlobalEndpoints() {
        val localCode = NodeCodeCodec.encode("192.168.1.42", 50500)
        assertEquals(11, localCode.length)
        assertEquals("192.168.1.42" to 50500, NodeCodeCodec.decode(localCode))

        val globalCode = NodeCodeCodec.encodeGlobal("203.0.113.77", 51500)
        assertTrue(globalCode.startsWith("G-"))
        val decodedGlobal = NodeCodeCodec.decodeEndpoint(globalCode)
        assertNotNull(decodedGlobal)
        assertEquals("203.0.113.77", decodedGlobal?.host)
        assertEquals(51500, decodedGlobal?.port)
        assertEquals(DecodedCodeType.GLOBAL_MESH_TUNNEL, decodedGlobal?.type)

        assertNull(NodeCodeCodec.decode("INVALID"))
    }

    @Test
    fun meshCryptoEncryptsDecryptsAndDerivesSubnetIp() {
        val meshIp = MeshCrypto.deriveMeshIp("test-node-id-42")
        assertTrue(meshIp.startsWith("10.77."))

        val key = MeshCrypto.deriveKey("секретная-сеть")
        val wrongKey = MeshCrypto.deriveKey("другой-ключ")
        val payload = "Привет через Mesh-VPN".toByteArray(Charsets.UTF_8)

        val encrypted = MeshCrypto.encrypt(payload, payload.size, key)
        val decrypted = MeshCrypto.decrypt(encrypted, 0, encrypted.size, key)
        assertNotNull(decrypted)
        assertEquals("Привет через Mesh-VPN", String(decrypted!!, Charsets.UTF_8))

        assertNull(MeshCrypto.decrypt(encrypted, 0, encrypted.size, wrongKey))
    }

    @Test
    fun stunClientBuildsRequestAndParsesXorMappedResponse() {
        val txId = ByteArray(12) { (it + 1).toByte() }
        val req = StunClient.buildBindingRequest(txId)
        assertEquals(20, req.size)

        // Build synthetic RFC 5389 Binding Response with XOR-MAPPED-ADDRESS for 198.51.100.25:42123
        val magic = 0x2112A442
        val targetIp = (198 shl 24) or (51 shl 16) or (100 shl 8) or 25
        val targetPort = 42123
        val xorPort = targetPort xor (magic ushr 16)
        val xorIp = targetIp xor magic

        val resp = ByteBuffer.allocate(32).apply {
            putShort(0x0101) // Binding Response
            putShort(12)     // Attribute length
            putInt(magic)
            put(txId)
            putShort(0x0020) // XOR-MAPPED-ADDRESS
            putShort(8)
            put(0)
            put(0x01)        // IPv4
            putShort(xorPort.toShort())
            putInt(xorIp)
        }.array()

        val parsed = StunClient.parseBindingResponse(resp, resp.size, txId)
        assertEquals(StunEndpoint("198.51.100.25", 42123), parsed)
    }

    @Test
    fun localNodeInviteCodeAndNetworkHelpersWork() {
        val node = LocalNodeInfo(
            nodeId = "id-1",
            displayName = "Узел",
            localIp = "10.0.0.5",
            tcpPort = 50501,
            udpPort = 54321,
            isServerRunning = true
        )
        assertEquals("10.0.0.5" to 50501, NodeCodeCodec.decode(node.inviteCode))
        assertTrue(NetworkAddressHelper.getLocalIpv4Address().contains("."))
        assertFalse(NetworkAddressHelper.getBroadcastAddresses().isEmpty())

        val peer = PeerNode(id = "peer-1", displayName = "Алиса", host = "10.77.1.2", tcpPort = 50501)
        assertEquals(PeerConnectionState.DISCOVERED, peer.connectionState)
        val call = CallState.Connected("c1", "peer-1", "Алиса", "10.77.1.2", 44000, 1000L)
        assertFalse(call.isMuted)
    }

    @Test
    fun gitHubUpdaterParsesReposAndDetectsNewerBuilds() {
        assertEquals("user/ether-p2p", GitHubUpdateChecker.normalizeRepoSlug("user/ether-p2p"))
        assertEquals(
            "user/ether-p2p",
            GitHubUpdateChecker.normalizeRepoSlug("https://github.com/user/ether-p2p/releases")
        )
        assertNull(GitHubUpdateChecker.normalizeRepoSlug("invalid"))

        assertEquals(14, GitHubUpdateChecker.extractBuildNumber("Эфир P2P · Сборка #14"))
        assertTrue(GitHubUpdateChecker.isSemVerNewer("v1.0.2", "1.0"))
        assertFalse(GitHubUpdateChecker.isSemVerNewer("v1.0.0", "1.0"))

        val newerByBuild = GitHubReleaseInfo(
            tagName = "latest-apk",
            releaseTitle = "Эфир P2P v1.3.5 (Сборка #5)",
            releaseNotes = "Версия 1.3.5 · Сборка #5",
            apkDownloadUrl = "https://example.com/app-debug.apk",
            releaseHtmlUrl = "https://example.com",
            buildNumber = 5,
            updatedAtMs = 1_000_000L,
            assetId = 99L
        )
        assertEquals("v1.3.5 (Сборка #5)", newerByBuild.displayVersion)
        assertTrue(
            GitHubUpdateChecker.isRemoteUpdateNewer(
                remote = newerByBuild,
                currentBuildNumber = 4,
                currentBuildTimeMs = 1_000_000L,
                installedTimeMs = 1_000_000L,
                currentVersionName = "1.3.0"
            )
        )
        assertFalse(
            GitHubUpdateChecker.isRemoteUpdateNewer(
                remote = newerByBuild,
                currentBuildNumber = 5,
                currentBuildTimeMs = 1_000_000L,
                installedTimeMs = 1_000_000L,
                currentVersionName = "1.3.0"
            )
        )
        assertEquals(6, com.example.model.MessageMediaType.entries.size)

        val qrPayload = com.example.p2p.QrCodeHelper.buildQrPayload("G-K7M2P-9Q4WR")
        assertEquals("ETHERP2P:G-K7M2P-9Q4WR", qrPayload)
        assertEquals("G-K7M2P-9Q4WR", com.example.p2p.QrCodeHelper.extractInviteCode(qrPayload))
        assertEquals("", com.example.p2p.QrCodeHelper.buildQrPayload("—"))

        val room = com.example.model.GroupRoom(
            roomId = "room-42",
            name = "Команда",
            memberIds = listOf("a", "b", "c")
        )
        assertEquals("group:room-42", room.conversationId)
        assertTrue(com.example.model.GroupRoom.isGroupConversation(room.conversationId))
        assertEquals("room-42", com.example.model.GroupRoom.extractRoomId(room.conversationId))

        assertTrue(com.example.update.ChangelogData.releases.isNotEmpty())
        assertTrue(com.example.update.ChangelogData.releases.first().changes.size >= 3)

        val pickedAsset = GitHubUpdateChecker.selectNewestApkAsset(
            listOf(
                GitHubUpdateChecker.ApkAssetCandidate("app-debug.apk", "https://example.com/old.apk", 1_000L, 10L),
                GitHubUpdateChecker.ApkAssetCandidate("checksums.txt", "https://example.com/sums.txt", 9_000L, 99L),
                GitHubUpdateChecker.ApkAssetCandidate("ether-p2p-v1.3.18.apk", "https://example.com/new.apk", 2_000L, 20L)
            )
        )
        assertNotNull(pickedAsset)
        assertEquals("ether-p2p-v1.3.18.apk", pickedAsset!!.name)
        assertEquals(20L, pickedAsset.assetId)
    }

    @Test
    fun stunIsBindingResponseAndMeshCryptoEdgeCasesWork() {
        val magic = 0x2112A442
        val txId = ByteArray(12) { 7 }
        val stunResp = ByteBuffer.allocate(20).apply {
            putShort(0x0101)
            putShort(0)
            putInt(magic)
            put(txId)
        }.array()
        assertTrue(StunClient.isBindingResponse(stunResp, stunResp.size))

        val meshPacket = "MESH\u0004hello-world".toByteArray(Charsets.UTF_8)
        assertFalse(StunClient.isBindingResponse(meshPacket, meshPacket.size))
        assertFalse(StunClient.isBindingResponse(stunResp, 10))

        // Large payload (> 1KB MTU threshold) roundtrip through MeshCrypto
        val key = MeshCrypto.deriveKey("")
        val largePayload = ByteArray(4096) { (it % 251).toByte() }
        val encrypted = MeshCrypto.encrypt(largePayload, largePayload.size, key)
        val decrypted = MeshCrypto.decrypt(encrypted, 0, encrypted.size, key)
        assertNotNull(decrypted)
        assertTrue(largePayload.contentEquals(decrypted))

        // Truncated or corrupted packet returns null safely
        assertNull(MeshCrypto.decrypt(encrypted, 0, 12, key))
        val ipBytes = MeshCrypto.ipStringToBytes("10.77.15.42")
        assertNotNull(ipBytes)
        assertEquals("10.77.15.42", MeshCrypto.bytesToIpString(ipBytes!!))
    }

    @Test
    fun peerE2eeBase64RoundtripHandlesEdgeCases() {
        val emptyEncoded = com.example.p2p.PeerE2eeCrypto.encodeBase64(ByteArray(0))
        assertEquals("", emptyEncoded)
        assertTrue(com.example.p2p.PeerE2eeCrypto.decodeBase64("")?.isEmpty() == true)

        for (len in listOf(1, 2, 3, 17, 64, 255)) {
            val raw = ByteArray(len) { ((it * 37) xor 0x5A).toByte() }
            val b64 = com.example.p2p.PeerE2eeCrypto.encodeBase64(raw)
            val decoded = com.example.p2p.PeerE2eeCrypto.decodeBase64(b64)
            assertNotNull(decoded)
            assertTrue("Mismatch for length $len", raw.contentEquals(decoded))
        }

        assertNull(com.example.p2p.PeerE2eeCrypto.decodeBase64("not_valid_len"))
        assertNull(com.example.p2p.PeerE2eeCrypto.decodeBase64("@@@@"))
    }

    @Test
    fun peerE2eeKeyExchangeEncryptsMessagesAndDetectsTampering() {
        val alice = com.example.p2p.PeerE2eeManager()
        val bob = com.example.p2p.PeerE2eeManager()
        val eve = com.example.p2p.PeerE2eeManager()

        val aliceSession = alice.registerPeerPublicKey("bob-id", bob.localPublicKeyB64)
        val bobSession = bob.registerPeerPublicKey("alice-id", alice.localPublicKeyB64)

        assertNotNull(aliceSession)
        assertNotNull(bobSession)
        assertEquals(aliceSession!!.safetyFingerprint, bobSession!!.safetyFingerprint)
        assertTrue(Regex("^[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$").matches(aliceSession.safetyFingerprint))
        assertTrue(aliceSession.messageKey.encoded.contentEquals(bobSession.messageKey.encoded))
        assertTrue(aliceSession.callKey.encoded.contentEquals(bobSession.callKey.encoded))
        assertFalse(aliceSession.messageKey.encoded.contentEquals(aliceSession.callKey.encoded))

        val secretMessage = "Секретное P2P сообщение 🔐 12345"
        val encrypted = alice.encryptStringForPeer("bob-id", secretMessage)
        assertNotNull(encrypted)
        assertEquals(secretMessage, bob.decryptStringFromPeer("alice-id", encrypted!!))

        // Tampered ciphertext must fail authentication tag check
        val decodedCipher = com.example.p2p.PeerE2eeCrypto.decodeBase64(encrypted)!!
        decodedCipher[decodedCipher.lastIndex] = (decodedCipher[decodedCipher.lastIndex].toInt() xor 0x01).toByte()
        val tamperedB64 = com.example.p2p.PeerE2eeCrypto.encodeBase64(decodedCipher)
        assertNull(bob.decryptStringFromPeer("alice-id", tamperedB64))

        // Third party (Eve) cannot decrypt
        eve.registerPeerPublicKey("alice-id", alice.localPublicKeyB64)
        assertNull(eve.decryptStringFromPeer("alice-id", encrypted))
    }

    @Test
    fun peerE2eeCallKeyEncryptsAndDecryptsBinaryAudioVideoFrames() {
        val alice = com.example.p2p.PeerE2eeManager()
        val bob = com.example.p2p.PeerE2eeManager()
        val aliceSession = alice.registerPeerPublicKey("bob-id", bob.localPublicKeyB64)!!
        val bobSession = bob.registerPeerPublicKey("alice-id", alice.localPublicKeyB64)!!

        val audioFrame = ByteArray(640) { (it * 13).toByte() }
        val encryptedFrame = com.example.p2p.PeerE2eeCrypto.encryptBytes(
            audioFrame,
            audioFrame.size,
            aliceSession.callKey
        )
        val decryptedFrame = com.example.p2p.PeerE2eeCrypto.decryptBytes(
            encryptedFrame,
            0,
            encryptedFrame.size,
            bobSession.callKey
        )
        assertNotNull(decryptedFrame)
        assertTrue(audioFrame.contentEquals(decryptedFrame))
        assertNull(
            com.example.p2p.PeerE2eeCrypto.decryptBytes(
                encryptedFrame,
                0,
                encryptedFrame.size,
                bobSession.messageKey
            )
        )
    }

    @Test
    fun voiceCallDirectVideoFragmentationSplitsIntoMtuSafePackets() {
        val framePayload = ByteArray(14_500) { (it % 239).toByte() }
        val fragments = com.example.audio.VoiceCallEngine.buildDirectFragments(frameId = 77, payload = framePayload)
        assertTrue(fragments.size >= 15)
        assertTrue(fragments.all { it.size <= 972 })

        val reassembled = java.io.ByteArrayOutputStream()
        fragments.forEachIndexed { idx, pkt ->
            assertEquals('C'.code.toByte(), pkt[0])
            assertEquals('F'.code.toByte(), pkt[1])
            assertEquals('2'.code.toByte(), pkt[2])
            assertEquals('P'.code.toByte(), pkt[3])
            val meta = ByteBuffer.wrap(pkt, 4, 8)
            assertEquals(77, meta.getInt())
            assertEquals(idx, meta.getShort().toInt() and 0xFFFF)
            assertEquals(fragments.size, meta.getShort().toInt() and 0xFFFF)
            reassembled.write(pkt, 12, pkt.size - 12)
        }
        assertTrue(framePayload.contentEquals(reassembled.toByteArray()))
    }

    @Test
    fun meshBroadcastHelperFiltersAndRewritesIpv4UdpChecksums() {
        val payload = "MCPE;LAN;19132".toByteArray(Charsets.UTF_8) // odd length (14 bytes -> even, let's add 1 byte -> 15 bytes)
        val oddPayload = payload + byteArrayOf('!'.code.toByte())
        val totalLen = 20 + 8 + oddPayload.size

        fun buildUdpIpv4(src: ByteArray, dst: ByteArray, proto: Int, dstPort: Int): ByteArray {
            val pkt = ByteArray(totalLen)
            pkt[0] = 0x45 // IPv4, IHL=5 (20 bytes)
            pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
            pkt[3] = (totalLen and 0xFF).toByte()
            pkt[8] = 64 // TTL
            pkt[9] = proto.toByte()
            System.arraycopy(src, 0, pkt, 12, 4)
            System.arraycopy(dst, 0, pkt, 16, 4)
            pkt[20] = 0xD4.toByte()
            pkt[21] = 0x31
            pkt[22] = ((dstPort ushr 8) and 0xFF).toByte()
            pkt[23] = (dstPort and 0xFF).toByte()
            val udpLen = 8 + oddPayload.size
            pkt[24] = ((udpLen ushr 8) and 0xFF).toByte()
            pkt[25] = (udpLen and 0xFF).toByte()
            System.arraycopy(oddPayload, 0, pkt, 28, oddPayload.size)
            return pkt
        }

        val wifiIp = byteArrayOf(192.toByte(), 168.toByte(), 1, 50)
        val bcast = byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte())
        val mcast = byteArrayOf(224.toByte(), 0, 2, 60)
        val subnetBcast = byteArrayOf(10, 77, 255.toByte(), 255.toByte())
        val unicast = byteArrayOf(10, 77, 1, 2)

        val limitedBcastPkt = buildUdpIpv4(wifiIp, bcast, 17, 19132)
        assertTrue(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(limitedBcastPkt, totalLen))
        assertTrue(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buildUdpIpv4(wifiIp, mcast, 17, 4445), totalLen))
        assertTrue(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buildUdpIpv4(wifiIp, subnetBcast, 17, 7777), totalLen))
        assertFalse(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buildUdpIpv4(wifiIp, unicast, 17, 19132), totalLen))
        assertFalse(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buildUdpIpv4(wifiIp, bcast, 6, 19132), totalLen))
        assertFalse(com.example.vpn.MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buildUdpIpv4(wifiIp, bcast, 17, 67), totalLen))

        val rewritten = com.example.vpn.MeshBroadcastPacketHelper.rewriteForLocalTun(
            packet = limitedBcastPkt,
            length = totalLen,
            senderMeshIp = "10.77.5.10",
            localMeshIp = "10.77.9.20"
        )
        assertNotNull(rewritten)
        assertEquals("10.77.5.10", MeshCrypto.bytesToIpString(rewritten!!, 12))
        assertEquals("10.77.9.20", MeshCrypto.bytesToIpString(rewritten, 16))
        // Recomputing IPv4 header checksum over an already-valid header including checksum field must yield 0
        assertEquals(0, com.example.vpn.MeshBroadcastPacketHelper.computeIpv4HeaderChecksum(rewritten, 20))
        // UDP checksum must be non-zero
        val udpCsum = ((rewritten[26].toInt() and 0xFF) shl 8) or (rewritten[27].toInt() and 0xFF)
        assertTrue(udpCsum != 0)
    }

    @Test
    fun chatThreadFilteringAndTimelineDateGroupingWork() {
        val tz = java.util.TimeZone.getTimeZone("UTC")
        val nowCal = java.util.Calendar.getInstance(tz).apply {
            set(2026, java.util.Calendar.DECEMBER, 15, 14, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val nowMs = nowCal.timeInMillis
        val yesterdayMs = nowMs - 24L * 60L * 60L * 1000L
        val olderMs = nowMs - 5L * 24L * 60L * 60L * 1000L

        assertEquals("Сегодня", com.example.ui.screens.formatChatDateLabel(nowMs, nowMs, timeZone = tz))
        assertEquals("Вчера", com.example.ui.screens.formatChatDateLabel(yesterdayMs, nowMs, timeZone = tz))
        val olderLabel = com.example.ui.screens.formatChatDateLabel(olderMs, nowMs, timeZone = tz)
        assertTrue(olderLabel.contains("10"))

        val m1 = com.example.model.ChatMessage("m1", "p1", "p1", "Алиса", "Привет вчера", yesterdayMs, false)
        val m2 = com.example.model.ChatMessage("m2", "p1", "me", "Я", "Ответ сегодня", nowMs - 10_000L, true)
        val m3 = com.example.model.ChatMessage("m3", "p1", "p1", "Алиса", "И ещё фото", nowMs, false)

        val timeline = com.example.ui.screens.buildChatTimelineItems(listOf(m1, m2, m3), timeZone = tz)
        assertEquals(5, timeline.size)
        assertTrue(timeline[0] is com.example.ui.screens.ChatTimelineItem.DateHeader)
        assertTrue(timeline[1] is com.example.ui.screens.ChatTimelineItem.MessageItem)
        assertTrue(timeline[2] is com.example.ui.screens.ChatTimelineItem.DateHeader)
        assertTrue(timeline[3] is com.example.ui.screens.ChatTimelineItem.MessageItem)
        assertTrue(timeline[4] is com.example.ui.screens.ChatTimelineItem.MessageItem)

        val threads = listOf(
            com.example.ui.screens.ChatThreadItem(
                conversationId = "p1",
                displayName = "Алиса",
                isGroup = false,
                memberCount = 2,
                connectionState = PeerConnectionState.CONNECTED,
                isTyping = false,
                unreadCount = 1,
                lastMessage = m3,
                isE2eeActive = true,
                pingMs = 14L
            ),
            com.example.ui.screens.ChatThreadItem(
                conversationId = "group:r1",
                displayName = "Команда Mesh",
                isGroup = true,
                memberCount = 4,
                connectionState = PeerConnectionState.CONNECTED,
                isTyping = false,
                unreadCount = 0,
                lastMessage = com.example.model.ChatMessage(
                    id = "m4",
                    peerId = "group:r1",
                    senderId = "p2",
                    senderName = "Боб",
                    text = "",
                    timestamp = nowMs,
                    isFromMe = false,
                    mediaType = com.example.model.MessageMediaType.FILE,
                    mediaFileName = "plan_release.pdf"
                )
            )
        )

        assertEquals(2, com.example.ui.screens.filterChatThreads(threads, "").size)
        assertEquals(listOf("p1"), com.example.ui.screens.filterChatThreads(threads, "алис").map { it.conversationId })
        assertEquals(listOf("p1"), com.example.ui.screens.filterChatThreads(threads, "фото").map { it.conversationId })
        assertEquals(listOf("group:r1"), com.example.ui.screens.filterChatThreads(threads, "plan_release").map { it.conversationId })
        assertTrue(com.example.ui.screens.filterChatThreads(threads, "несуществующий").isEmpty())
    }

    @Test
    fun apkUpdateHelpersAndNodeCodeEdgeCasesWork() {
        assertEquals(
            "ether-p2p-v1.3.20-release.apk",
            GitHubUpdateChecker.sanitizeApkFileName("../dir/ether-p2p-v1.3.20-release.apk")
        )
        assertEquals("ether_update.apk", GitHubUpdateChecker.sanitizeApkFileName("ether update"))
        assertEquals("ether-update.apk", GitHubUpdateChecker.sanitizeApkFileName(""))

        assertEquals("512 Б", GitHubUpdateChecker.formatApkBytesLabel(512L, -1L))
        assertEquals("200 КБ", GitHubUpdateChecker.formatApkBytesLabel(200L * 1024L, 0L))
        assertEquals("5.0 МБ / 10.0 МБ", GitHubUpdateChecker.formatApkBytesLabel(5L * 1024L * 1024L, 10L * 1024L * 1024L))

        // Zero-allocation NodeCodeCodec IPv4 validation edge cases
        assertEquals("", NodeCodeCodec.encode("192.168.1", 50500))
        assertEquals("", NodeCodeCodec.encode("192.168.1.256", 50500))
        assertEquals("", NodeCodeCodec.encode("192.168..1", 50500))
        assertEquals("", NodeCodeCodec.encode("192.168.1.1.", 50500))
        assertEquals("", NodeCodeCodec.encode("192.168.1.1", 0))
    }

    @Test
    fun pinHashIsDeterministicAndRejectsWrongPin() {
        val salt = ByteArray(16) { (it + 3).toByte() }
        val hash1 = com.example.data.AppPreferencesManager.hashPin("4829", salt)
        val hash2 = com.example.data.AppPreferencesManager.hashPin("4829", salt)
        val wrongHash = com.example.data.AppPreferencesManager.hashPin("0000", salt)
        assertTrue(hash1.contentEquals(hash2))
        assertFalse(hash1.contentEquals(wrongHash))
    }

    @Test
    fun inChatMessageFiltersAndPinnedThreadSortingWork() {
        val mText = com.example.model.ChatMessage("1", "p1", "me", "Я", "Встреча в 18:00", 100L, true)
        val mImg = com.example.model.ChatMessage(
            id = "2", peerId = "p1", senderId = "p1", senderName = "Алиса",
            text = "Скриншот", timestamp = 200L, isFromMe = false,
            mediaType = com.example.model.MessageMediaType.IMAGE, mediaFileName = "shot.png"
        )
        val mVoice = com.example.model.ChatMessage(
            id = "3", peerId = "p1", senderId = "p1", senderName = "Алиса",
            text = "", timestamp = 300L, isFromMe = false,
            mediaType = com.example.model.MessageMediaType.AUDIO, mediaFileName = "voice.m4a"
        )
        val mFile = com.example.model.ChatMessage(
            id = "4", peerId = "p1", senderId = "me", senderName = "Я",
            text = "", timestamp = 400L, isFromMe = true,
            mediaType = com.example.model.MessageMediaType.FILE, mediaFileName = "spec.pdf"
        )
        val all = listOf(mText, mImg, mVoice, mFile)

        assertEquals(listOf("2"), com.example.ui.screens.filterChatMessages(all, "", com.example.ui.screens.ChatAttachmentFilter.MEDIA).map { it.id })
        assertEquals(listOf("3"), com.example.ui.screens.filterChatMessages(all, "", com.example.ui.screens.ChatAttachmentFilter.VOICE).map { it.id })
        assertEquals(listOf("4"), com.example.ui.screens.filterChatMessages(all, "spec", com.example.ui.screens.ChatAttachmentFilter.FILES).map { it.id })
        assertEquals(listOf("1"), com.example.ui.screens.filterChatMessages(all, "встреча", com.example.ui.screens.ChatAttachmentFilter.ALL).map { it.id })

        val pinnedOld = com.example.ui.screens.ChatThreadItem(
            conversationId = "p_old",
            displayName = "Борис",
            isGroup = false,
            memberCount = 2,
            connectionState = PeerConnectionState.OFFLINE,
            isTyping = false,
            unreadCount = 0,
            lastMessage = mText,
            isPinned = true
        )
        val unpinnedRecent = com.example.ui.screens.ChatThreadItem(
            conversationId = "p_new",
            displayName = "Алиса",
            isGroup = false,
            memberCount = 2,
            connectionState = PeerConnectionState.CONNECTED,
            isTyping = false,
            unreadCount = 2,
            lastMessage = mFile,
            isPinned = false
        )
        val sorted = com.example.ui.screens.sortChatThreads(listOf(unpinnedRecent, pinnedOld))
        assertEquals(listOf("p_old", "p_new"), sorted.map { it.conversationId })
    }
}

