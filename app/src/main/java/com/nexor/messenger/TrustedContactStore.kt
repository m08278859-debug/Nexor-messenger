package com.nexor.messenger

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ContactTrustStatus { UNKNOWN_CONTACT, VERIFIED_MATCH, KEY_CHANGED }

object ContactTrustPolicy {
    fun evaluate(existing: ContactIdentityBundle?, candidate: ContactIdentityBundle): ContactTrustStatus {
        if (existing == null) return ContactTrustStatus.UNKNOWN_CONTACT
        return if (existing.sameIdentityAs(candidate)) ContactTrustStatus.VERIFIED_MATCH
        else ContactTrustStatus.KEY_CHANGED
    }

    fun normalizeFingerprint(value: String): String =
        value.filterNot { it == '-' || it.isWhitespace() }.uppercase()

    fun matchesDisplayedFingerprint(candidate: ContactIdentityBundle, displayed: String): Boolean {
        val normalized = normalizeFingerprint(displayed)
        val expected = normalizeFingerprint(candidate.fingerprint())
        return normalized.matches(Regex("[0-9A-F]{64}")) &&
            MessageDigest.isEqual(
                normalized.toByteArray(Charsets.US_ASCII),
                expected.toByteArray(Charsets.US_ASCII)
            )
    }
}

class KeyChangeRequiresReverificationException :
    IllegalStateException("Contact keys changed; compare the new safety fingerprint before replacing the trusted identity")

class TrustedContactIntegrityException(message: String) : IllegalStateException(message)

/**
 * Stores only identities explicitly verified through an independent trusted channel.
 * Corrupt records are never silently skipped, and a missing Keystore key never causes
 * the app to create a replacement key that would mask loss of the original key.
 */
class TrustedContactStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "nexor_trusted_contacts_v1").apply {
        if (!exists() && !mkdirs()) error("Cannot create trusted contacts directory")
        require(isDirectory) { "Trusted contacts path is not a directory" }
    }

    @Synchronized
    fun find(nexorId: String): ContactIdentityBundle? {
        require(SecurityInputPolicy.isSafeIdentifier(nexorId)) { "Invalid contact ID" }
        val file = contactFile(nexorId)
        if (!file.exists()) return null
        val wrapper = readWrapper(file)
        require(wrapper.getString("nexorId") == nexorId) { "Contact record identity mismatch" }
        val packed = decodePacked(wrapper.getString("sealed"))
        val ivLength = packed[0].toInt() and 0xff
        require(ivLength == GCM_IV_BYTES && packed.size > 1 + ivLength + GCM_TAG_BYTES) {
            "Trusted contact record has an invalid encrypted format"
        }
        val iv = packed.copyOfRange(1, 1 + ivLength)
        val ciphertext = packed.copyOfRange(1 + ivLength, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, loadKey(createIfMissing = false), GCMParameterSpec(128, iv))
        cipher.updateAAD(nexorId.toByteArray(Charsets.UTF_8))
        val decoded = try {
            cipher.doFinal(ciphertext)
        } catch (_: Exception) {
            throw TrustedContactIntegrityException("Trusted contact authentication failed; the saved record was preserved.")
        }
        return try {
            ContactIdentityBundle.decode(String(decoded, Charsets.UTF_8))
                .also { require(it.nexorId == nexorId) { "Decrypted contact identity mismatch" } }
        } finally {
            decoded.fill(0)
        }
    }

    @Synchronized
    fun saveAfterFingerprintConfirmation(
        candidate: ContactIdentityBundle,
        displayedFingerprint: String,
        explicitlyConfirmedKeyChange: Boolean = false
    ) {
        require(ContactTrustPolicy.matchesDisplayedFingerprint(candidate, displayedFingerprint)) {
            "Displayed safety fingerprint does not match this contact"
        }
        val existing = find(candidate.nexorId)
        if (ContactTrustPolicy.evaluate(existing, candidate) == ContactTrustStatus.KEY_CHANGED &&
            !explicitlyConfirmedKeyChange) {
            throw KeyChangeRequiresReverificationException()
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadKey(createIfMissing = true))
        cipher.updateAAD(candidate.nexorId.toByteArray(Charsets.UTF_8))
        val plaintext = candidate.encode().toByteArray(Charsets.UTF_8)
        val ciphertext = try {
            cipher.doFinal(plaintext)
        } finally {
            plaintext.fill(0)
        }
        val packed = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + ciphertext
        val sealed = android.util.Base64.encodeToString(packed, android.util.Base64.NO_WRAP)
        require(sealed.length <= MAX_SEALED_BASE64_CHARS) { "Trusted contact record is too large" }
        val wrapper = JSONObject()
            .put("nexorId", candidate.nexorId)
            .put("sealed", sealed)
            .toString()
        val target = contactFile(candidate.nexorId)
        val temp = File(directory, target.name + ".tmp")
        try {
            FileOutputStream(temp).use {
                it.write(wrapper.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            if (!temp.renameTo(target)) error("Could not commit trusted contact")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    @Synchronized
    fun listAll(): List<ContactIdentityBundle> {
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".contact") }
            ?: throw TrustedContactIntegrityException("Cannot enumerate trusted contacts.")
        if (files.size > MAX_CONTACTS) {
            throw TrustedContactIntegrityException("Trusted contact count exceeds the safety limit.")
        }
        // Fail closed on any corrupt record. Do not silently hide a contact whose
        // trust state can no longer be established.
        return files.map { file ->
            val wrapper = readWrapper(file)
            val id = wrapper.getString("nexorId")
            require(SecurityInputPolicy.isSafeIdentifier(id)) { "Trusted contact ID is invalid" }
            require(contactFile(id).canonicalFile == file.canonicalFile) {
                "Trusted contact filename does not match its identity"
            }
            find(id) ?: throw TrustedContactIntegrityException("Trusted contact record disappeared while reading.")
        }.distinctBy { it.nexorId }.sortedBy { it.nexorId }
    }

    @Synchronized
    fun remove(nexorId: String): Boolean {
        require(SecurityInputPolicy.isSafeIdentifier(nexorId)) { "Invalid contact ID" }
        return contactFile(nexorId).delete()
    }

    private fun readWrapper(file: File): JSONObject {
        val canonicalDirectory = directory.canonicalFile
        val canonicalFile = file.canonicalFile
        require(canonicalFile.parentFile == canonicalDirectory && canonicalFile.isFile) {
            "Trusted contact record path is invalid"
        }
        val size = canonicalFile.length()
        if (size !in 2..MAX_RECORD_BYTES) {
            throw TrustedContactIntegrityException("Trusted contact record has an invalid size; the saved file was preserved.")
        }
        return try {
            JSONObject(String(canonicalFile.readBytes(), Charsets.UTF_8))
        } catch (_: Exception) {
            throw TrustedContactIntegrityException("Trusted contact record is malformed; the saved file was preserved.")
        }
    }

    private fun decodePacked(value: String): ByteArray {
        if (value.isEmpty() || value.length > MAX_SEALED_BASE64_CHARS ||
            !value.matches(Regex("[A-Za-z0-9+/]+={0,2}"))) {
            throw TrustedContactIntegrityException("Trusted contact encrypted data has an invalid encoding.")
        }
        val decoded = try {
            android.util.Base64.decode(value, android.util.Base64.NO_WRAP)
        } catch (_: Exception) {
            throw TrustedContactIntegrityException("Trusted contact encrypted data cannot be decoded.")
        }
        val canonical = android.util.Base64.encodeToString(decoded, android.util.Base64.NO_WRAP)
        if (canonical != value || decoded.size !in (1 + GCM_IV_BYTES + GCM_TAG_BYTES + 1)..MAX_PACKED_BYTES) {
            decoded.fill(0)
            throw TrustedContactIntegrityException("Trusted contact encrypted data has an invalid size or encoding.")
        }
        return decoded
    }

    private fun contactFile(nexorId: String): File {
        require(SecurityInputPolicy.isSafeIdentifier(nexorId)) { "Invalid contact ID" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(nexorId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.contact")
    }

    private fun loadKey(createIfMissing: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!createIfMissing) {
            throw TrustedContactIntegrityException(
                "The Android Keystore key for trusted contacts is missing or unavailable. Saved records were not replaced."
            )
        }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "nexor_trusted_contacts_aes_v1"
        const val MAX_CONTACTS = 2_048
        const val MAX_RECORD_BYTES = 64 * 1024L
        const val MAX_SEALED_BASE64_CHARS = 60 * 1024
        const val MAX_PACKED_BYTES = 45 * 1024
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BYTES = 16
    }
}
