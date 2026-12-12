package com.nexor.messenger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSafetyChecksTest {
    @Test
    fun detectsPasswordAndOneTimeCodeWithoutReturningMessageText() {
        val findings = MessageSafetyChecks.findSensitiveData(
            "Пароль: qwerty123, код подтверждения 482915"
        )
        assertTrue(findings.any { it.kind == MessageSafetyChecks.SensitiveKind.PASSWORD })
        assertTrue(findings.any { it.kind == MessageSafetyChecks.SensitiveKind.ONE_TIME_CODE })
        assertTrue(findings.none { it.explanation.contains("qwerty123") })
    }

    @Test
    fun detectsPossiblePhoneNumber() {
        val findings = MessageSafetyChecks.findSensitiveData("Мой номер +49 151 23456789")
        assertTrue(findings.any { it.kind == MessageSafetyChecks.SensitiveKind.PHONE_NUMBER })
    }

    @Test
    fun doesNotFlagOrdinaryTextAsSensitive() {
        assertTrue(MessageSafetyChecks.findSensitiveData("Привет! Увидимся завтра.").isEmpty())
    }

    @Test
    fun warnsOnNonHttpsAndPunycodeHosts() {
        val http = MessageSafetyChecks.inspectUrl("http://example.com/path")
        assertTrue(http.risks.contains(MessageSafetyChecks.LinkRisk.NOT_HTTPS))

        val punycode = MessageSafetyChecks.inspectUrl("https://xn--e1afmkfd.example")
        assertTrue(punycode.risks.contains(MessageSafetyChecks.LinkRisk.PUNYCODE_HOST))
    }

    @Test
    fun warnsOnUrlsWithUserInfoAndIpHosts() {
        val userInfo = MessageSafetyChecks.inspectUrl("https://trusted.example@evil.example/path")
        assertTrue(userInfo.risks.contains(MessageSafetyChecks.LinkRisk.USER_INFO))

        val ip = MessageSafetyChecks.inspectUrl("https://192.0.2.10/path")
        assertTrue(ip.risks.contains(MessageSafetyChecks.LinkRisk.IP_ADDRESS))
    }

    @Test
    fun marksMalformedUrlsInvalid() {
        assertTrue(
            MessageSafetyChecks.inspectUrl("not a url").risks
                .contains(MessageSafetyChecks.LinkRisk.INVALID_URL)
        )
    }
}
