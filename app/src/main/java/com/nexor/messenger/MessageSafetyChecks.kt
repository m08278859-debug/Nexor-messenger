package com.nexor.messenger

import java.net.URI
import java.util.Locale

/**
 * Offline, best-effort warnings for a future message composer.
 *
 * This is not antivirus, DLP, or a guarantee that every secret or malicious URL is detected.
 * The caller must show the warning locally before sending; never upload message text for scanning.
 */
object MessageSafetyChecks {
    enum class SensitiveKind { PASSWORD, ONE_TIME_CODE, PHONE_NUMBER }

    data class SensitiveFinding(val kind: SensitiveKind, val explanation: String)

    enum class LinkRisk { NOT_HTTPS, IP_ADDRESS, USER_INFO, PUNYCODE_HOST, INVALID_URL }

    data class LinkFinding(val url: String, val risks: Set<LinkRisk>) {
        val shouldWarn: Boolean get() = risks.isNotEmpty()
    }

    private val passwordPattern = Regex(
        """(?iu)\\b(password|passcode|парол[ья]|пин-код|pin)\\s*[:=]?\\s*\\S{3,}"""
    )
    private val otpContextPattern = Regex(
        """(?iu)(код подтверждения|одноразовый код|verification code|one.time code|otp)[^0-9]{0,20}([0-9]{4,8})"""
    )
    private val phonePattern = Regex(
        """(?<![A-Za-z0-9])(?:\\+|00)?[0-9](?:[0-9 ()-]{6,}[0-9])(?![A-Za-z0-9])"""
    )

    fun findSensitiveData(text: String): List<SensitiveFinding> {
        val findings = mutableListOf<SensitiveFinding>()
        if (passwordPattern.containsMatchIn(text)) {
            findings += SensitiveFinding(
                SensitiveKind.PASSWORD,
                "Похоже, здесь указан пароль или PIN-код."
            )
        }
        if (otpContextPattern.containsMatchIn(text)) {
            findings += SensitiveFinding(
                SensitiveKind.ONE_TIME_CODE,
                "Похоже, здесь указан одноразовый код подтверждения."
            )
        }
        if (phonePattern.containsMatchIn(text)) {
            findings += SensitiveFinding(
                SensitiveKind.PHONE_NUMBER,
                "В сообщении может быть номер телефона."
            )
        }
        return findings.distinctBy { it.kind }
    }

    /**
     * Checks URL structure only. It does not contact a reputation service or download anything.
     */
    fun inspectUrl(value: String): LinkFinding {
        val trimmed = value.trim()
        val risks = linkedSetOf<LinkRisk>()
        try {
            val parsed = URI(trimmed)
            val scheme = parsed.scheme?.lowercase(Locale.ROOT)
            val host = parsed.host?.lowercase(Locale.ROOT)

            if (parsed.rawUserInfo != null || parsed.rawAuthority?.contains('@') == true) {
                risks += LinkRisk.USER_INFO
            }
            if (scheme != "https") risks += LinkRisk.NOT_HTTPS
            if (host == null) {
                risks += LinkRisk.INVALID_URL
            } else {
                if (host.startsWith("xn--") || host.split('.').any { it.startsWith("xn--") }) {
                    risks += LinkRisk.PUNYCODE_HOST
                }
                if (IPV4_PATTERN.matches(host)) risks += LinkRisk.IP_ADDRESS
            }
        } catch (_: Exception) {
            risks += LinkRisk.INVALID_URL
        }
        return LinkFinding(trimmed, risks)
    }

    private val IPV4_PATTERN = Regex(
        """^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$"""
    )
}
