package com.neonsong.app.data.desktop

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.neonsong.app.data.local.CredentialCipher
import com.neonsong.app.data.local.ProtectedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.IOException
import java.util.UUID
import javax.crypto.KeyGenerator

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DesktopProtocolTest {
    private val id = UUID.randomUUID().toString()
    private val song = RemoteTrack("Rain", "Ari")
    private val sample = RemotePlayer(id, 7, 0, song, listOf(song), 3000, 180000, .6, true, false, true)
    private val pin = "P".repeat(43)
    private val ticket = "Q".repeat(43)

    @Test
    fun onlyAcceptsAnExplicitLocalInviteAndEncryptsSavedCredentials() {
        fun code(host: String) = "LW1|$host:47457|$pin|$ticket"
        for (bad in listOf("127.0.0.1", "8.8.8.8", "192.168.01.2", "172.32.1.2", "10.example.com", "10.0.0.999")) {
            assertThat(PairingOffer.read(code(bad))).isNull()
        }
        val offer = requireNotNull(PairingOffer.read(code("172.16.24.5")))
        assertThat(PairingOffer.read(code("10.2.3.4").dropLast(1))).isNull()
        assertThat(PairingOffer.read(code("10.2.3.4") + "|extra")).isNull()
        val peer = PairedComputer(offer.address, ticket)
        assertThat(peer.toString()).doesNotContain(ticket)
        assertThat(offer.toString()).doesNotContain(ticket)
        val secret = KeyGenerator.getInstance("AES").generateKey()
        val cipher = CredentialCipher { secret }
        val key = stringPreferencesKey("desktop_devices_v1")
        val raw = preferencesOf(key to desktopJson.encodeToString(ComputerList(listOf(peer), pin)))
        val encrypted = cipher.encrypt(raw)
        assertThat(encrypted[key]).isNull()
        assertThat(encrypted.asMap().values.toString()).doesNotContain(ticket)
        assertThat(cipher.decrypt(encrypted)).isEqualTo(raw)
    }

    @Test
    fun disconnectSurvivesReloadAndForgettingRemovesTheGrant() = runTest {
        val prefs = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(data.value).also { data.value = it }
        }
        val key = KeyGenerator.getInstance("AES").generateKey()
        fun open() = PairedComputers(ProtectedPreferences(prefs, CredentialCipher { key }))
        val first = PairedComputer(DesktopAddress("10.0.0.1", 47457, pin), ticket)
        val other = PairedComputer(DesktopAddress("10.0.0.2", 47457, "c".repeat(43)), "d".repeat(43))
        open().remember(first)
        open().remember(other)
        open().remember(first)
        assertThat(open().load().devices).hasSize(2)
        assertThat(open().load().active?.address?.ip).isEqualTo(first.address.ip)
        open().select(null)
        assertThat(open().load().active).isNull()
        open().select(other)
        open().forget(first)
        assertThat(open().load().devices.single().address.ip).isEqualTo(other.address.ip)
        open().forget(other)
        assertThat(open().load().active).isNull()
        assertThat(prefs.data.value.asMap()).isEmpty()
    }

    @Test
    fun sendsVersionedSelectionSeekVolumeAndSearchIds() = runTest {
        val sent = mutableListOf<String>()
        val api = DesktopSession { route, body, query, _ ->
            when (route) {
                "state" -> {
                    assertThat(query).containsExactly("session", id, "queueVersion", "7")
                    desktopJson.encodeToString(sample.copy(queue = null, positionMs = 9000))
                }
                "search" -> {
                    assertThat(query["q"]).isEqualTo("rain")
                    desktopJson.encodeToString(listOf(song.copy(id = id)))
                }
                else -> { sent.add(requireNotNull(body)); "" }
            }
        }
        val updated = api.player(sample)
        assertThat(updated.queue).isEqualTo(sample.queue)
        assertThat(updated.positionMs).isEqualTo(9000L)
        api.select(updated, 0)
        api.seek(40000)
        api.volume(.25)
        api.enqueue(api.search(" rain ").single())
        Transport.entries.forEach { api.transport(it) }
        val bodies = sent.map { desktopJson.parseToJsonElement(it).jsonObject }
        assertThat(bodies.map { it.getValue("action").jsonPrimitive.content })
            .containsExactly("select", "seek", "volume", "add", "play", "pause", "next", "previous").inOrder()
        assertThat(bodies[0].getValue("session").jsonPrimitive.content).isEqualTo(id)
        assertThat(bodies[0].getValue("queueVersion").toString()).isEqualTo("7")
        assertThat(bodies[1].getValue("positionMs").toString()).isEqualTo("40000")
        assertThat(bodies[3].getValue("id").jsonPrimitive.content).isEqualTo(id)
        assertThat(runCatching { api.select(updated, 9) }.isFailure).isTrue()
        assertThat(runCatching { api.volume(Double.NaN) }.isFailure).isTrue()
        assertThat(sent).hasSize(8)
    }

    @Test
    fun reconnectsAfterNetworkLossButStopsOnRevocationOrDisconnect() = runTest {
        var opens = 0
        var closed = 0
        var calls = 0
        val restarted = CompletableDeferred<Unit>()
        val states = mutableListOf<LinkState>()
        val peer = DesktopSession { _, _, query, _ ->
            if (++calls == 5) restarted.complete(Unit)
            when (calls) {
                2 -> throw IOException()
                4 -> throw DesktopStatus(401)
                else -> {
                    assertThat(query).isEmpty()
                    desktopJson.encodeToString(sample)
                }
            }
        }
        monitorDesktop({ opens++; peer }, { closed++ }) { status, _, _ -> states.add(status) }
        assertThat(states).containsExactly(LinkState.Online, LinkState.Retrying, LinkState.Online, LinkState.Revoked).inOrder()
        assertThat(opens).isEqualTo(2)
        assertThat(closed).isEqualTo(2)
        val job = launch { monitorDesktop({ peer }, { closed++ }) { _, _, _ -> } }
        restarted.await()
        job.cancelAndJoin()
        advanceTimeBy(60_000)
        assertThat(calls).isEqualTo(5)
        assertThat(closed).isEqualTo(3)
    }

    @Test
    fun validatesPageBoundariesCursorLoopsAndChunkedPlaylists() = runTest {
        val input = LibrarySong("abcdefghijk", "Rain", "Ari", "", 180)
        val list = LibraryList(id, "Road", List(501) { input })
        val local = LibraryPage(listOf(list))
        val exports = mutableListOf<String?>()
        val api = DesktopSession { _, body, query, _ ->
            exports.add(query["export"])
            if (body != null) {
                val chunk = desktopJson.decodeFromString<LibraryPage>(body)
                assertThat(chunk.playlists.single().tracks.size).isAtMost(500)
            }
            desktopJson.encodeToString(LibraryPage(nextCursor = "duplicate"))
        }
        assertThat(runCatching { api.mergeLibrary(local) }.isFailure).isTrue()
        assertThat(exports).containsExactly("false", "true", null).inOrder()
        val invalid = desktopJson.encodeToString(LibraryPage(likes = listOf(input))).replace(input.videoId, "bad")
        val broken = DesktopSession { _, _, _, _ -> invalid }
        assertThat(runCatching { broken.mergeLibrary(local) }.isFailure).isTrue()
    }
}
