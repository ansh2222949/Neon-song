package com.neonsong.app.data.watch

import android.content.Context
import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WatchResumeStoreTest {

    @Test
    fun orderedResumeStore_persistsOffMainInOrderWithoutOlderOverwrite() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-resume-io") }
        val scope = CoroutineScope(SupervisorJob() + ioExecutor.asCoroutineDispatcher())
        val callerThread = Thread.currentThread()
        val persistThreads = Collections.synchronizedList(mutableListOf<Thread>())
        val persistedSnapshots = Collections.synchronizedList(mutableListOf<Map<String, Long>>())
        val firstPersistEntered = CountDownLatch(1)
        val releaseFirstPersist = CountDownLatch(1)
        val secondPersistDone = CountDownLatch(1)

        try {
            val store = OrderedWatchResumeStore(
                initial = emptyMap(),
                ioScope = scope,
            ) { snapshot ->
                persistThreads += Thread.currentThread()
                persistedSnapshots += snapshot
                if (persistedSnapshots.size == 1) {
                    firstPersistEntered.countDown()
                    assertThat(releaseFirstPersist.await(2, TimeUnit.SECONDS)).isTrue()
                } else {
                    secondPersistDone.countDown()
                }
            }

            store.save("v1", 15_000L)
            assertThat(firstPersistEntered.await(2, TimeUnit.SECONDS)).isTrue()

            // Rapidly queue newer progress while the older persist is blocked in flight.
            store.save("v1", 25_000L)
            store.save("v1", 40_000L)

            // Immediate reopen on caller thread sees newest seek before IO completes.
            assertThat(store.get("v1")).isEqualTo(40_000L)

            releaseFirstPersist.countDown()
            assertThat(secondPersistDone.await(2, TimeUnit.SECONDS)).isTrue()

            assertThat(persistThreads).isNotEmpty()
            persistThreads.forEach { assertThat(it).isNotSameInstanceAs(callerThread) }
            assertThat(persistedSnapshots.first()["v1"]).isEqualTo(15_000L)
            assertThat(persistedSnapshots.last()["v1"]).isEqualTo(40_000L)
            assertThat(store.positions.value["v1"]).isEqualTo(40_000L)
        } finally {
            scope.cancel()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun orderedResumeStore_capsAt200EntriesPreservingLruOrder() {
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-resume-cap") }
        val scope = CoroutineScope(SupervisorJob() + ioExecutor.asCoroutineDispatcher())
        val lastPersisted = AtomicReference<Map<String, Long>>(emptyMap())
        val allDone = CountDownLatch(1)

        try {
            val store = OrderedWatchResumeStore(
                initial = emptyMap(),
                ioScope = scope,
            ) { snapshot ->
                lastPersisted.set(snapshot)
                if (snapshot.containsKey("sentinel")) {
                    allDone.countDown()
                }
            }

            for (i in 0 until 205) {
                store.save("v$i", 10_000L + i)
            }
            // Refresh v5 so it moves to most-recent before triggering another eviction.
            store.save("v5", 99_000L)
            store.save("sentinel", 12_000L)

            assertThat(allDone.await(3, TimeUnit.SECONDS)).isTrue()
            val finalMap = lastPersisted.get()
            assertThat(finalMap).hasSize(200)
            assertThat(finalMap).containsEntry("v5", 99_000L)
            assertThat(finalMap).containsEntry("sentinel", 12_000L)
            assertThat(finalMap).doesNotContainKey("v0")
            assertThat(finalMap).doesNotContainKey("v4")
            assertThat(finalMap).doesNotContainKey("v6")
        } finally {
            scope.cancel()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun watchLibraryLocalStore_saveResumePosition_offloadsCopyJsonAndCommitToIo() {
        val callerThread = Thread.currentThread()
        val commitThreads = Collections.synchronizedList(mutableListOf<Thread>())
        val encodedJsonHistory = Collections.synchronizedList(mutableListOf<String>())
        val committed = CountDownLatch(1)
        val cleared = CountDownLatch(1)
        val rawStorage = mutableMapOf<String, String?>()

        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<String?>()
            if (key == "resume_positions" && value != null) {
                encodedJsonHistory += value
                rawStorage[key] = value
            }
            editor
        }
        every { editor.commit() } answers {
            commitThreads += Thread.currentThread()
            val latest = rawStorage["resume_positions"].orEmpty()
            if (latest.contains("\"v199\"")) committed.countDown()
            if (committed.count == 0L && !latest.contains("\"v199\"")) cleared.countDown()
            true
        }

        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } answers { rawStorage[firstArg()] }
        every { prefs.edit() } returns editor

        val context = mockk<Context>()
        every { context.getSharedPreferences("neonsong_watch_library", Context.MODE_PRIVATE) } returns prefs

        val store = WatchLibraryLocalStore(context)
        for (i in 0 until 200) {
            store.saveResumePosition("v$i", 15_000L + i, 120_000L)
        }
        // Main thread immediately observes latest position before/without blocking on IO.
        assertThat(store.getResumePositionMs("v199")).isEqualTo(15_199L)
        assertThat(committed.await(3, TimeUnit.SECONDS)).isTrue()

        commitThreads.forEach { assertThat(it).isNotSameInstanceAs(callerThread) }
        val decoded = Json.decodeFromString<Map<String, Long>>(encodedJsonHistory.last())
        assertThat(decoded).hasSize(200)
        assertThat(decoded["v199"]).isEqualTo(15_199L)

        // Near-end (>= 92%) clears resume entry off-main.
        store.saveResumePosition("v199", 112_000L, 120_000L)
        assertThat(store.getResumePositionMs("v199")).isEqualTo(0L)
        assertThat(cleared.await(3, TimeUnit.SECONDS)).isTrue()
        val decodedAfterClear = Json.decodeFromString<Map<String, Long>>(encodedJsonHistory.last())
        assertThat(decodedAfterClear).doesNotContainKey("v199")
    }
}
