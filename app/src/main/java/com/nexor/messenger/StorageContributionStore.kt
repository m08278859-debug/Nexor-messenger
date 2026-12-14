package com.nexor.messenger

import android.content.Context
import android.os.StatFs
import java.util.UUID

data class StorageContribution(
    val enabled: Boolean,
    val gigabytes: Double,
    val nodeId: String?
)

/**
 * Stores a user's explicit storage-sharing choice on this device.
 * Ordinary-user quota is exactly 1 GiB. It is a hard storage ceiling, not a promise
 * that the app will write filler bytes: real encrypted blocks occupy space as needed.
 */
class StorageContributionStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun read(): StorageContribution {
        // Migrate earlier whole-GiB integer preferences without losing consent or node ID.
        val storedGigabytes = if (prefs.contains(GIGABYTES_FLOAT)) {
            prefs.getFloat(GIGABYTES_FLOAT, 0f).toDouble()
        } else {
            prefs.getInt(GIGABYTES_LEGACY, 0).toDouble()
        }
        // Existing ordinary-user contributions are normalized to the new exact 1 GiB cap.
        val gigabytes = if (prefs.getBoolean(ENABLED, false) && storedGigabytes > 0.0) 1.0 else storedGigabytes
        return StorageContribution(
            enabled = prefs.getBoolean(ENABLED, false),
            gigabytes = gigabytes,
            nodeId = prefs.getString(NODE_ID, null)
        )
    }

    fun availableGiB(): Double {
        val stats = StatFs(appContext.filesDir.absolutePath)
        return stats.availableBytes.toDouble() / BYTES_PER_GIB
    }

    @Synchronized
    fun enable(gigabytes: Double): StorageContribution {
        require(gigabytes == REQUIRED_GIB) {
            "Для обычного пользователя выделяется ровно 1 ГБ."
        }
        require(gigabytes <= availableGiB()) {
            "На устройстве сейчас недостаточно свободного места для такого объёма."
        }
        val nodeId = prefs.getString(NODE_ID, null) ?: UUID.randomUUID().toString()
        check(prefs.edit()
            .putBoolean(ENABLED, true)
            .putFloat(GIGABYTES_FLOAT, gigabytes.toFloat())
            .remove(GIGABYTES_LEGACY)
            .putString(NODE_ID, nodeId)
            .commit()) { "Не удалось сохранить настройку пожертвования." }
        return read()
    }

    @Synchronized
    fun disable(): StorageContribution {
        check(prefs.edit().putBoolean(ENABLED, false).commit()) {
            "Не удалось отключить пожертвование."
        }
        return read()
    }

    private companion object {
        const val PREFS = "nexor_storage_contribution"
        const val ENABLED = "enabled"
        const val GIGABYTES_FLOAT = "gigabytes_float"
        const val GIGABYTES_LEGACY = "gigabytes"
        const val NODE_ID = "node_id"
        const val REQUIRED_GIB = 1.0
        const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
    }
}
