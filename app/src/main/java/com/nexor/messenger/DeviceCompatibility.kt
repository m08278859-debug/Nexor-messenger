package com.nexor.messenger

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Reports capabilities from Android APIs instead of assuming that a brand name
 * uniquely identifies a device's firmware or background-process policy.
 */
internal object DeviceCompatibility {
    data class Capabilities(
        val manufacturerFamily: String,
        val sdkInt: Int,
        val supportsForegroundServices: Boolean,
        val requiresRuntimeNotificationPermission: Boolean,
        val supportsSpecialUseForegroundService: Boolean,
        val hasCamera: Boolean,
        val hasMicrophone: Boolean
    )

    fun classifyManufacturer(manufacturer: String, brand: String = ""): String {
        val value = "$manufacturer $brand".lowercase()
            .replace("_", " ")
            .replace("-", " ")
        return when {
            "htc" in value -> "HTC"
            "blackberry" in value || "black berry" in value -> "BlackBerry"
            "sony ericsson" in value -> "Sony Ericsson"
            "siemens" in value -> if ("benq" in value) "BenQ-Siemens" else "Siemens"
            "alcatel" in value || "tcl" in value -> "Alcatel / TCL"
            "philips" in value -> "Philips"
            "panasonic" in value -> "Panasonic"
            "sagem" in value -> "Sagem"
            "mitsubishi" in value -> "Mitsubishi"
            Regex("\\bnec\\b").containsMatchIn(value) -> "NEC"
            "toshiba" in value -> "Toshiba"
            "fujitsu" in value -> "Fujitsu"
            Regex("\\bericsson\\b").containsMatchIn(value) -> "Ericsson"
            Regex("\\bpalm\\b").containsMatchIn(value) -> "Palm"
            "sharp" in value -> "Sharp"
            "vertu" in value -> "Vertu"
            "leeco" in value || "letv" in value -> "LeEco / LeTV"
            "essential" in value -> "Essential"
            "smartisan" in value -> "Smartisan"
            "gionee" in value -> "Gionee"
            "coolpad" in value -> "Coolpad"
            "elephone" in value -> "Elephone"
            "umidigi" in value -> "UMIDIGI"
            "vernee" in value -> "Vernee"
            "homtom" in value -> "Homtom"
            "leagoo" in value -> "Leagoo"
            "yota" in value -> "Yota"
            else -> "Other / unrecognized"
        }
    }

    fun capabilities(
        manufacturer: String,
        brand: String,
        sdkInt: Int,
        hasCamera: Boolean,
        hasMicrophone: Boolean
    ) = Capabilities(
        manufacturerFamily = classifyManufacturer(manufacturer, brand),
        sdkInt = sdkInt,
        supportsForegroundServices = sdkInt >= 26,
        requiresRuntimeNotificationPermission = sdkInt >= 33,
        supportsSpecialUseForegroundService = sdkInt >= 34,
        hasCamera = hasCamera,
        hasMicrophone = hasMicrophone
    )

    fun read(context: Context): Capabilities {
        val packageManager = context.packageManager
        return capabilities(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
            hasMicrophone = packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        )
    }

    fun userGuidance(context: Context): String {
        val device = read(context)
        val androidVersion = "Android API ${device.sdkInt}"
        val media = when {
            device.hasCamera && device.hasMicrophone -> "камера и микрофон доступны"
            !device.hasCamera && !device.hasMicrophone -> "камера и микрофон отсутствуют — основные текстовые функции остаются доступны"
            !device.hasCamera -> "камера отсутствует — текстовые функции остаются доступны"
            else -> "микрофон отсутствует — текстовые функции остаются доступны"
        }
        val notifications = if (device.requiresRuntimeNotificationPermission) {
            "проверь разрешение уведомлений Nexor в настройках Android"
        } else {
            "уведомления используют системные каналы Android"
        }
        return "Устройство: ${device.manufacturerFamily}, $androidVersion; $media; $notifications. " +
            "На некоторых прошивках HTC, BlackBerry, Sony Ericsson, Siemens и других производителей " +
            "система может ограничивать фоновые процессы. Если узел остановится, проверь системные " +
            "настройки энергосбережения и автозапуска. Nexor не может обходить такие ограничения."
    }
}
