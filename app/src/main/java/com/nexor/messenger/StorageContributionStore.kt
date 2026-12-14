package com.nexor.messenger

import android.content.Context
import android.os.StatFs
import java.util.UUID

data class StorageContribution(
    val enabled: Boolean,
    val gigabytes: Int,
    val nodeId: String?
)

/**
 * Stores a user's explicit storage-sharing choice on this device.
 * This is a pending contribution preference only; it does not start a network
 * storage node or reserve/consume disk space until the node service is deployed.
 */
class StorageContributionStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun read(): StorageContribution = StorageContribution(
        enabled = prefs.getBoolean(ENABLED, false),
        gigabytes = prefs.getInt(GIGABYTES, 0),
        nodeId = prefs.getString(NODE_ID, null)
    )

    fun availableGiB(): Int {
        val stats = StatFs(appContext.filesDir.absolutePath)
        val free = stats.availableBytes / (1024L * 1024L * 1024L)
        return free.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    @Synchronized
    fun enable(gigabytes: Int): StorageContribution {
        require(gigabytes > 0) { "Укажи количество гигабайтов больше нуля." }
        require(gigabytes <= availableGiB()) {
            "На устройстве сейчас недостаточно свободного места для такого объёма."
        }
        val nodeId = prefs.getString(NODE_ID, null) ?: UUID.randomUUID().toString()
        check(prefs.edit()
            .putBoolean(ENABLED, true)
            .putInt(GIGABYTES, gigabytes)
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
        const val GIGABYTES = "gigabytes"
        const val NODE_ID = "node_id"
    }
}
