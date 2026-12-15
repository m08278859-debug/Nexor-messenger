package com.nexor.messenger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageNodeSecretFormatTest {
    @Test
    fun acceptsOnlyExpectedAesGcmTokenRecordSize() {
        assertTrue(StorageNodeSecretFormat.isValidPackedSize(75))
        assertFalse(StorageNodeSecretFormat.isValidPackedSize(0))
        assertFalse(StorageNodeSecretFormat.isValidPackedSize(74))
        assertFalse(StorageNodeSecretFormat.isValidPackedSize(76))
        assertFalse(StorageNodeSecretFormat.isValidPackedSize(Long.MAX_VALUE))
    }
}
