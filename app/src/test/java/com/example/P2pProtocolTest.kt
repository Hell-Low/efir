package com.example

import com.example.model.P2pPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class P2pProtocolTest {

    @Test
    fun `hello packet roundtrip`() {
        val original = P2pPacket.Hello(
            nodeId = "node-123",
            displayName = "Артём",
            tcpPort = 50500,
            udpPort = 54321
        )
        val parsed = P2pPacket.parse(original.toJsonString())
        assertEquals(original, parsed)
    }

    @Test
    fun `text message and ack roundtrip`() {
        val msg = P2pPacket.TextMessage(
            messageId = "msg-1",
            senderId = "node-123",
            senderName = "Артём",
            text = "Привет без сервера!",
            timestamp = 1730000000000L
        )
        val parsedMsg = P2pPacket.parse(msg.toJsonString())
        assertEquals(msg, parsedMsg)

        val ack = P2pPacket.DeliveryAck("msg-1")
        assertEquals(ack, P2pPacket.parse(ack.toJsonString()))
    }

    @Test
    fun `voice call signaling packets roundtrip`() {
        val invite = P2pPacket.CallInvite("call-9", "node-1", "Мария", 44123)
        val accept = P2pPacket.CallAccept("call-9", 44124)
        val reject = P2pPacket.CallReject("call-9")
        val end = P2pPacket.CallEnd("call-9")

        assertEquals(invite, P2pPacket.parse(invite.toJsonString()))
        assertEquals(accept, P2pPacket.parse(accept.toJsonString()))
        assertEquals(reject, P2pPacket.parse(reject.toJsonString()))
        assertEquals(end, P2pPacket.parse(end.toJsonString()))
    }

    @Test
    fun `typing and invalid packet handling`() {
        val typing = P2pPacket.Typing("node-2", true)
        val parsed = P2pPacket.parse(typing.toJsonString())
        assertTrue(parsed is P2pPacket.Typing)
        assertEquals(typing, parsed)

        assertNull(P2pPacket.parse("{broken json"))
        assertNull(P2pPacket.parse("""{"type":"UNKNOWN"}"""))
    }

    @Test
    fun `v135 packets reactions edit delete ttl and ping pong roundtrip`() {
        val textWithReplyAndTtl = P2pPacket.TextMessage(
            messageId = "msg-1",
            senderId = "node-a",
            senderName = "Алиса",
            text = "Привет!",
            timestamp = 1_700_000_000_000L,
            roomId = "room-1",
            replyToMessageId = "msg-0",
            replyToSenderName = "Боб",
            replyToPreview = "Как дела?",
            ttlSeconds = 300L
        )
        assertEquals(textWithReplyAndTtl, P2pPacket.parse(textWithReplyAndTtl.toJsonString()))

        val reaction = P2pPacket.MessageReaction(
            messageId = "msg-1",
            senderId = "node-b",
            emoji = "🔥",
            added = true,
            roomId = "room-1"
        )
        assertEquals(reaction, P2pPacket.parse(reaction.toJsonString()))

        val edit = P2pPacket.MessageEdit(
            messageId = "msg-1",
            senderId = "node-a",
            newText = "Привет, обновила текст!",
            roomId = ""
        )
        assertEquals(edit, P2pPacket.parse(edit.toJsonString()))

        val del = P2pPacket.MessageDelete(
            messageId = "msg-1",
            senderId = "node-a",
            roomId = "room-1"
        )
        assertEquals(del, P2pPacket.parse(del.toJsonString()))

        val ttl = P2pPacket.DisappearingTimerUpdate(
            senderId = "node-a",
            ttlSeconds = 3600L,
            roomId = ""
        )
        assertEquals(ttl, P2pPacket.parse(ttl.toJsonString()))

        val ping = P2pPacket.Ping(senderId = "node-a", sentAtMs = 999_123L)
        val pong = P2pPacket.Pong(senderId = "node-b", sentAtMs = 999_123L)
        assertEquals(ping, P2pPacket.parse(ping.toJsonString()))
        assertEquals(pong, P2pPacket.parse(pong.toJsonString()))
    }

    @Test
    fun `reactions json and encrypted backup bundle roundtrip`() {
        val reactions = mapOf("👍" to listOf("a", "b", "a"), "❤️" to listOf("c"))
        val json = com.example.data.LocalChatRepository.encodeReactionsJson(reactions)
        val decoded = com.example.data.LocalChatRepository.decodeReactionsJson(json)
        assertEquals(listOf("a", "b"), decoded["👍"])
        assertEquals(listOf("c"), decoded["❤️"])
        assertEquals("", com.example.data.LocalChatRepository.encodeReactionsJson(emptyMap()))
        assertTrue(com.example.data.LocalChatRepository.decodeReactionsJson("").isEmpty())

        val bundle = com.example.data.EtherBackupBundle(
            exportedAt = 1_700_000_500_000L,
            nodeDisplayName = "Узел-Тест",
            peers = listOf(com.example.model.PeerNode("p1", "Алиса", "10.77.1.2", 50501, 54321, "10.77.1.2")),
            groups = listOf(com.example.model.GroupRoom("r1", "Команда", listOf("p1", "p2"), 1_700_000_000_000L)),
            messages = listOf(
                com.example.model.ChatMessage(
                    id = "m1",
                    peerId = "p1",
                    senderId = "me",
                    senderName = "Узел-Тест",
                    text = "Секретный бэкап",
                    timestamp = 1_700_000_100_000L,
                    isFromMe = true,
                    delivered = true,
                    replyToMessageId = "m0",
                    replyToSenderName = "Алиса",
                    replyToPreview = "Привет",
                    reactions = mapOf("🔥" to listOf("p1")),
                    isEdited = true
                )
            )
        )
        val encrypted = com.example.data.LocalBackupManager.encryptBackup("secret123", bundle)
        val decrypted = com.example.data.LocalBackupManager.decryptBackup("secret123", encrypted)
        org.junit.Assert.assertNotNull(decrypted)
        assertEquals("Узел-Тест", decrypted!!.nodeDisplayName)
        assertEquals(1, decrypted.peers.size)
        assertEquals(1, decrypted.groups.size)
        assertEquals("Секретный бэкап", decrypted.messages.single().text)
        assertEquals(listOf("p1"), decrypted.messages.single().reactions["🔥"])
        assertTrue(decrypted.messages.single().isEdited)
        assertNull(com.example.data.LocalBackupManager.decryptBackup("wrong-pass", encrypted))
    }
}
