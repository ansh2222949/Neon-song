package com.neonsong.app.data.music

import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.Assert.assertThrows
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NewPipeAndKtorTransportTest {

    @Test
    fun newPipeInitializer_isIdempotentAndThreadSafeUnderConcurrentContention() {
        val initialized = AtomicBoolean(false)
        val initCalls = AtomicInteger(0)
        val winners = AtomicInteger(0)
        val threadCount = 16
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val executor = Executors.newFixedThreadPool(threadCount)

        try {
            repeat(threadCount) {
                executor.execute {
                    try {
                        startGate.await()
                        val won = NewPipeInitializer.ensureInitializedWith(
                            isInitialized = { initialized.get() },
                            init = {
                                initCalls.incrementAndGet()
                                Thread.sleep(10L)
                                initialized.set(true)
                            },
                        )
                        if (won) winners.incrementAndGet()
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertThat(doneGate.await(5, TimeUnit.SECONDS)).isTrue()

            assertThat(initCalls.get()).isEqualTo(1)
            assertThat(winners.get()).isEqualTo(1)
            assertThat(
                NewPipeInitializer.ensureInitializedWith(
                    isInitialized = { initialized.get() },
                    init = { error("must not reinitialize") },
                ),
            ).isFalse()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun newPipeInitializer_ensureInitializedPreservesFirstDownloaderAndSkipsSecondFactory() {
        val first = mockk<Downloader>(relaxed = true)
        var secondFactoryCalled = false

        NewPipeInitializer.ensureInitialized(downloaderFactory = { first })
        val installed = NewPipe.getDownloader()
        val secondResult = NewPipeInitializer.ensureInitialized(
            downloaderFactory = {
                secondFactoryCalled = true
                mockk(relaxed = true)
            },
        )

        assertThat(installed).isNotNull()
        assertThat(secondResult).isFalse()
        assertThat(secondFactoryCalled).isFalse()
    }

    @Test
    fun ktorTransport_createsDistinctIndependentHttpClients() {
        val musicTransport = InnerTubeXKtorTransport.createHttpClient()
        val watchTransport = InnerTubeXKtorTransport.createHttpClient()

        assertThat(musicTransport).isNotNull()
        assertThat(watchTransport).isNotNull()
        assertThat(musicTransport).isNotSameInstanceAs(watchTransport)
        assertThat(musicTransport.javaClass.name).contains("HttpClient")
    }

    @Test
    fun ktorTransport_resolvesFallbackCandidateAndErrorsWhenUnavailable() {
        val client = InnerTubeXKtorTransport.createHttpClient(
            listOf("com.neonsong.nonexistent.MissingFactory", "io.ktor.client.HttpClientJvmKt"),
        )
        assertThat(client.javaClass.name).contains("HttpClient")

        assertThrows(IllegalStateException::class.java) {
            InnerTubeXKtorTransport.createHttpClient(listOf("com.neonsong.nonexistent.MissingFactory"))
        }
    }
}
