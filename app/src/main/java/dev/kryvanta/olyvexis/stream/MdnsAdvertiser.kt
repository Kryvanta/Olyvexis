package dev.kryvanta.olyvexis.stream

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import dev.kryvanta.suite.ContinuityProtocol

/**
 * Advertises the active LAN desktop session via mDNS / DNS-SD (`NsdManager`) for both standard
 * HTTP/HTTPS discovery and Kryvanta Continuity (`_kryvanta._tcp.`).
 */
class MdnsAdvertiser(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val listeners = mutableListOf<NsdManager.RegistrationListener>()

    fun start(port: Int, https: Boolean) {
        val manager = nsd ?: return
        stop()
        register(manager, "Olyvexis", if (https) "_https._tcp." else "_http._tcp.", port)
        register(manager, "Olyvexis", ContinuityProtocol.SERVICE_TYPE, port)
    }

    private fun register(manager: NsdManager, name: String, type: String, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = type
            setPort(port)
        }
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "mDNS registered ${serviceInfo.serviceName} (${serviceInfo.serviceType}) :$port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        listeners += reg
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg) }
            .onFailure { listeners.remove(reg) }
    }

    fun stop() {
        val regs = listeners.toList()
        listeners.clear()
        regs.forEach { reg -> runCatching { nsd?.unregisterService(reg) } }
    }

    private companion object {
        const val TAG = "Olyvexis/mDNS"
    }
}
