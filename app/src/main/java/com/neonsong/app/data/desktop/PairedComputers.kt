package com.neonsong.app.data.desktop

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.neonsong.app.data.local.readSafely
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

private val secretFormat = Regex("[A-Za-z0-9_-]{43}")

@Serializable
internal class DesktopAddress(val ip: String, val port: Int, val certificate: String) {
    val label get() = "$ip:$port"

    init {
        require(isLanAddress(ip) && port in 1..65535 && secretFormat.matches(certificate))
    }
}

internal fun isLanAddress(ip: String): Boolean {
    val bytes = ip.split('.')
    if (bytes.size != 4 || bytes.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it }) return false
    return when (bytes.first()) {
        "10" -> true
        "172" -> bytes[1].toInt() in 16..31
        "192" -> bytes[1] == "168"
        else -> false
    }
}

// Keep tickets and credentials out of generated toString(), saved state and navigation arguments.
internal class PairingOffer private constructor(val address: DesktopAddress, val ticket: String) {
    companion object {
        private val format = Regex("""LW1\|([0-9.]{7,15}):([1-9][0-9]{0,4})\|([\w-]{43})\|([\w-]{43})""")

        fun read(text: String): PairingOffer? {
            val parts = format.matchEntire(text.trim())?.groupValues ?: return null
            if (!secretFormat.matches(parts[4])) return null
            val address = runCatching { DesktopAddress(parts[1], parts[2].toInt(), parts[3]) }.getOrNull()
            return address?.let { PairingOffer(it, parts[4]) }
        }
    }
}

@Serializable
internal class PairedComputer(val address: DesktopAddress, val token: String) {
    init { require(secretFormat.matches(token)) }
}

@Serializable
internal class ComputerList(
    val devices: List<PairedComputer> = emptyList(),
    val selected: String? = null,
) {
    val active get() = devices.firstOrNull { it.address.certificate == selected }
}

internal class PairedComputers private constructor(private val preferences: DataStore<Preferences>, field: String) {
    @Inject constructor(preferences: DataStore<Preferences>) : this(preferences, "desktop_devices_v1")
    fun televisions() = PairedComputers(preferences, "tv_devices_v1")
    private val key = stringPreferencesKey(field)

    private fun decode(data: Preferences): ComputerList =
        data.readSafely(key)?.let { Json.decodeFromString<ComputerList>(it) } ?: ComputerList()

    suspend fun load() = decode(preferences.data.first())

    suspend fun update(change: (ComputerList) -> ComputerList): ComputerList {
        return decode(preferences.edit { data ->
            val result = change(decode(data))
            if (result.devices.isEmpty()) data.remove(key) else data[key] = Json.encodeToString(result)
        })
    }

    suspend fun remember(peer: PairedComputer) = update { list ->
        val others = list.devices.filterNot { it.address.certificate == peer.address.certificate }
        ComputerList(others + peer, peer.address.certificate)
    }

    suspend fun select(peer: PairedComputer?) = update { ComputerList(it.devices, peer?.address?.certificate) }

    suspend fun forget(peer: PairedComputer) = update { list ->
        val pin = peer.address.certificate
        ComputerList(list.devices.filterNot { it.address.certificate == pin }, list.selected?.takeUnless { it == pin })
    }
}
