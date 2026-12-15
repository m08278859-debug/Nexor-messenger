package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SignedEncryptedMessageTest {
    @Test
    fun intendedRecipientCanVerifySenderAndDecrypt() {
        val senderEncryption = MessageCryptoIdentity.generate()
        val senderSigning = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            messageId = "msg-001",
            senderId = "nexor-sender",
            recipientId = "nexor-recipient",
            conversationId = "chat-001",
            createdAtEpochMillis = 1_800_000_000_000L,
            plaintext = "Привет, Nexor!",
            recipientEncryptionPublicKeyJson = recipient.exportPublicKey(),
            senderSigningIdentity = senderSigning
        )

        assertEquals(
            "Привет, Nexor!",
            envelope.verifyAndDecrypt(
                senderSigning.exportPublicKey(), recipient,
                "nexor-sender", "nexor-recipient", "chat-001"
            )
        )
        assert(envelope.ciphertextBase64.isNotBlank())
        assert(senderEncryption.exportPublicKey().isNotBlank())
    }

    @Test
    fun anotherSenderKeyCannotForgeOrVerifyEnvelope() {
        val sender = MessageSigningIdentity.generate()
        val impostor = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "msg-002", "sender", "recipient", "chat-002", 1_800_000_000_001L,
            "Проверка", recipient.exportPublicKey(), sender
        )
        assertThrows(Exception::class.java) { envelope.verifySender(impostor.exportPublicKey()) }
    }

    @Test
    fun changingCiphertextInvalidatesSignature() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "msg-003", "sender", "recipient", "chat-003", 1_800_000_000_002L,
            "Исходное сообщение", recipient.exportPublicKey(), sender
        )
        assertThrows(Exception::class.java) {
            envelope.copy(ciphertextBase64 = envelope.ciphertextBase64 + "A")
                .verifySender(sender.exportPublicKey())
        }
    }

    @Test
    fun changingRoutingMetadataInvalidatesSignature() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "msg-004", "sender", "recipient", "chat-004", 1_800_000_000_003L,
            "Проверка адресата", recipient.exportPublicKey(), sender
        )
        assertThrows(Exception::class.java) {
            envelope.copy(recipientId = "attacker").verifySender(sender.exportPublicKey())
        }
    }

    @Test
    fun wrongExpectedConversationIsRejectedBeforeDecrypt() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "msg-005", "sender", "recipient", "chat-005", 1_800_000_000_004L,
            "Проверка", recipient.exportPublicKey(), sender
        )
        assertThrows(IllegalArgumentException::class.java) {
            envelope.verifyAndDecrypt(
                sender.exportPublicKey(), recipient, "sender", "recipient", "other-chat"
            )
        }
    }

    @Test
    fun rejectsOversizedMessageIdentityBeforeSigning() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        assertThrows(IllegalArgumentException::class.java) {
            SignedEncryptedMessage.create(
                "m".repeat(129), "sender", "recipient", "chat", 1_800_000_000_005L,
                "Слишком длинный ID", recipient.exportPublicKey(), sender
            )
        }
    }

    @Test
    fun rejectsOversizedUtf8ConversationIdentity() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        assertThrows(IllegalArgumentException::class.java) {
            SignedEncryptedMessage.create(
                "msg", "sender", "recipient", "я".repeat(129), 1_800_000_000_006L,
                "Слишком длинный ID", recipient.exportPublicKey(), sender
            )
        }
    }

    @Test
    fun rejectsOversizedCiphertextBeforeSignatureVerification() {
        val sender = MessageSigningIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val envelope = SignedEncryptedMessage.create(
            "msg-006", "sender", "recipient", "chat-006", 1_800_000_000_007L,
            "Обычное сообщение", recipient.exportPublicKey(), sender
        )
        assertThrows(IllegalArgumentException::class.java) {
            envelope.copy(ciphertextBase64 = "A".repeat(240 * 1024 + 1))
                .verifySender(sender.exportPublicKey())
        }
    }
}
