package com.nexor.messenger

import org.junit.Assert.*
import org.junit.Test

class PeerSessionIdentityTest {
    @Test fun stableIdentityIgnoresOneTimePrekeyChanges() {
        val first = PeerSessionIdentity.fingerprint("alice", "curve-key", "ed-key")
        val second = PeerSessionIdentity.fingerprint("alice", "curve-key", "ed-key")
        assertEquals(first, second)
        assertTrue(PeerSessionIdentity.matches(first, second))
    }

    @Test fun changedLongTermKeyChangesBinding() {
        val original = PeerSessionIdentity.fingerprint("alice", "curve-key-1", "ed-key")
        val changed = PeerSessionIdentity.fingerprint("alice", "curve-key-2", "ed-key")
        assertNotEquals(original, changed)
        assertFalse(PeerSessionIdentity.matches(original, changed))
    }

    @Test fun identityIsBoundToNexorId() {
        val first = PeerSessionIdentity.fingerprint("alice", "curve-key", "ed-key")
        val second = PeerSessionIdentity.fingerprint("mallory", "curve-key", "ed-key")
        assertNotEquals(first, second)
    }

    @Test fun rejectsMalformedStoredFingerprint() {
        assertFalse(PeerSessionIdentity.matches("abc", "0".repeat(64)))
        assertFalse(PeerSessionIdentity.matches(null, "0".repeat(64)))
    }
}
