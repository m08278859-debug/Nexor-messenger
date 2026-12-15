package com.nexor.messenger

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Serverless WebRTC signaling over signed IPNS records in the existing Kademlia DHT.
 * SDP is encrypted to the verified contact HPKE key and signed with the verified
 * sender identity before it is published. DHT providers are discovery hints only.
 */
class DhtSignalingChannel(
    private val discovery: DhtPeerDiscovery,
    private val localUserId: String,
    private val remoteUserId: String,
    private val conversationId: String,
    private val localEncryptionIdentity: MessageCryptoIdentity,
    private val remoteEncryptionPublicKeyJson: String,
    private val localSigningIdentity: MessageSigningIdentity,
    private val trustedRemoteSigningPublicKeyJson: String
) {
    @Volatile private var lastAppliedDigest: String? = null
    private val publishLimiter = SecuritySlidingWindowRateLimiter(10, 60_000L, 1)
    private val pollLimiter = SecuritySlidingWindowRateLimiter(25, 60_000L, 1)
    private val monotonicClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    fun publishLocalDescription(descriptionJson: String): Int {
        require(descriptionJson.isNotBlank() &&
            SecurityInputPolicy.isBoundedUtf8(descriptionJson, MAX_DESCRIPTION_UTF8_BYTES)) {
            "WebRTC описание пустое или превышает допустимый размер."
        }
        check(publishLimiter.allow(localUserId, monotonicClock())) {
            "Слишком часто публикуется DHT-сигнализация. Подождите немного."
        }
        val payload = JSONObject()
            .put("version", PROTOCOL_VERSION)
            .put("senderId", localUserId)
            .put("recipientId", remoteUserId)
            .put("conversationId", conversationId)
            .put("createdAt", System.currentTimeMillis())
            .put("description", descriptionJson)
            .toString()
        val signature = localSigningIdentity.sign(payload.toByteArray(Charsets.UTF_8))
        val signedPayload = JSONObject()
            .put("payload", payload)
            .put("signature", signature)
            .toString()
        val ciphertext = MessageCryptoIdentity.encryptFor(
            remoteEncryptionPublicKeyJson,
            signedPayload,
            conversationId
        )
        val record = JSONObject()
            .put("protocol", PROTOCOL_NAME)
            .put("senderId", localUserId)
            .put("recipientId", remoteUserId)
            .put("conversationId", conversationId)
            .put("ciphertext", ciphertext)
            .toString()
        return discovery.publishSignal(record)
    }

    fun pollRemoteDescription(): String? {
        if (!pollLimiter.allow(localUserId, monotonicClock())) return null
        val providers = discovery.find(remoteUserId)
        for (peer in providers) {
            val encoded = runCatching { discovery.resolveSignal(peer.peerId) }.getOrNull() ?: continue
            if (!SecurityInputPolicy.isBoundedUtf8(encoded, MAX_SIGNAL_RECORD_UTF8_BYTES)) continue
            val record = runCatching { JSONObject(encoded) }.getOrNull() ?: continue
            if (record.optString("protocol") != PROTOCOL_NAME ||
                record.optString("senderId") != remoteUserId ||
                record.optString("recipientId") != localUserId ||
                record.optString("conversationId") != conversationId) continue
            val signed = runCatching {
                JSONObject(localEncryptionIdentity.decrypt(record.getString("ciphertext"), conversationId))
            }.getOrNull() ?: continue
            val payload = signed.optString("payload")
            val signature = signed.optString("signature")
            if (payload.isBlank() || signature.isBlank()) continue
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            if (digest == lastAppliedDigest) continue
            try {
                MessageSigningIdentity.verify(trustedRemoteSigningPublicKeyJson, bytes, signature)
                val body = JSONObject(payload)
                val createdAt = body.getLong("createdAt")
                if (body.getInt("version") != PROTOCOL_VERSION ||
                    body.getString("senderId") != remoteUserId ||
                    body.getString("recipientId") != localUserId ||
                    body.getString("conversationId") != conversationId ||
                    System.currentTimeMillis() - createdAt !in 0..MAX_SIGNAL_AGE_MS) continue
                val description = body.getString("description")
                if (description.isBlank() ||
                    !SecurityInputPolicy.isBoundedUtf8(description, MAX_DESCRIPTION_UTF8_BYTES)) continue
                lastAppliedDigest = digest
                return description
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    private companion object {
        const val PROTOCOL_NAME = "NEXOR_DHT_WEBRTC_V1"
        const val PROTOCOL_VERSION = 1
        const val MAX_DESCRIPTION_UTF8_BYTES = 64 * 1024
        const val MAX_SIGNAL_RECORD_UTF8_BYTES = 96 * 1024
        const val MAX_SIGNAL_AGE_MS = 10 * 60 * 1000L
    }
}
