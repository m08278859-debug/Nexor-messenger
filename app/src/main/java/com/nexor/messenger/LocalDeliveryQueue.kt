package com.nexor.messenger

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Durable, device-local outbox for already end-to-end-encrypted message envelopes.
 *
 * The plaintext must NEVER be passed to this class. P2P transport is supplied separately
 * through [PendingDeliveryTransport] by the networking layer.
 */
data class QueuedEnvelope(
    val messageId: String,
    val recipientDeviceId: String,
    val ciphertext: ByteArray,
    val createdAt: Long,
    val expiresAt: Long,
    val attempts: Int
)

interface PendingDeliveryTransport {
    /** Returns true only after the remote device has authenticated and acknowledged receipt. */
    suspend fun deliver(envelope: QueuedEnvelope): Boolean
}

class LocalDeliveryQueue(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                message_id TEXT PRIMARY KEY NOT NULL,
                recipient_device_id TEXT NOT NULL,
                ciphertext BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                next_attempt_at INTEGER NOT NULL,
                state TEXT NOT NULL DEFAULT 'PENDING'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_delivery_due ON $TABLE(state, next_attempt_at)")
        db.execSQL("CREATE INDEX idx_delivery_expiry ON $TABLE(expires_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Versioned migrations must be added here; never drop the user's queued messages.
    }

    @Synchronized
    fun enqueue(
        messageId: String,
        recipientDeviceId: String,
        ciphertext: ByteArray,
        now: Long = System.currentTimeMillis(),
        ttlMillis: Long = DEFAULT_TTL_MILLIS
    ) {
        require(messageId.isNotBlank() && messageId.length <= 160)
        require(recipientDeviceId.isNotBlank() && recipientDeviceId.length <= 200)
        require(ciphertext.isNotEmpty() && ciphertext.size <= MAX_ENVELOPE_BYTES)
        require(ttlMillis in MIN_TTL_MILLIS..MAX_TTL_MILLIS)

        val values = ContentValues().apply {
            put("message_id", messageId)
            put("recipient_device_id", recipientDeviceId)
            put("ciphertext", ciphertext)
            put("created_at", now)
            put("expires_at", now + ttlMillis)
            put("attempts", 0)
            put("next_attempt_at", now)
            put("state", STATE_PENDING)
        }
        writableDatabase.insertOrThrow(TABLE, null, values)
    }

    @Synchronized
    fun due(now: Long = System.currentTimeMillis(), limit: Int = 30): List<QueuedEnvelope> {
        require(limit in 1..100)
        val result = mutableListOf<QueuedEnvelope>()
        readableDatabase.query(
            TABLE,
            arrayOf("message_id", "recipient_device_id", "ciphertext", "created_at", "expires_at", "attempts"),
            "state = ? AND next_attempt_at <= ? AND expires_at > ?",
            arrayOf(STATE_PENDING, now.toString(), now.toString()),
            null, null, "created_at ASC", limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += QueuedEnvelope(
                    messageId = cursor.getString(0),
                    recipientDeviceId = cursor.getString(1),
                    ciphertext = cursor.getBlob(2),
                    createdAt = cursor.getLong(3),
                    expiresAt = cursor.getLong(4),
                    attempts = cursor.getInt(5)
                )
            }
        }
        return result
    }

    @Synchronized
    fun scheduleRetry(messageId: String, nextAttemptAt: Long) {
        writableDatabase.update(
            TABLE,
            ContentValues().apply {
                put("attempts", "attempts + 1")
            },
            "message_id = ? AND state = ?",
            arrayOf(messageId, STATE_PENDING)
        )
        writableDatabase.execSQL(
            "UPDATE $TABLE SET attempts = attempts + 1, next_attempt_at = ? WHERE message_id = ? AND state = ?",
            arrayOf(nextAttemptAt, messageId, STATE_PENDING)
        )
    }

    /** Call only after validating the recipient's authenticated delivery receipt. */
    @Synchronized
    fun markDelivered(messageId: String) {
        writableDatabase.delete(TABLE, "message_id = ? AND state = ?", arrayOf(messageId, STATE_PENDING))
    }

    @Synchronized
    fun removeExpired(now: Long = System.currentTimeMillis()): Int =
        writableDatabase.delete(TABLE, "expires_at <= ?", arrayOf(now.toString()))

    @Synchronized
    fun pendingCount(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE WHERE state = ?",
            arrayOf(STATE_PENDING)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    companion object {
        private const val DB_NAME = "nexor_delivery_queue.db"
        private const val DB_VERSION = 1
        private const val TABLE = "outgoing_envelopes"
        private const val STATE_PENDING = "PENDING"
        private const val MAX_ENVELOPE_BYTES = 25 * 1024 * 1024
        private const val MIN_TTL_MILLIS = 60_000L
        private const val MAX_TTL_MILLIS = 30L * 24 * 60 * 60 * 1000
        private const val DEFAULT_TTL_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}
