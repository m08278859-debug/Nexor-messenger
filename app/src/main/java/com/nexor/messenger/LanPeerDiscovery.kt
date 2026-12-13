package com.nexor.messenger

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Experimental, infrastructure-free peer discovery for devices on the same Wi-Fi/LAN.
 *
 * This class only discovers reachable LAN endpoints. It does not create an encrypted
 * transport, traverse carrier NAT, or provide internet-wide discovery.
 */
internal class LanPeerDiscovery(
    context: Context,
    private val onPeerFound: (LanPeer) -> Unit,
    private val onError: (String) -> Unit = {}
) : Closeable {
    data class LanPeer(
        val nexterId: String,
        val host: String,
        val port: Int
    )

    private val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val closed = AtomicBoolean(false)
    private val resolved = ConcurrentHashMap.newKeySet<String>()
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun advertise(nexterId: String, port: Int) {
        require(nexterId.matches(Regex("[A-Za-z0-9_-]{6,64}"))) { "Invalid Nexter ID" }
        require(port in 1..65535) { "Invalid listening port" }
        check(!closed.get()) { "Discovery is closed" }

        val info = NsdServiceInfo().apply {
            serviceName = "Nexter-$nexterId"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute(ATTR_ID, nexterId.toByteArray(Charsets.UTF_8))
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                onError("LAN_ADVERTISE_FAILED:$errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                onError("LAN_STOP_ADVERTISE_FAILED:$errorCode")
            }
        }
        registrationListener = listener
        manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun discover() {
        check(!closed.get()) { "Discovery is closed" }
        if (discoveryListener != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != SERVICE_TYPE) return
                val key = serviceInfo.serviceName
                if (!resolved.add(key)) return
                manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        resolved.remove(key)
                        onError("LAN_RESOLVE_FAILED:$errorCode")
                    }
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val id = runCatching {
                            String(info.attributes[ATTR_ID] ?: return, Charsets.UTF_8)
                        }.getOrNull()
                        val host = info.host?.hostAddress
                        val port = info.port
                        if (!id.isNullOrBlank() && host != null && port in 1..65535) {
                            onPeerFound(LanPeer(id, host, port))
                        }
                    }
                })
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                resolved.remove(serviceInfo.serviceName)
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                onError("LAN_DISCOVERY_START_FAILED:$errorCode")
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                onError("LAN_DISCOVERY_STOP_FAILED:$errorCode")
                runCatching { manager.stopServiceDiscovery(this) }
            }
        }
        discoveryListener = listener
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        discoveryListener?.let { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        registrationListener?.let { listener ->
            runCatching { manager.unregisterService(listener) }
        }
        registrationListener = null
        resolved.clear()
    }

    private companion object {
        const val SERVICE_TYPE = "_nexter._tcp."
        const val ATTR_ID = "nexterid"
    }
}
