package com.neonsong.app.playback.autodj

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.os.Process
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.neonsong.app.data.lyrics.LyricsRepository
import com.neonsong.app.playback.PlayableTrack
import com.neonsong.app.playback.mediaIdKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Inputs needed to read a track's intro/outro slices over ExoPlayer's cached
 * Media3 [DataSource.Factory], ensuring YouTube headers and byte-cache reuse.
 */
@OptIn(UnstableApi::class)
class AcousticAnalysisInput(
    val dataSourceFactory: DataSource.Factory,
    val dataSpec: DataSpec,
)

/**
 * Extracts and persists intro/outro [SongAcousticSignature] metadata once per
 * stream key off the main and audio render threads.
 */
@OptIn(UnstableApi::class)
@Singleton
class SongAcousticRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val lyricsRepository: dagger.Lazy<LyricsRepository>,
) {
    private val directory = File(context.filesDir, "autodj_analysis")
    private val memory = LruCache<String, SongAcousticSignature>(64)
    private val keyByMediaId = LruCache<String, String>(128)
    private val inFlight = ConcurrentHashMap<String, Job>()
    private val retryAfter = LruCache<String, Long>(64)
    private data class Sample(val startMs: Long, val window: AudioWindowAnalysis?)
    private val samples = LruCache<String, Sample>(2)
    private data class EntryProbe(val start: Long, val retried: Boolean = false)
    private val entryStarts = LruCache<String, EntryProbe>(2)
    private val json = Json { ignoreUnknownKeys = true }

    private val scope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { runnable ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            }, "AutoDJAnalysis")
        }.asCoroutineDispatcher(),
    )

    // Called by the playback ticker. Disk reads and JSON decoding belong to the worker.
    fun signature(key: String): SongAcousticSignature? = memory.get(key)

    fun signatureForTrack(track: PlayableTrack): SongAcousticSignature? {
        val mapped = keyByMediaId.get(track.mediaIdKey())
        if (mapped != null) signature(mapped)?.let { return it }
        return signature(track.mediaIdKey())
    }

    fun retainAnalysis(outgoingKey: String?, incomingKey: String?) {
        inFlight.forEach { (key, job) ->
            if (key != outgoingKey && key != incomingKey) job.cancel()
        }
    }

    /** A short look-ahead per deck, sharing the regular analysis worker and its two-job cap.
     * Never write seek positions, random choices or intermediate PCM to disk. */
    @Synchronized
    internal fun randomWindow(
        key: String,
        signature: SongAcousticSignature,
        positionMs: Long?,
        inputProvider: () -> AcousticAnalysisInput?,
    ): AudioWindowAnalysis? {
        val start = if (positionMs != null) {
            val through = positionMs + 11_000L
            signature.intro?.takeIf { through <= it.endMs && RandomBeatSearch.reliableGrid(it) != null }?.let { return it }
            signature.outro?.takeIf { positionMs + RandomBeatSearch.PREPARE_MS >= it.startMs &&
                RandomBeatSearch.reliableGrid(it) != null }?.let { return it }
            positionMs / RandomBeatSearch.STEP_MS * RandomBeatSearch.STEP_MS
        } else {
            val latest = signature.durationMs - RandomBeatSearch.WINDOW_MS
            if (latest <= WINDOW_MS) return null
            val probe = entryStarts.get(key) ?: EntryProbe(kotlin.random.Random.nextLong(WINDOW_MS, latest))
                .also { entryStarts.put(key, it) }
            probe.start
        }
        samples.get(key)?.takeIf { it.startMs == start }?.let { return it.window }
        if (inFlight.containsKey(key) || inFlight.size >= 2 ||
            SystemClock.elapsedRealtime() < (retryAfter.get(key) ?: 0L)
        ) return null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val window = withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                    val input = inputProvider() ?: return@withTimeoutOrNull null
                    PcmWindowDecoder(input).use { decoder ->
                        decoder.decode(start, RandomBeatSearch.WINDOW_MS)?.let {
                            currentCoroutineContext().ensureActive()
                            AutoMixTrackAnalyzer.analyze(it.pcm, it.sampleRate, it.startMs, analyzeKey = false)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                samples.put(key, Sample(start, window))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                retryAfter.put(key, SystemClock.elapsedRealtime() + ANALYSIS_RETRY_MS)
            }
        }
        inFlight[key] = job
        job.invokeOnCompletion { inFlight.remove(key, job) }
        job.start()
        return null
    }

    /** One extra, separated probe when the first region contains no usable match.
     * The regular worker and queue limit still own the actual decode. */
    @Synchronized
    internal fun retryEntry(key: String, durationMs: Long) {
        val probe = entryStarts.get(key) ?: return
        if (probe.retried || samples.get(key)?.startMs != probe.start) return
        val span = durationMs - RandomBeatSearch.WINDOW_MS - WINDOW_MS
        if (span < RandomBeatSearch.WINDOW_MS) return
        val other = WINDOW_MS + (probe.start - WINDOW_MS + span / 2) % span
        entryStarts.put(key, EntryProbe(other, retried = true))
    }

    @Synchronized
    fun requestAnalysis(
        key: String,
        track: PlayableTrack,
        inputProvider: () -> AcousticAnalysisInput?,
    ) {
        keyByMediaId.put(track.mediaIdKey(), key)
        if (signature(key) != null || SystemClock.elapsedRealtime() < (retryAfter.get(key) ?: 0L)) return
        if (inFlight.containsKey(key) || inFlight.size >= 2) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val stored = fileFor(key)
                val cached = stored.takeIf { it.isFile }
                    ?.let { runCatching { json.decodeFromString<SongAcousticSignature>(it.readText()) }.getOrNull() }
                    ?.takeIf { it.version == SONG_ANALYSIS_VERSION && it.cacheKey == key }
                if (cached != null) {
                    memory.put(key, cached)
                    return@launch
                }
                val signature = withTimeoutOrNull(ANALYSIS_TIMEOUT_MS) {
                    val input = inputProvider() ?: return@withTimeoutOrNull null
                    analyzeTrack(key, track, input)
                }
                currentCoroutineContext().ensureActive()
                if (signature != null) {
                    putSignature(signature)
                } else {
                    retryAfter.put(key, SystemClock.elapsedRealtime() + ANALYSIS_RETRY_MS)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Analysis failed for '${track.title}'", error)
                retryAfter.put(key, SystemClock.elapsedRealtime() + ANALYSIS_RETRY_MS)
            }
        }
        inFlight[key] = job
        job.invokeOnCompletion { inFlight.remove(key, job) }
        job.start()
    }

    private fun putSignature(signature: SongAcousticSignature) {
        memory.put(signature.cacheKey, signature)
        runCatching {
            directory.mkdirs()
            val files = directory.listFiles()
            if (files != null && files.size >= MAX_DISK_ENTRIES) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - MAX_DISK_ENTRIES + 1)
                    .forEach { it.delete() }
            }
            fileFor(signature.cacheKey).writeText(json.encodeToString(signature))
        }.onFailure {
            Log.w(TAG, "Failed writing signature for ${signature.cacheKey}", it)
        }
    }

    private suspend fun analyzeTrack(
        key: String,
        track: PlayableTrack,
        input: AcousticAnalysisInput,
    ): SongAcousticSignature? {
        val started = System.currentTimeMillis()
        return PcmWindowDecoder(input).use { decoder ->
            val durationMs = decoder.durationMs.takeIf { it > 0L } ?: track.durationMs ?: return@use null
            if (durationMs < 20_000L) return@use null
            val intro = decoder.decode(0L, WINDOW_MS)?.let {
                AutoMixTrackAnalyzer.analyze(it.pcm, it.sampleRate, it.startMs)
            }
            val outroStart = (durationMs - WINDOW_MS).coerceAtLeast(0L)
            currentCoroutineContext().ensureActive()
            val outro = if (outroStart == 0L) intro else decoder.decode(outroStart, WINDOW_MS)?.let {
                AutoMixTrackAnalyzer.analyze(it.pcm, it.sampleRate, it.startMs)
            }
            if (intro == null && outro == null) return@use null
            val vocals = extractVocalSpans(track)
            val sig = SongAcousticSignature(
                cacheKey = key,
                durationMs = durationMs,
                intro = intro,
                outro = outro,
                vocals = vocals,
            )
            Log.i(
                TAG,
                "Analyzed '${track.title}' in ${System.currentTimeMillis() - started}ms: " +
                    "introBpm=${intro?.grid?.bpm?.let { "%.1f".format(it) } ?: "?"}(c=${intro?.grid?.confidence?.let { "%.2f".format(it) } ?: "-"}) " +
                    "outroBpm=${outro?.grid?.bpm?.let { "%.1f".format(it) } ?: "?"}(c=${outro?.grid?.confidence?.let { "%.2f".format(it) } ?: "-"}) " +
                    "key=${outro?.camelotCode ?: intro?.camelotCode ?: "?"} end=${outro?.ending} vocals=${vocals?.size ?: 0}",
            )
            sig
        }
    }

    private suspend fun extractVocalSpans(track: PlayableTrack): List<VocalSpan>? {
        val lyrics = runCatching {
            lyricsRepository.get().peekCachedOrOfflineSyncedLyrics(
                title = track.title,
                artist = track.artist,
                videoId = track.videoId,
            )
        }.getOrNull() ?: return null
        val lines = lyrics.lines.filter { it.text.isNotBlank() && it.text.trim() != "♪" }.sortedBy { it.timeMs }
        if (lines.isEmpty()) return null
        return lines.mapIndexed { idx, line ->
            val nextStart = lines.getOrNull(idx + 1)?.timeMs
            val len = line.durationMs.takeIf { it > 0L }
                ?: nextStart?.let { (it - line.timeMs).coerceIn(500L, MAX_VOCAL_LINE_MS) }
                ?: DEFAULT_VOCAL_LINE_MS
            VocalSpan(line.timeMs, line.timeMs + len)
        }
    }

    private fun fileFor(key: String): File {
        // Kotlin serialization can omit the default version field. Include it in the lookup too.
        val digest = MessageDigest.getInstance("SHA-1").digest("$SONG_ANALYSIS_VERSION:$key".toByteArray())
        return File(directory, digest.joinToString("") { "%02x".format(it) } + ".json")
    }

    companion object {
        private const val TAG = "SongAcousticRepo"
        const val WINDOW_MS = 36_000L
        private const val ANALYSIS_TIMEOUT_MS = 20_000L
        private const val ANALYSIS_RETRY_MS = 60_000L
        private const val MAX_DISK_ENTRIES = 160
        private const val MAX_VOCAL_LINE_MS = 6_000L
        private const val DEFAULT_VOCAL_LINE_MS = 3_500L
    }
}

@OptIn(UnstableApi::class)
internal class PcmWindowDecoder(input: AcousticAnalysisInput) : Closeable {
    class DecodedWindow(val pcm: FloatArray, val sampleRate: Int, val startMs: Double)

    private val source = CachedDataSourceMedia(input)
    private val extractor = MediaExtractor()
    private val format: MediaFormat
    val durationMs: Long

    init {
        try {
            extractor.setDataSource(source)
            val audioTrackIdx = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track")
            extractor.selectTrack(audioTrackIdx)
            format = extractor.getTrackFormat(audioTrackIdx)
            durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else {
                0L
            }
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    suspend fun decode(fromMs: Long, lengthMs: Long): DecodedWindow? {
        val fromUs = fromMs.coerceAtLeast(0L) * 1000L
        val untilUs = fromUs + lengthMs * 1000L
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        val codec = MediaCodec.createDecoderByType(mime)
        return try {
            codec.configure(format, null, null, 0)
            codec.start()
            extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            drainCodec(codec, fromUs, untilUs)
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private suspend fun drainCodec(codec: MediaCodec, fromUs: Long, untilUs: Long): DecodedWindow? {
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var decimation = decimationFor(rate)
        if (rate !in 1..768_000 || channels !in 1..32) return null
        fun windowSamples() = (((untilUs - fromUs) * rate / decimation + 999_999L) / 1_000_000L).toInt().coerceAtLeast(1)
        var output = FloatArray(windowSamples())
        var written = 0
        var startUs = -1L
        var accum = 0.0
        var accumCount = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idleAfterInput = 0

        while (true) {
            currentCoroutineContext().ensureActive()
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)
                    val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                    if (size < 0 || extractor.sampleTime > untilUs) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val changed = codec.outputFormat
                rate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                encoding = if (changed.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    changed.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else {
                    AudioFormat.ENCODING_PCM_16BIT
                }
                if (rate !in 1..768_000 || channels !in 1..32) return null
                if (written == 0) {
                    decimation = decimationFor(rate)
                    val capacity = windowSamples()
                    if (output.size != capacity) output = FloatArray(capacity)
                }
                continue
            }
            if (outIdx < 0) {
                if (inputDone && ++idleAfterInput > MAX_IDLE_POLLS) break
                continue
            }
            idleAfterInput = 0
            val outBuf = codec.getOutputBuffer(outIdx)?.order(ByteOrder.nativeOrder())
            if (outBuf != null && channels > 0 && rate > 0) {
                val sampleBytes = when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> 1
                    AudioFormat.ENCODING_PCM_16BIT -> 2
                    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                    AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
                    else -> return null
                }
                val frameBytes = channels * sampleBytes
                val frames = if (frameBytes > 0) info.size / frameBytes else 0
                var frame = 0
                if (info.presentationTimeUs < fromUs) {
                    frame = ((fromUs - info.presentationTimeUs) * rate / 1_000_000L).toInt().coerceIn(0, frames)
                }
                if (startUs < 0 && frame < frames) {
                    startUs = info.presentationTimeUs + frame * 1_000_000L / rate
                }
                val base = info.offset
                while (frame < frames && written < output.size) {
                    var mono = 0.0
                    for (ch in 0 until channels) {
                        val pos = base + (frame * channels + ch) * sampleBytes
                        mono += when (encoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> outBuf.getFloat(pos).toDouble()
                            AudioFormat.ENCODING_PCM_32BIT -> outBuf.getInt(pos) / 2_147_483_648.0
                            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                                val sample = (outBuf[pos + 2].toInt() shl 16) or
                                    ((outBuf[pos + 1].toInt() and 255) shl 8) or (outBuf[pos].toInt() and 255)
                                sample / 8_388_608.0
                            }
                            AudioFormat.ENCODING_PCM_8BIT -> ((outBuf[pos].toInt() and 255) - 128) / 128.0
                            else -> outBuf.getShort(pos) / 32_768.0
                        }
                    }
                    accum += mono / channels
                    if (++accumCount == decimation) {
                        output[written++] = (accum / decimation).toFloat()
                        accum = 0.0
                        accumCount = 0
                    }
                    frame++
                }
                val endOfStream = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                val bufferEndUs = info.presentationTimeUs + frames * 1_000_000L / rate
                codec.releaseOutputBuffer(outIdx, false)
                if (endOfStream || bufferEndUs >= untilUs || written == output.size) break
            } else {
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
        if (startUs < 0 || written == 0) return null
        return DecodedWindow(if (written == output.size) output else output.copyOf(written), (rate / decimation).coerceAtLeast(1), startUs / 1000.0)
    }

    override fun close() {
        runCatching { extractor.release() }
        runCatching { source.close() }
    }

    private fun decimationFor(rate: Int) = (rate / TARGET_RATE_HZ).roundToInt().coerceAtLeast(1)

    private companion object {
        const val CODEC_TIMEOUT_US = 10_000L
        const val MAX_IDLE_POLLS = 200
        const val TARGET_RATE_HZ = 11_025.0
    }
}

@OptIn(UnstableApi::class)
private class CachedDataSourceMedia(private val input: AcousticAnalysisInput) : MediaDataSource() {
    private var source: DataSource? = null
    private var position = 0L
    private var length = C.LENGTH_UNSET.toLong()
    private val skipBuffer = ByteArray(16 * 1024)

    override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, size: Int): Int {
        if (size == 0) return 0
        if (length != C.LENGTH_UNSET.toLong() && offset >= length) return -1
        val open = source
        if (open == null || offset < position || offset - position > MAX_SKIP_BYTES) {
            reopen(offset)
        } else {
            while (position < offset) {
                val read = open.read(skipBuffer, 0, minOf(skipBuffer.size.toLong(), offset - position).toInt())
                if (read == C.RESULT_END_OF_INPUT) return -1
                if (read == 0) throw IOException("Audio source stalled during analysis")
                position += read
            }
        }
        val active = source ?: return -1
        val read = active.read(buffer, bufferOffset, size)
        if (read == C.RESULT_END_OF_INPUT) return -1
        position += read
        return read
    }

    override fun getSize(): Long {
        if (length == C.LENGTH_UNSET.toLong() && source == null) reopen(0L)
        return if (length == C.LENGTH_UNSET.toLong()) -1L else length
    }

    private fun reopen(offset: Long) {
        closeSource()
        val created = input.dataSourceFactory.createDataSource()
        source = created
        val opened = created.open(input.dataSpec.subrange(offset))
        if (opened != C.LENGTH_UNSET.toLong()) length = offset + opened
        position = offset
    }

    private fun closeSource() {
        runCatching { source?.close() }
        source = null
    }

    override fun close() = closeSource()

    private companion object {
        const val MAX_SKIP_BYTES = 256 * 1024L
    }
}
