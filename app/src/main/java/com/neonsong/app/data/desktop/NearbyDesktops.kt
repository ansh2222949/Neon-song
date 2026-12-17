package com.neonsong.app.data.desktop

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

internal class NearbyDesktops @Inject constructor(@ApplicationContext private val context: Context) {
    // DNS-SD identifies nearby names only. A service advertisement can never supply a trusted pin.
    fun names() = combine(browse("_neonsong._tcp."), browse("_lastwave._tcp.")) { a, b ->
        (a + b).sorted()
    }

    private fun browse(type: String) = callbackFlow {
        val manager = context.getSystemService(NsdManager::class.java)
        val names = mutableSetOf<String>()
        trySend(emptySet<String>())
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { close() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                val name = service.serviceName.orEmpty()
                if (names.size < 24 && name.length in 1..63 && name.none { it.isISOControl() }) {
                    names.add(name)
                    trySend(names.toSet())
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                names.remove(service.serviceName)
                trySend(names.toSet())
            }
        }
        manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { manager.stopServiceDiscovery(listener) } }
    }
}
