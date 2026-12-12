package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MessageCryptoIdentityTest {
    @Test
    fun recipientCanDecryptMessage() {
        val sender = MessageCryptoIdentity.generate()
        val recipient = MessageCryptoIdentity.generate()
        val context = "conversation-A"

        val ciphertext = MessageCryptoIdentity.encryptFor(
            recipient.exportPublicKey(),
            "Привет из Nexor",
            context
        )

        assertEquals("Привет из Nexor", recipient.decrypt(ciphertext, context))
    }

    @Test
    fun differentRecipientCannotDecryptMessage() {
        val intendedRecipient = MessageCryptoIdentity.generate()
        val otherDevice = MessageCryptoIdentity.generate()
        val ciphertext = MessageCryptoIdentity.encryptFor(
            intendedRecipient.exportPublicKey(),
            "Секретное сообщение",
            "conversation-B"
        )

        assertThrows(Exception::class.java) {
            otherDevice.decrypt(ciphertext, "conversation-B")
        }
    }

    @Test
    fun wrongConversationContextCannotDecryptMessage() {
        val recipient = MessageCryptoIdentity.generate()
        val ciphertext = MessageCryptoIdentity.encryptFor(
            recipient.exportPublicKey(),
            "Проверка контекста",
            "conversation-C"
        )

        assertThrows(Exception::class.java) {
            recipient.decrypt(ciphertext, "conversation-D")
        }
    }

    @Test
    fun modifiedCiphertextCannotBeDecrypted() {
        val recipient = MessageCryptoIdentity.generate()
        val ciphertext = MessageCryptoIdentity.encryptFor(
            recipient.exportPublicKey(),
            "Проверка целостности",
            "conversation-E"
        )
        val bytes = android.util.Base64.decode(ciphertext, android.util.Base64.NO_WRAP)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        val modified = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)

        assertThrows(Exception::class.java) {
            recipient.decrypt(modified, "conversation-E")
        }
    }
}
