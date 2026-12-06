package dev.kryvanta.olyvexis.stream

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log

/**
 * Advertises the active LAN desktop session via mDNS / DNS-SD (`NsdManager`) so compatible browsers
 * and discovery tools on the LAN can locate Olyvexis without typing raw IP addresses.
 */
class MdnsAdvertiser(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    fun start(port: Int, https: Boolean) {
        val manager = nsd ?: return
        stop()
        val info = NsdServiceInfo().apply {
            serviceName = "Olyvexis"
            serviceType = if (https) "_https._tcp." else "_http._tcp."
            setPort(port)
        }
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "mDNS registered ${serviceInfo.serviceName} (${serviceInfo.serviceType}) :$port")
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.d(TAG, "mDNS registration failed: $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        listener = reg
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg) }
            .onFailure {
                listener = null
                Log.d(TAG, "Could not start mDNS advertisement", it)
            }
    }

    fun stop() {
        val reg = listener ?: return
        listener = null
        runCatching { nsd?.unregisterService(reg) }
    }

    private companion object {
        const val TAG = "Olyvexis/mDNS"
    }
}
