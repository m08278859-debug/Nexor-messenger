package com.nexor.messenger

import org.junit.Assert.*
import org.junit.Test

class DeviceCompatibilityTest {
    @Test fun recognizesRequestedManufacturersAndAliases() {
        val cases = mapOf(
            "HTC" to "HTC",
            "BlackBerry" to "BlackBerry",
            "Sony Ericsson" to "Sony Ericsson",
            "Siemens" to "Siemens",
            "BenQ-Siemens" to "BenQ-Siemens",
            "Alcatel" to "Alcatel / TCL",
            "Philips" to "Philips",
            "Panasonic" to "Panasonic",
            "Sagem" to "Sagem",
            "Mitsubishi" to "Mitsubishi",
            "NEC" to "NEC",
            "Toshiba" to "Toshiba",
            "Fujitsu" to "Fujitsu",
            "Ericsson" to "Ericsson",
            "Palm" to "Palm",
            "Sharp" to "Sharp",
            "Vertu" to "Vertu",
            "LeEco" to "LeEco / LeTV",
            "Essential" to "Essential",
            "Smartisan" to "Smartisan",
            "Gionee" to "Gionee",
            "Coolpad" to "Coolpad",
            "Elephone" to "Elephone",
            "UMIDIGI" to "UMIDIGI",
            "Vernee" to "Vernee",
            "Homtom" to "Homtom",
            "Leagoo" to "Leagoo",
            "YotaPhone" to "Yota",
            "TCL" to "Alcatel / TCL",
            "LeTV" to "LeEco / LeTV"
        )
        cases.forEach { (input, expected) ->
            assertEquals(input, expected, DeviceCompatibility.classifyManufacturer(input))
        }
    }

    @Test fun gatesNewerAndroidFeaturesByApiLevel() {
        val androidO = DeviceCompatibility.capabilities("HTC", "", 26, false, false)
        assertTrue(androidO.supportsForegroundServices)
        assertFalse(androidO.requiresRuntimeNotificationPermission)
        assertFalse(androidO.supportsSpecialUseForegroundService)

        val android13 = DeviceCompatibility.capabilities("BlackBerry", "", 33, true, true)
        assertTrue(android13.requiresRuntimeNotificationPermission)
        assertFalse(android13.supportsSpecialUseForegroundService)

        val android14 = DeviceCompatibility.capabilities("Yota", "", 34, true, false)
        assertTrue(android14.supportsSpecialUseForegroundService)
        assertFalse(android14.hasMicrophone)
    }

    @Test fun unknownManufacturersUseGenericFallback() {
        assertEquals(
            "Other / unrecognized",
            DeviceCompatibility.classifyManufacturer("ExampleVendor", "ExampleBrand")
        )
    }
}
