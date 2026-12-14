package com.nexor.messenger

import android.content.Context
import android.os.StatFs
import java.util.UUID

enum class StorageContributorRole { USER, MODERATOR, ADMIN }

data class StorageContribution(
    val enabled: Boolean,
    val gigabytes: Double,
    val nodeId: String?,
    val role: StorageContributorRole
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
        val enabled = prefs.getBoolean(ENABLED, false)
        val role = runCatching {
            StorageContributorRole.valueOf(prefs.getString(ROLE, StorageContributorRole.USER.name)!!)
        }.getOrDefault(StorageContributorRole.USER)
        // Old contributions without an explicit local elevated-role setting are
        // normalized to the ordinary-user ceiling. This is not server-side role proof.
        val gigabytes = if (enabled && role == StorageContributorRole.USER && storedGigabytes > 0.0) {
            REQUIRED_GIB
        } else storedGigabytes
        return StorageContribution(
            enabled = enabled,
            gigabytes = gigabytes,
            nodeId = prefs.getString(NODE_ID, null),
            role = role
        )
    }

    fun availableGiB(): Double {
        val stats = StatFs(appContext.filesDir.absolutePath)
        return stats.availableBytes.toDouble() / BYTES_PER_GIB
    }

    /** Leaves at least one GiB free for Android and other apps. */
    fun maxSafeContributionGiB(): Double = (availableGiB() - RESERVED_FREE_GIB).coerceAtLeast(0.0)

    @Synchronized
    fun enable(
        gigabytes: Double,
        role: StorageContributorRole = StorageContributorRole.USER
    ): StorageContribution {
        require(gigabytes.isFinite() && gigabytes >= REQUIRED_GIB) {
            "Минимальный объём узла — 1 ГБ."
        }
        if (role == StorageContributorRole.USER) {
            require(gigabytes == REQUIRED_GIB) {
                "Обычный пользователь может выделить ровно 1 ГБ."
            }
        }
        require(gigabytes <= maxSafeContributionGiB()) {
            "Нельзя выделить столько памяти: оставь не менее 1 ГБ свободным для работы телефона."
        }
        val nodeId = prefs.getString(NODE_ID, null) ?: UUID.randomUUID().toString()
        check(prefs.edit()
            .putBoolean(ENABLED, true)
            .putFloat(GIGABYTES_FLOAT, gigabytes.toFloat())
            .putString(ROLE, role.name)
            .remove(GIGABYTES_LEGACY)
            .putString(NODE_ID, nodeId)
            .commit()) { "Не удалось сохранить настройку пожертвования." }
        return read()
    }

    @Synchronized
    fun disable(): StorageContribution {
        check(prefs.edit().putBoolean(ENABLED, false).putString(ROLE, StorageContributorRole.USER.name).commit()) {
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
        const val ROLE = "contributor_role"
        const val REQUIRED_GIB = 1.0
        const val RESERVED_FREE_GIB = 1.0
        const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0
    }
}
