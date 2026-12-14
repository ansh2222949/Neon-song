package com.neonsong.app.di

import android.content.Context
import com.neonsong.app.BuildConfig
import com.neonsong.app.data.network.DebugApiTelemetry
import com.neonsong.app.data.network.LastFmApiService
import com.neonsong.app.data.network.LastFmRateGuard
import com.neonsong.app.data.network.RateLimitedLastFmApiService
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import com.neonsong.app.data.addon.AddonClient
import javax.inject.Named
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import android.util.Log
import android.os.SystemClock
import retrofit2.Retrofit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    // Metadata/JSON responses are small; a large HTTP cache only duplicates
    // data already held by Room and the dedicated artwork/media caches.
    private const val HTTP_CACHE_SIZE = 8L * 1024 * 1024
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36 Neon Song/1.0"

    private val stripCrossOriginCredentials = Interceptor { chain ->
        val initial = chain.call().request().url
        val current = chain.request()
        val sameOrigin = initial.scheme == current.url.scheme && initial.host == current.url.host &&
            initial.port == current.url.port
        val request = if (sameOrigin) current else current.newBuilder().apply {
            for (header in listOf("Authorization", "Cookie", "X-Tidal-Token", "X-Lyrics-Token",
                "X-LW-Sign", "X-LW-TS", "X-Goog-AuthUser", "X-Goog-PageId", "X-Goog-Visitor-Id")) {
                removeHeader(header)
            }
        }.build()
        chain.proceed(request)
    }

    @Provides
    @Singleton
    @Named("addonProbe")
    fun provideAddonProbeClient(shared: OkHttpClient): OkHttpClient =
        AddonClient.probeTransport(
            OkHttpClient.Builder()
                .connectionPool(shared.connectionPool)
                .dispatcher(shared.dispatcher)
                .addNetworkInterceptor(stripCrossOriginCredentials)
        )

    @Provides
    @Singleton
    fun provideOkHttpClient(
        @ApplicationContext context: Context,
        rateGuard: LastFmRateGuard,
    ): OkHttpClient {
        // Parallelism tuned for mobile multi-host streaming: allows concurrent
        // metadata and stream queries without stalling audio playback chunks.
        val dispatcher = Dispatcher().apply {
            maxRequests = 48
            maxRequestsPerHost = 12
        }

        val cacheDir = File(context.cacheDir, "lfm_http_cache")
        val cache = Cache(cacheDir, HTTP_CACHE_SIZE)

        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .cache(cache)
            .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(DebugApiTelemetry.interceptor())
                }
            }
            .addInterceptor(TrafficPriorityInterceptor())
            .addInterceptor { chain ->
                val original = chain.request()
                val isLastFm = original.url.host.endsWith("audioscrobbler.com", ignoreCase = true)
                val request = if (original.header("User-Agent") != null) {
                    original
                } else {
                    original.newBuilder()
                        .header("User-Agent", BROWSER_USER_AGENT)
                        .header("Accept", "application/json, text/plain, */*")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .build()
                }

                if (!isLastFm) {
                    chain.proceed(request)
                } else {
                    val response = chain.proceed(request)
                    if (response.code == 429 || response.code == 503) {
                        // Mark cooldown in shared rate guard without blocking OkHttp's dispatcher threadpool.
                        // Callers needing reliable retries (e.g. ScrobbleRepository or callers using
                        // LastFmRateGuard.executeWithRetry) suspend non-blockingly at the coroutine layer.
                        rateGuard.onRequestLimited()
                    } else if (response.isSuccessful) {
                        rateGuard.onRequestSucceeded()
                    }
                    response
                }
            }
            .followSslRedirects(false)
            .addNetworkInterceptor(stripCrossOriginCredentials)
            .build()
    }

    /**
     * One line per call so background metadata is visible next to playback.
     * Priority is inferred from the host. Playback requests are not delayed.
     */
    private class TrafficPriorityInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val started = SystemClock.elapsedRealtime()
            try {
                val response = chain.proceed(request)
                log(request, SystemClock.elapsedRealtime() - started, response.code)
                return response
            } catch (error: Exception) {
                log(request, SystemClock.elapsedRealtime() - started, 0)
                throw error
            }
        }

        private fun log(request: Request, elapsedMs: Long, status: Int) {
            val host = request.url.host
            val priority = when {
                host.contains("googlevideo") || host.contains("youtubei") || host.contains("youtube.com") -> "playback"
                host.contains("ytimg") || host.contains("googleusercontent") -> "artwork"
                host.contains("apple") || host.contains("itunes") || host.contains("mzstatic") -> "apple"
                host.contains("tidal") -> "tidal"
                host.contains("lrclib") || host.contains("lyrics") || host.contains("kugou") ||
                    host.contains("boidu") || host.contains("simpmusic") || host.contains("musixmatch") ||
                    host.contains("lrc.red") -> "lyrics"
                else -> "other"
            }
            if (!BuildConfig.DEBUG) return
            Log.i(
                TAG,
                "priority=$priority elapsedMs=$elapsedMs status=$status",
            )
        }

        private companion object {
            const val TAG = "NeonSongTraffic"
        }
    }

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(LastFmApiService.BASE_URL)
            .client(client)
            .build()

    @Provides
    @Singleton
    fun provideLastFmApiService(
        retrofit: Retrofit,
        rateGuard: LastFmRateGuard,
    ): LastFmApiService =
        RateLimitedLastFmApiService(
            delegate = retrofit.create(LastFmApiService::class.java),
            rateGuard = rateGuard,
        )
}

/** Runs shared work in its owner's scope. Only the current request may publish a result. */
internal class SingleFlight<K, V>(private val scope: CoroutineScope) {
    private class Flight<V>(val refreshKey: Any?, val result: Deferred<V>)
    private val active = mutableMapOf<K, Flight<V>>()

    suspend fun run(
        key: K,
        refreshKey: Any? = null,
        lookup: () -> V? = { null },
        publish: (V) -> Unit = {},
        load: suspend () -> V,
    ): V {
        val work = synchronized(active) {
            val current = active[key]
            if (current != null && (refreshKey == null || current.refreshKey == refreshKey)) {
                return@synchronized current.result
            }
            lookup()?.let { return it }
            lateinit var flight: Flight<V>
            val result = scope.async(start = CoroutineStart.LAZY) {
                val value = load()
                synchronized(active) {
                    if (active[key] === flight) publish(value)
                }
                value
            }
            flight = Flight(refreshKey, result)
            active[key] = flight
            result.invokeOnCompletion { synchronized(active) { active.remove(key, flight) } }
            result
        }
        work.start()
        return work.await()
    }
}
