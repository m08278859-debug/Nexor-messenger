package com.nexor.messenger

object ProfileRules {
    fun isValidNickname(value: String): Boolean {
        val normalized = value.trim()
        return normalized.length in 2..24 && normalized.none { it.isISOControl() }
    }
}
