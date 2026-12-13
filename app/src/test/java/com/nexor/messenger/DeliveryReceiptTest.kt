package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DeliveryReceiptTest {
    @Test
    fun signedReceiptRoundTripsAndVerifies() {
        val signer = MessageSigningIdentity.generate()
        val receipt = DeliveryReceipt.create(
            "msg-1", "conv-1", "receiver", "sender", signer
        )
        val decoded = MessageWireFrameCodec.decode(MessageWireFrameCodec.encodeReceipt(receipt))
        assert(decoded is MessageWireFrame.Receipt)
        val restored = (decoded as MessageWireFrame.Receipt).receipt
        assertEquals(receipt.messageId, restored.messageId)
        restored.verify(signer.exportPublicKey(), "receiver", "sender", "conv-1")
    }

    @Test
    fun receiptRejectsWrongIdentityAndTampering() {
        val signer = MessageSigningIdentity.generate()
        val receipt = DeliveryReceipt.create("msg-2", "conv-2", "receiver", "sender", signer)
        assertThrows(Exception::class.java) {
            receipt.verify(signer.exportPublicKey(), "attacker", "sender", "conv-2")
        }
        val altered = receipt.copy(messageId = "other-message")
        assertThrows(Exception::class.java) {
            altered.verify(signer.exportPublicKey(), "receiver", "sender", "conv-2")
        }
    }

    @Test
    fun messageFrameRoundTrips() {
        val encoded = MessageWireFrameCodec.encodeMessage("""{"version":1}""")
        val decoded = MessageWireFrameCodec.decode(encoded)
        assert(decoded is MessageWireFrame.Message)
        assertEquals("""{"version":1}""", (decoded as MessageWireFrame.Message).encodedEnvelope)
    }
}
