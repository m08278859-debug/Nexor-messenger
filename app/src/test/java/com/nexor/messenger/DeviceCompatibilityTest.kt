package com.nexor.messenger

import org.junit.Assert.*
import org.junit.Test

class DeviceCompatibilityTest {
    @Test fun recognizesRequestedManufacturersAndAliases() {
        val cases = mapOf(
            "HTC" to "HTC",
            "BlackBerry" to "BlackBerry",
            "Sony Ericsson" to "Sony Ericsson",
            "BenQ-Siemens" to "BenQ-Siemens",
            "Alcatel" to "Alcatel / TCL",
            "TCL" to "Alcatel / TCL",
            "LeTV" to "LeEco / LeTV",
            "YotaPhone" to "Yota",
            "UMIDIGI" to "UMIDIGI",
            "NEC" to "NEC"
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
