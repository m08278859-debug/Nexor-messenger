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
        return if (existing.sameIdentityAs(candidate)) {
            ContactTrustStatus.VERIFIED_MATCH
        } else {
            ContactTrustStatus.KEY_CHANGED
        }
    }

    fun normalizeFingerprint(value: String): String =
        value.filterNot { it == '-' || it.isWhitespace() }.uppercase()

    fun matchesDisplayedFingerprint(candidate: ContactIdentityBundle, displayed: String): Boolean {
        val normalized = normalizeFingerprint(displayed)
        return normalized.matches(Regex("[0-9A-F]{64}")) &&
            MessageDigest.isEqual(
                normalized.toByteArray(Charsets.US_ASCII),
                normalizeFingerprint(candidate.fingerprint()).toByteArray(Charsets.US_ASCII)
            )
    }
}

class KeyChangeRequiresReverificationException :
    IllegalStateException("Contact keys changed; compare the new safety fingerprint before replacing the trusted identity")

/**
 * Stores only identities that the user explicitly verified by comparing the full
 * safety fingerprint through a separate trusted channel. Public-key records are
 * encrypted/authenticated locally with an Android Keystore AES-GCM key.
 */
class TrustedContactStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "nexor_trusted_contacts_v1").apply {
        if (!exists() && !mkdirs()) error("Cannot create trusted contacts directory")
    }

    @Synchronized
    fun find(nexorId: String): ContactIdentityBundle? {
        require(nexorId.isNotBlank())
        val file = contactFile(nexorId)
        if (!file.exists()) return null
        val wrapper = JSONObject(String(file.readBytes(), Charsets.UTF_8))
        require(wrapper.getString("nexorId") == nexorId) { "Contact record identity mismatch" }
        val packed = android.util.Base64.decode(wrapper.getString("sealed"), android.util.Base64.NO_WRAP)
        require(packed.size > 28) { "Trusted contact record is truncated" }
        val ivLength = packed[0].toInt() and 0xff
        require(ivLength == 12 && packed.size > 1 + ivLength + 16)
        val iv = packed.copyOfRange(1, 1 + ivLength)
        val ciphertext = packed.copyOfRange(1 + ivLength, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(nexorId.toByteArray(Charsets.UTF_8))
        return ContactIdentityBundle.decode(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            .also { require(it.nexorId == nexorId) { "Decrypted contact identity mismatch" } }
    }

    /**
     * The caller must display the fingerprint and obtain explicit user confirmation.
     * A changed identity is rejected unless the user separately confirms reverification.
     */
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
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        cipher.updateAAD(candidate.nexorId.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(candidate.encode().toByteArray(Charsets.UTF_8))
        val packed = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + ciphertext
        val wrapper = JSONObject()
            .put("nexorId", candidate.nexorId)
            .put("sealed", android.util.Base64.encodeToString(packed, android.util.Base64.NO_WRAP))
            .toString()
        val target = contactFile(candidate.nexorId)
        val temp = File(directory, target.name + ".tmp")
        FileOutputStream(temp).use { it.write(wrapper.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!temp.renameTo(target)) {
            temp.delete()
            error("Could not commit trusted contact")
        }
    }

    @Synchronized
    fun listAll(): List<ContactIdentityBundle> {
        return directory.listFiles { file -> file.isFile && file.name.endsWith(".contact") }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    val wrapper = JSONObject(String(file.readBytes(), Charsets.UTF_8))
                    find(wrapper.getString("nexorId"))
                }.getOrNull()
            }
            .distinctBy { it.nexorId }
            .sortedBy { it.nexorId }
    }

    @Synchronized
    fun remove(nexorId: String): Boolean = contactFile(nexorId).delete()

    private fun contactFile(nexorId: String): File {
        require(nexorId.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(nexorId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.contact")
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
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
    }
}
