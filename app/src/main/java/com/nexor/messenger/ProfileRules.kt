package com.nexor.messenger

object ProfileRules {
    fun isValidNickname(value: String): Boolean {
        val normalized = value.trim()
        return normalized.length in 2..24 && normalized.none { it.isISOControl() }
    }

    /** Accepts international E.164 numbers with common visual separators. */
    fun isValidOptionalPhone(value: String): Boolean {
        val normalized = value.trim().replace(Regex("[\\s()-]"), "")
        return normalized.matches(Regex("\\+[1-9][0-9]{7,14}"))
    }
}
