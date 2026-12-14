package com.neonsong.app.data.watch

import android.app.Application
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class WatchRangeTest {
    private val data = ByteArray(13) { (it * 7).toByte() }
    private data class Reply(val code: Int, val bytes: ByteArray, val range: String? = null)
    private fun source(chunkProgressiveMedia: Boolean = true, reply: (String?) -> Reply): WatchOkHttpDataSource {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val result = reply(chain.request().header("Range"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(result.code).message("test").body(result.bytes.toResponseBody())
                .apply { result.range?.let { header("Content-Range", it) } }.build()
        }.build()
        return WatchOkHttpDataSource(client, emptyMap(), chunkProgressiveMedia)
    }

    private fun bytes(source: WatchOkHttpDataSource, start: Long = 0, length: Long = C.LENGTH_UNSET.toLong()): ByteArray {
        try {
            source.open(DataSpec.Builder().setUri("https://media.googlevideo.com/audio")
                .setPosition(start).setLength(length).build())
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(3)
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) return result.toByteArray()
                result.write(buffer, 0, n)
            }
        } finally {
            source.close()
        }
    }

    @Test fun ignoredRangeAfterACachedPrefixStartsAtTheRequestedByteWithOneGetPerOpen() {
        var calls = 0
        val src = source { calls++; Reply(200, data) }
        assertArrayEquals(data, bytes(src))
        assertArrayEquals(data.copyOfRange(5, 8), bytes(src, 5, 3))
        assertArrayEquals(data.copyOfRange(5, 13), bytes(src, 5))
        assertArrayEquals(byteArrayOf(), bytes(src, 13))
        assertThrows(IOException::class.java) { bytes(src, 14) }
        assertEquals(5, calls)
    }

    @Test fun ignoredLargeSeekOrHlsByteRangeFailsWithoutRedownloadingThePrefix() {
        val large = ByteArray(WatchStreamCache.INITIAL_GOOGLEVIDEO_BYTES.toInt() + 2)
        var calls = 0
        assertThrows(IOException::class.java) {
            bytes(source { calls++; Reply(200, large) }, large.size - 1L)
        }
        assertThrows(IOException::class.java) {
            bytes(source(chunkProgressiveMedia = false) { calls++; Reply(200, data) }, 2, 3)
        }
        assertEquals(2, calls)
    }

    @Test fun boundedPartialStartsAtRequestedOffset() {
        assertArrayEquals(data.copyOfRange(3, 8), bytes(source {
            assertEquals("bytes=3-7", it)
            Reply(206, data.copyOfRange(3, 8), "bytes 3-7/13")
        }, 3, 5))
    }

    @Test fun finalBoundedRangeMayEndAtResourceEof() {
        val requests = mutableListOf<String?>()
        val src = source {
            requests += it
            Reply(206, data.copyOfRange(9, 13), "bytes 9-12/13")
        }
        assertArrayEquals(data.copyOfRange(9, 13), bytes(src, 9, 32))
        assertEquals(listOf("bytes=9-40"), requests)
        assertArrayEquals(data, bytes(source { Reply(200, data) }, length = 32))
    }

    @Test fun prematureEndOfFinalRangeStillFails() {
        assertThrows(EOFException::class.java) {
            bytes(source { Reply(206, data.copyOfRange(9, 11), "bytes 9-12/13") }, 9, 32)
        }
    }

    @Test fun hlsResourcesUseOneGetAndPreserveExplicitPlaylistByteRanges() {
        val requests = mutableListOf<String?>()
        val src = source(chunkProgressiveMedia = false) {
            requests += it
            if (it == null) Reply(200, data)
            else Reply(206, data.copyOfRange(3, 8), "bytes 3-7/13")
        }
        assertArrayEquals(data, bytes(src))
        assertArrayEquals(data.copyOfRange(3, 8), bytes(src, 3, 5))
        assertEquals(listOf(null, "bytes=3-7"), requests)
    }

    @Test fun successiveResponsesJoinByteForByteAcrossChunkBoundaries() {
        val positions = mutableListOf<Int>()
        val src = source { header ->
            val start = header!!.substringAfter("=").substringBefore("-").toInt()
            positions.add(start)
            val end = minOf(start + 4, data.size)
            Reply(206, data.copyOfRange(start, end), "bytes $start-${end - 1}/13")
        }
        assertArrayEquals(data.copyOfRange(2, 13), bytes(src, 2))
        assertEquals(listOf(2, 6, 10), positions)
    }

    @Test fun wrongOffsetAndIgnoredContinuationAreRejected() {
        assertThrows(IOException::class.java) { bytes(source { Reply(206, data, "bytes 0-12/13") }, 3) }
        var first = true
        assertThrows(IOException::class.java) {
            bytes(source {
                if (first) {
                    first = false
                    Reply(206, data.copyOf(3), "bytes 0-2/13")
                } else Reply(200, data)
            })
        }
    }

    @Test fun truncatedChunkFailsBeforeOpeningAnotherRange() {
        var calls = 0
        assertThrows(EOFException::class.java) {
            bytes(source { calls++; Reply(206, data.copyOf(2), "bytes 0-4/13") })
        }
        assertEquals(1, calls)
    }

    @Test fun range416AtEndIsEofAndBeyondEndIsAnError() {
        val src = source { Reply(416, byteArrayOf(), "bytes */13") }
        assertArrayEquals(byteArrayOf(), bytes(src, 13))
        assertThrows(IOException::class.java) { bytes(src, 14) }
    }

    @Test fun forbiddenAndRateLimitedResponsesRetainTheirRecoveryStatus() {
        for (status in listOf(403, 429)) {
            val failure = assertThrows(androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException::class.java) {
                bytes(source { Reply(status, byteArrayOf()) }, 7)
            }
            assertEquals(status, failure.responseCode)
        }
    }
}
