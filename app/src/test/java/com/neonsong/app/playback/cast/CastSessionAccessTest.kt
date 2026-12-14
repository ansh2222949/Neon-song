package com.neonsong.app.playback.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastSessionAccessTest {
    private val host = "192.168.1.2:8787"
    private val access = CastSessionAccess()

    private fun route(path: String, origin: String? = null) = access.authorize(path, host, origin, host)

    @Test
    fun onlyCurrentPairingCanControlOrSubscribe() {
        assertThat(route("/tv")).isEqualTo("/tv")
        val key = access.enableTv()
        for (path in listOf("/api/control", "/events", "/api/state", "/api/lyrics")) {
            val paired = "/paired/$key$path"
            assertThat(route(path)).isNull()
            assertThat(route("/paired/wrong$path")).isNull()
            assertThat(route(paired)).isEqualTo(path)
            assertThat(route(paired, "http://$host")).isEqualTo(path)
            assertThat(route(paired, "https://other.invalid")).isNull()
            assertThat(route(paired, CastSessionAccess.RECEIVER_ORIGIN)).isNull()
            assertThat(access.authorize(paired, "other.invalid", null, host)).isNull()
            assertThat(access.authorize(paired, null, null, host)).isNull()
            assertThat(route(access.mediaPath(path))).isNull()
        }
        val path = "/paired/$key/api/control"
        access.disableTv()
        assertThat(route(path)).isNull()
        assertThat(access.enableTv()).isNotEqualTo(key)
        assertThat(route(path)).isNull()
    }

    @Test
    fun displayAndReceiverRevokeTheirMediaIndependently() {
        access.enableTv()
        val receiver = access.mediaPath("/stream/current")
        val display = requireNotNull(access.tvMediaPath(receiver))
        assertThat(display).isNotEqualTo(receiver)
        assertThat(route(display)).isEqualTo("/stream/current")
        assertThat(route(display, CastSessionAccess.RECEIVER_ORIGIN)).isNull()
        access.disableTv()
        assertThat(route(display)).isNull()
        assertThat(route(receiver)).isEqualTo("/stream/current")
        access.enableTv()
        assertThat(route(display)).isNull()
        val newDisplay = requireNotNull(access.tvMediaPath(receiver))
        access.rotateReceiver()
        assertThat(route(receiver)).isNull()
        assertThat(route(newDisplay)).isEqualTo("/stream/current")
        assertThat(access.tvMediaPath(receiver)).isNull()
    }

    @Test
    fun eventDataCannotIntroduceAnotherEvent() {
        val frame = castSseFrame("state", "one\r\n\r\nevent: lyrics\rmore").decodeToString()
        assertThat(frame).isEqualTo("event: state\ndata: one\ndata: \ndata: event: lyrics\ndata: more\n\n")
        assertThat(runCatching { castSseFrame("state\nid", "{}") }.isFailure).isTrue()
    }

    @Test
    fun receiverCanOnlyReadMediaForThisServer() {
        val other = CastSessionAccess()
        for (path in listOf("/stream/current", "/artwork/image.jpg", "/lyrics/track.vtt")) {
            val link = access.mediaPath(path)
            assertThat(route(link, CastSessionAccess.RECEIVER_ORIGIN)).isEqualTo(path)
            assertThat(route(link, "null")).isNull()
            assertThat(route(link, "https://www.gstatic.com.invalid")).isNull()
            assertThat(route(other.mediaPath(path))).isNull()
            assertThat(route(path)).isNull()
            assertThat(route("/paired/${access.enableTv()}$path")).isNull()
        }
    }
}
