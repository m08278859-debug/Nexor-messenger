package com.nexor.messenger

import android.content.Context
import java.net.NetworkInterface

data class StorageNodeRuntime(
    val running: Boolean,
    val port: Int,
    val endpoint: String,
    val message: String
)

internal class StorageNodeRuntimeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun read(): StorageNodeRuntime {
        val running = prefs.getBoolean(RUNNING, false)
        val port = prefs.getInt(PORT, StorageNodeServer.DEFAULT_PORT)
        val host = localAddress()
        val endpoint = if (host.isBlank()) "IP-адрес недоступен" else "http://$host:$port"
        return StorageNodeRuntime(running, port, endpoint, prefs.getString(MESSAGE, "").orEmpty())
    }

    fun set(running: Boolean, port: Int = StorageNodeServer.DEFAULT_PORT, message: String) {
        prefs.edit().putBoolean(RUNNING, running).putInt(PORT, port).putString(MESSAGE, message).apply()
    }

    private fun localAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return ""
            interfaces.toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is java.net.Inet4Address && it.isSiteLocalAddress && !it.isLoopbackAddress }
                .firstOrNull()?.hostAddress.orEmpty()
        } catch (_: Exception) { "" }
    }

    private companion object {
        const val PREFS = "nexor_storage_node_runtime"
        const val RUNNING = "running"
        const val PORT = "port"
        const val MESSAGE = "message"
    }
}
