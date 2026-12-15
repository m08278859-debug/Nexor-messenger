package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MessageHistoryIntegrityTest {
    @Test
    fun cleanHistoryReturnsRecordsUnchanged() {
        val records = emptyList<LocalMessageRecord>()
        val result = MessageHistoryReadResult(records, emptyList())

        assertSame(result, result.requireClean())
        assertEquals(0, result.corruptRecordIds.size)
    }

    @Test
    fun damagedHistoryFailsClosedAndReportsCount() {
        val result = MessageHistoryReadResult(
            records = emptyList(),
            corruptRecordIds = listOf("hashed-record-a", "hashed-record-b")
        )

        try {
            result.requireClean()
            throw AssertionError("Corrupt history must not be reported as clean")
        } catch (error: MessageHistoryIntegrityException) {
            assertEquals(2, error.corruptRecordCount)
        }
    }
}
