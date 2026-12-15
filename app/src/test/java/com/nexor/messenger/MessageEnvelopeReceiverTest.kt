package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MessageEnvelopeReceiverTest {
    private class MemoryReplayGuard : MessageReplayGuard {
        private val accepted = mutableSetOf<String>()
        override fun contains(conversationId: String, messageId: String) =
            "$conversationId:$messageId" in accepted
        override fun remember(conversationId: String, messageId: String) {
            accepted += "$conversationId:$messageId"
        }
    }

    @Test
    fun verifiesDecryptsAndRejectsDuplicateEnvelope() {
        val senderSigning = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "message-123", "sender-id", "recipient-id", "conversation-123",
            System.currentTimeMillis(), "Привет!", recipient.exportPublicKey(), senderSigning
        )
        val receiver = MessageEnvelopeReceiver(MemoryReplayGuard())
        val encoded = SignedEncryptedMessageCodec.encode(envelope)

        val received = receiver.receive(
            encoded, recipient, senderSigning.exportPublicKey(),
            "sender-id", "recipient-id", "conversation-123"
        )
        assertEquals("Привет!", received.plaintext)
        assertThrows(DuplicateMessageException::class.java) {
            receiver.receive(
                encoded, recipient, senderSigning.exportPublicKey(),
                "sender-id", "recipient-id", "conversation-123"
            )
        }
    }

    @Test
    fun replayStateIsNotCommittedWhenLocalPersistenceFails() {
        val senderSigning = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val guard = MemoryReplayGuard()
        val envelope = SignedEncryptedMessage.create(
            "message-persist", "sender-id", "recipient-id", "conversation-persist",
            System.currentTimeMillis(), "Сохрани меня", recipient.exportPublicKey(), senderSigning
        )
        val receiver = MessageEnvelopeReceiver(guard)
        val encoded = SignedEncryptedMessageCodec.encode(envelope)

        assertThrows(IllegalStateException::class.java) {
            receiver.receive(
                encoded, recipient, senderSigning.exportPublicKey(),
                "sender-id", "recipient-id", "conversation-persist",
                persistBeforeReplayCommit = { throw IllegalStateException("disk unavailable") }
            )
        }
        org.junit.Assert.assertEquals(false, guard.contains("conversation-persist", "message-persist"))

        val received = receiver.receive(
            encoded, recipient, senderSigning.exportPublicKey(),
            "sender-id", "recipient-id", "conversation-persist"
        )
        assertEquals("Сохрани меня", received.plaintext)
    }

    @Test
    fun rejectsEnvelopeSignedByUntrustedKey() {
        val sender = MessageSigningIdentity.generate()
        val impostor = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "message-456", "sender-id", "recipient-id", "conversation-456",
            System.currentTimeMillis(), "Не должно открыться", recipient.exportPublicKey(), sender
        )
        val receiver = MessageEnvelopeReceiver(MemoryReplayGuard())

        assertThrows(Exception::class.java) {
            receiver.receive(
                SignedEncryptedMessageCodec.encode(envelope), recipient,
                impostor.exportPublicKey(), "sender-id", "recipient-id", "conversation-456"
            )
        }
    }
}
