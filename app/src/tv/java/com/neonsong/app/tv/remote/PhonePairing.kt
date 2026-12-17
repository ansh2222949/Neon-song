package com.neonsong.app.tv.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.desktop.isLanAddress
import com.neonsong.app.data.tvlink.TV_PORT
import com.neonsong.app.data.tvlink.TV_SERVICE
import com.neonsong.app.data.tvlink.equalSecrets
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import javax.inject.Inject

@HiltViewModel
internal class PhonePairing @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DataStore<Preferences>,
    private val playback: PhonePlayback,
) : ViewModel(), PhoneAccess {
    private val key = stringPreferencesKey("tv_phone_grant_v1")
    private val grant = MutableStateFlow<String?>(null)
    private val identity by lazy { TelevisionIdentity.load() }
    private var timer: Job? = null
    private var decision: CompletableDeferred<Boolean>? = null
    val armed = MutableStateFlow(false)
    val paired = MutableStateFlow(false)
    val shareLibrary = MutableStateFlow(false)
    val digits = MutableStateFlow<String?>(null)
    val address = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)

    fun start() {
        error.value = null
        timer?.cancel()
        armed.value = true
        timer = viewModelScope.launch {
            delay(120_000)
            cancelPairing()
        }
    }

    fun answer(allow: Boolean) { decision?.complete(allow) }

    fun cancelPairing() {
        answer(false)
        timer?.cancel()
        armed.value = false
        digits.value = null
    }

    fun forget() {
        cancelPairing()
        grant.value = null
        shareLibrary.value = false
        paired.value = false
        viewModelScope.launch {
            try {
                store.edit { it.remove(key) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error.value = "Could not save revocation. Try disconnecting again."
                paired.value = true
            }
        }
    }

    override fun acceptsPairing() = armed.value

    override fun authorized(grantHash: String) = grant.value?.let { equalSecrets(grantHash, it) } == true

    override suspend fun approve(digits: String, grantHash: String): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!armed.value || decision != null) return@withContext false
        val answer = CompletableDeferred<Boolean>()
        decision = answer
        this@PhonePairing.digits.value = digits
        try {
            if (!answer.await() || !armed.value) return@withContext false
            shareLibrary.value = false
            store.edit { it[key] = grantHash }
            grant.value = grantHash
            paired.value = true
            true
        } finally {
            decision = null
            cancelPairing()
        }
    }

    suspend fun whileVisible() {
        try {
            grant.value = store.data.first()[key]
            paired.value = grant.value != null
            combine(armed, grant) { open, saved -> open || saved != null }
                .distinctUntilChanged().collectLatest { enabled ->
                    if (enabled) withContext(Dispatchers.IO) { host() }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error.value = "Could not open the TV receiver. Reopen Neon Song and try again."
        } finally {
            shareLibrary.value = false
            cancelPairing()
            address.value = null
        }
    }

    private fun localIp(): InetAddress? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
        return cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
            ?.firstOrNull { it is Inet4Address && isLanAddress(it.hostAddress.orEmpty()) }
    }

    private suspend fun host() = coroutineScope {
        flow {
            while (isActive) {
                emit(localIp())
                delay(4000)
            }
        }.distinctUntilChanged().collectLatest { ip ->
            if (ip == null) {
                error.value = "Connect the TV to Wi-Fi or Ethernet."
                return@collectLatest
            }
            while (isActive) {
                try {
                    PhoneServer(identity, this@PhonePairing) {
                        playback.newSession { shareLibrary.value }
                    }.use { server ->
                        server.bind(ip, TV_PORT)
                        val unregister = advertise()
                        address.value = ip.hostAddress
                        error.value = null
                        try {
                            coroutineScope {
                                launch(Dispatchers.IO) { server.listen() }
                                try { awaitCancellation() } finally { server.close() }
                            }
                        } finally {
                            unregister()
                            address.value = null
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    error.value = "TV remote unavailable. Retrying…"
                    delay(5000)
                }
            }
        }
    }

    private fun advertise(): () -> Unit {
        val nsd = context.getSystemService(NsdManager::class.java)
        val info = NsdServiceInfo().apply {
            port = TV_PORT
            serviceType = TV_SERVICE
            serviceName = "Neon Song TV"
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
        return { runCatching { nsd.unregisterService(listener) } }
    }
}
