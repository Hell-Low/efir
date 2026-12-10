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
}
