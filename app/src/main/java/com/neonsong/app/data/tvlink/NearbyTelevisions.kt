package com.neonsong.app.data.tvlink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.neonsong.app.data.desktop.isLanAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

internal class NearbyTelevisions @Inject constructor(@ApplicationContext private val context: Context) {
    // Advertisements are hints. Pairing still requires a comparison on the TV.
    @Suppress("DEPRECATION")
    fun addresses() = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val found = ConcurrentHashMap<String, String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) { close() }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onServiceLost(info: NsdServiceInfo) {
                found.remove(info.serviceName)
                trySend(found.values.distinct().sorted())
            }
            override fun onServiceFound(info: NsdServiceInfo) {
                if (found.size >= 12) return
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, error: Int) = Unit
                        override fun onServiceResolved(service: NsdServiceInfo) {
                            val ip = service.host?.hostAddress ?: return
                            if (service.port == TV_PORT && isLanAddress(ip)) {
                                found[info.serviceName] = ip
                                trySend(found.values.distinct().sorted())
                            }
                        }
                    })
                }
            }
        }
        nsd.discoverServices(TV_SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
}
