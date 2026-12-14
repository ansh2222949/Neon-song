package com.neonsong.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neonsong.app.data.local.SettingsPreferences
import com.neonsong.app.data.local.ProviderKeys
import com.neonsong.app.data.local.ProviderAccess
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.neonsong.app.data.plugin.InstalledProviderModule
import com.neonsong.app.data.plugin.ModuleInstallResult
import com.neonsong.app.data.plugin.ModuleManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Named
import okhttp3.OkHttpClient

/**
 * Settings -> Provider Modules: install (.lwp), enable/disable, remove.
 * Resolution itself runs in the player; this screen only manages packages.
 */
@HiltViewModel
class ModulesViewModel @Inject constructor(
    private val moduleManager: ModuleManager,
    private val settingsPreferences: SettingsPreferences,
    private val providerAccess: ProviderAccess,
    private val neonAudioGatewayClient: com.neonsong.app.data.gateway.NeonAudioGatewayClient,
    @Named("addonProbe") private val addonProbeClient: OkHttpClient,
) : ViewModel() {

    private val refreshTick = MutableStateFlow(0)

    val modules: StateFlow<List<InstalledProviderModule>> = refreshTick
        .flatMapLatest { flow { emit(moduleManager.list()) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val preferModules: StateFlow<Boolean> = settingsPreferences.settings
        .map { it.preferProviderModules }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val addonUrl: StateFlow<String?> = settingsPreferences.addonUrl
    val addonName: StateFlow<String?> = settingsPreferences.addonName
    val addonSigningKey: StateFlow<String?> = settingsPreferences.addonSigningKey
    val addonEnabled: StateFlow<Boolean> = settingsPreferences.addonEnabled

    val gatewayEnabled: StateFlow<Boolean> = settingsPreferences.latestSettings
        .map { it.neonGatewayEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val gatewayQuality: StateFlow<Int> = settingsPreferences.latestSettings
        .map { it.neonGatewayQuality }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 320)

    val gatewayCustomUrl: StateFlow<String> = settingsPreferences.latestSettings
        .map { it.neonGatewayCustomUrl }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    fun setGatewayEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setNeonGatewayEnabled(enabled)
            if (enabled) neonAudioGatewayClient.resetCooldown()
            _notice.value = if (enabled) "Neon Audio Gateway enabled (320k AAC primary)" else "Neon Audio Gateway disabled"
        }
    }

    fun setGatewayQuality(qualityKbps: Int) {
        viewModelScope.launch {
            settingsPreferences.setNeonGatewayQuality(qualityKbps)
            neonAudioGatewayClient.clearCache()
        }
    }

    suspend fun providerKeys() = providerAccess.current()

    fun saveProviderKeys(keys: ProviderKeys) {
        viewModelScope.launch {
            _notice.value = runCatching { settingsPreferences.saveProviderKeys(keys) }
                .fold({ "Provider keys saved on this device" }, { "Could not save provider keys" })
        }
    }

    private fun validEndpoint(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty() &&
            parsed.query == null && parsed.fragment == null
    }

    fun saveGatewayCustomUrl(rawUrl: String) {
        if (rawUrl.isNotBlank() && !validEndpoint(rawUrl.trim())) {
            _notice.value = "Use an HTTPS gateway URL without a query or embedded login"
            return
        }
        viewModelScope.launch {
            settingsPreferences.setNeonGatewayCustomUrl(rawUrl.trim().takeIf { it.isNotBlank() })
            neonAudioGatewayClient.clearCache()
            neonAudioGatewayClient.resetCooldown()
            _notice.value = if (rawUrl.isBlank()) "Switched to built-in on-device Gateway" else "Saved custom Gateway Worker URL"
        }
    }

    fun testGateway() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val res = neonAudioGatewayClient.testConnection()
                _notice.value = res.getOrElse { "Gateway check failed" }
            } finally {
                _busy.value = false
            }
        }
    }

    private val _addonHealth = MutableStateFlow<com.neonsong.app.data.addon.AddonHealth?>(null)
    val addonHealth: StateFlow<com.neonsong.app.data.addon.AddonHealth?> = _addonHealth.asStateFlow()

    fun setPreferModules(enabled: Boolean) {
        viewModelScope.launch {
            runCatching { settingsPreferences.setPreferProviderModules(enabled) }
        }
    }

    fun setAddonEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsPreferences.setAddonEnabled(enabled)
        }
    }

    fun saveAddon(rawUrl: String, rawSigningKey: String? = null) {
        val trimmed = rawUrl.trim()
        val trimmedKey = rawSigningKey?.trim()?.takeIf { it.isNotBlank() }
        if (!validEndpoint(trimmed)) {
            _notice.value = "Use an HTTPS add-on URL without a query or embedded login"
            return
        }
        viewModelScope.launch {
            _busy.value = true
            try {
                val client = com.neonsong.app.data.addon.AddonClient(
                    trimmed,
                    client = addonProbeClient,
                    clientSecret = trimmedKey,
                )
                val health = client.health()
                _addonHealth.value = health
                val manifestName = (health as? com.neonsong.app.data.addon.AddonHealth.Ok)
                    ?.displayName?.takeIf { it.isNotBlank() } ?: "HTTP Addon"

                settingsPreferences.saveAddon(trimmed, trimmedKey, manifestName)

                when (health) {
                    is com.neonsong.app.data.addon.AddonHealth.Ok -> _notice.value = "Connected: $manifestName"
                    is com.neonsong.app.data.addon.AddonHealth.Unreachable -> _notice.value = "Saved, but connection failed: ${health.reason}"
                    is com.neonsong.app.data.addon.AddonHealth.Rejected -> _notice.value = "Rejected: ${health.reason}"
                }
            } catch (e: Exception) {
                _notice.value = "Could not connect to the add-on"
            } finally {
                _busy.value = false
            }
        }
    }

    fun removeAddon() {
        viewModelScope.launch {
            settingsPreferences.saveAddon(null, null, null)
            _addonHealth.value = null
            _notice.value = "Addon removed"
        }
    }

    fun testAddon() {
        val current = addonUrl.value
        if (current.isNullOrBlank()) return
        val currentKey = addonSigningKey.value
        viewModelScope.launch {
            _busy.value = true
            try {
                val health = com.neonsong.app.data.addon.AddonClient(
                    current,
                    client = addonProbeClient,
                    clientSecret = currentKey,
                ).health()
                _addonHealth.value = health
                _notice.value = when (health) {
                    is com.neonsong.app.data.addon.AddonHealth.Ok -> "Addon is active and reachable"
                    is com.neonsong.app.data.addon.AddonHealth.Unreachable -> "Addon unreachable: ${health.reason}"
                    is com.neonsong.app.data.addon.AddonHealth.Rejected -> "Addon rejected: ${health.reason}"
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun install(uri: Uri) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _notice.value = null
            try {
                when (val result = moduleManager.install(uri)) {
                    is ModuleInstallResult.Installed ->
                        _notice.value = "Installed ${result.module.manifest.name}"
                    is ModuleInstallResult.Rejected ->
                        _notice.value = result.reason
                }
            } finally {
                _busy.value = false
                refreshTick.value += 1
            }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { moduleManager.setEnabled(id, enabled) }
            refreshTick.value += 1
        }
    }

    fun remove(id: String) {
        viewModelScope.launch {
            val ok = runCatching { moduleManager.remove(id) }.getOrDefault(false)
            _notice.value = if (ok) "Module removed" else "Remove failed"
            refreshTick.value += 1
        }
    }

    fun clearNotice() {
        _notice.value = null
    }
}
