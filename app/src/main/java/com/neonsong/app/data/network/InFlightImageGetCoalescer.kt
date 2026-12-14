package com.neonsong.app.data.network

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Coalesces concurrent identical HTTP GET image requests (e.g., artwork decoded
 * simultaneously at 96px for palette extraction, 512px for notifications, and
 * full-res for the player) so each URL triggers at most one network download
 * while every caller receives an independent buffered response.
 */
class InFlightImageGetCoalescer(
    private val maxCoalescedBytes: Long = DEFAULT_MAX_COALESCED_BYTES,
) : Interceptor {

    private sealed interface CoalescedOutcome {
        data class Buffered(
            val code: Int,
            val message: String,
            val protocol: Protocol,
            val headers: okhttp3.Headers,
            val mediaType: MediaType?,
            val bytes: ByteArray,
        ) : CoalescedOutcome

        data class Failed(val error: IOException) : CoalescedOutcome
    }

    private val inFlight = ConcurrentHashMap<String, CompletableFuture<CoalescedOutcome>>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!isCoalesceEligible(request)) {
            return chain.proceed(request)
        }
        val key = request.url.toString()
        while (true) {
            val existing = inFlight[key]
            if (existing != null) {
                val outcome = awaitOutcome(existing, chain)
                return when (outcome) {
                    is CoalescedOutcome.Buffered -> Response.Builder()
                        .request(request)
                        .protocol(outcome.protocol)
                        .code(outcome.code)
                        .message(outcome.message)
                        .headers(outcome.headers)
                        .body(outcome.bytes.toResponseBody(outcome.mediaType))
                        .build()
                    is CoalescedOutcome.Failed -> throw outcome.error
                }
            }

            val created = CompletableFuture<CoalescedOutcome>()
            if (inFlight.putIfAbsent(key, created) != null) continue

            try {
                val response = chain.proceed(request)
                val body = response.body
                val contentLength = body?.contentLength() ?: -1L
                if (!response.isSuccessful || body == null || contentLength > maxCoalescedBytes) {
                    // Unsuccessful or oversized: pass raw response to leader and let
                    // any followers retry independently rather than caching partial streams.
                    created.complete(
                        CoalescedOutcome.Failed(
                            IOException("Leader response bypassed coalescing (code=${response.code})"),
                        ),
                    )
                    return response
                }
                val bytes = body.bytes()
                val mediaType = body.contentType()
                val headers = response.headers.newBuilder().removeAll("Content-Encoding").build()
                val buffered = CoalescedOutcome.Buffered(
                    code = response.code,
                    message = response.message,
                    protocol = response.protocol,
                    headers = headers,
                    mediaType = mediaType,
                    bytes = bytes,
                )
                response.close()
                created.complete(buffered)
                return Response.Builder()
                    .request(request)
                    .protocol(buffered.protocol)
                    .code(buffered.code)
                    .message(buffered.message)
                    .headers(buffered.headers)
                    .body(bytes.toResponseBody(mediaType))
                    .build()
            } catch (e: IOException) {
                created.complete(CoalescedOutcome.Failed(e))
                throw e
            } catch (t: Throwable) {
                created.complete(CoalescedOutcome.Failed(IOException(t.message ?: "Image request failed", t)))
                throw t
            } finally {
                inFlight.remove(key, created)
            }
        }
    }

    private fun awaitOutcome(
        future: CompletableFuture<CoalescedOutcome>,
        chain: Interceptor.Chain,
    ): CoalescedOutcome {
        while (true) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            try {
                return future.get(WAIT_POLL_MS, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                continue
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted waiting for coalesced image", interrupted)
            } catch (t: Throwable) {
                throw IOException("Coalesced image failed", t)
            }
        }
    }

    private fun isCoalesceEligible(request: okhttp3.Request): Boolean {
        if (!request.method.equals("GET", ignoreCase = true)) return false
        if (request.header("Range") != null) return false
        if (request.header("If-None-Match") != null || request.header("If-Modified-Since") != null) return false
        if (request.cacheControl.noStore) return false
        return true
    }

    companion object {
        const val DEFAULT_MAX_COALESCED_BYTES = 8L * 1024L * 1024L
        private const val WAIT_POLL_MS = 100L
    }
}
