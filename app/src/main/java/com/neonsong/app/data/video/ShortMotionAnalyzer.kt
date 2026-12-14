package com.neonsong.app.data.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.neonsong.app.data.music.SyncedVideoStreamBundle
import com.neonsong.app.data.music.YouTubeVideoStream
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.abs

enum class ShortMotionVerdict {
    REAL_MOTION,
    STATIC_IMAGE,
    INCONCLUSIVE,
}

data class ShortMotionAssessment(
    val verdict: ShortMotionVerdict,
    val meanFrameDiff: Float = 0f,
    val movingBlockFraction: Float = 0f,
    val kbpsPerMegapixel: Double? = null,
    val reason: String = "",
)

/**
 * Classifies YouTube Shorts into **real moving visual loops** vs **static photo / poster / lyrics-on-still**
 * uploads using lightweight signals (zero full-video download required):
 * 1. Bitrate-per-megapixel entropy density (still JPG encodes need almost no P-frame bits).
 * 2. YouTube Storyboard mosaic spatial block difference (~15-35KB sprite sheet): catches both
 *    pure frozen cover art Shorts and static photos with small text/watermark overlays.
 */
object ShortMotionAnalyzer {

    private const val MIN_BLOCK_DELTA = 0.032f
    private const val MAX_STORYBOARD_BYTES = 512 * 1024L

    /**
     * Normalized encoded video density in kbps per megapixel at 30fps baseline.
     * Static album cover Shorts typically land around 40-160 kbps/MP;
     * real moving video Shorts run 350-3500+ kbps/MP.
     */
    fun computeKbpsPerMegapixel(stream: YouTubeVideoStream): Double? {
        val bitrate = stream.bitrate?.takeIf { it > 0 } ?: return null
        val w = stream.width?.takeIf { it > 0 } ?: return null
        val h = stream.height?.takeIf { it > 0 } ?: return null
        val megapixels = (w.toDouble() * h.toDouble()) / 1_000_000.0
        if (megapixels <= 0.05) return null
        val effectiveFps = (stream.fps ?: 30).coerceIn(15, 60) / 30.0
        return (bitrate / 1000.0) / (megapixels * effectiveFps)
    }

    /**
     * Pure spatial motion math across sampled downscaled grayscale/luma frames (each frame is `gridCols * gridRows`
     * normalized values in `[0f, 1f]`). Testable on plain JVM without Android Bitmaps.
     */
    fun evaluateLumaFrameGrid(
        frames: List<FloatArray>,
        gridCols: Int,
        gridRows: Int,
    ): ShortMotionAssessment {
        if (frames.size < 2 || gridCols <= 0 || gridRows <= 0) {
            return ShortMotionAssessment(ShortMotionVerdict.INCONCLUSIVE, reason = "insufficient_frames")
        }
        val expectedLen = gridCols * gridRows
        val validFrames = frames.filter { it.size == expectedLen }
        if (validFrames.size < 2) {
            return ShortMotionAssessment(ShortMotionVerdict.INCONCLUSIVE, reason = "mismatched_grid")
        }

        // Compare spread pairs (adjacent + start-to-mid + mid-to-end) so even slow motion shows up
        val pairs = buildList {
            for (i in 0 until validFrames.size - 1) {
                add(validFrames[i] to validFrames[i + 1])
            }
            if (validFrames.size >= 3) {
                add(validFrames.first() to validFrames.last())
            }
        }

        var maxMeanDiff = 0f
        var maxMovingFraction = 0f

        for ((a, b) in pairs) {
            var sumDelta = 0f
            var movingCells = 0
            for (idx in 0 until expectedLen) {
                val delta = abs(a[idx] - b[idx])
                sumDelta += delta
                if (delta >= MIN_BLOCK_DELTA) {
                    movingCells++
                }
            }
            val meanDiff = sumDelta / expectedLen.toFloat()
            val movingFrac = movingCells.toFloat() / expectedLen.toFloat()
            if (meanDiff > maxMeanDiff) maxMeanDiff = meanDiff
            if (movingFrac > maxMovingFraction) maxMovingFraction = movingFrac
        }

        val verdict = when {
            // Real video changes a healthy portion of spatial blocks across time
            maxMovingFraction >= 0.30f -> ShortMotionVerdict.REAL_MOTION
            maxMeanDiff >= 0.042f && maxMovingFraction >= 0.22f -> ShortMotionVerdict.REAL_MOTION
            // Still photo OR frozen background (<20% blocks changing even with bright flashing text overlay)
            maxMovingFraction < 0.20f || (maxMeanDiff < 0.045f && maxMovingFraction < 0.25f) -> ShortMotionVerdict.STATIC_IMAGE
            else -> ShortMotionVerdict.INCONCLUSIVE
        }

        return ShortMotionAssessment(
            verdict = verdict,
            meanFrameDiff = maxMeanDiff,
            movingBlockFraction = maxMovingFraction,
            reason = when (verdict) {
                ShortMotionVerdict.REAL_MOTION -> "storyboard_motion_confirmed"
                ShortMotionVerdict.STATIC_IMAGE -> if (maxMovingFraction > 0.05f) "static_background_with_overlay" else "static_still_image"
                ShortMotionVerdict.INCONCLUSIVE -> "borderline_motion"
            },
        )
    }

    /**
     * Classifies a candidate Short bundle as real moving video vs static photo.
     * Runs bitrate density gate first, then downloads at most ONE tiny storyboard sheet (~20KB)
     * when metadata is present.
     */
    fun assessBundleMotion(
        bundle: SyncedVideoStreamBundle,
        chosenStream: YouTubeVideoStream,
        okHttpClient: OkHttpClient,
    ): ShortMotionAssessment {
        val kbpsPerMp = computeKbpsPerMegapixel(chosenStream)
        val storyboard = bundle.storyboard
        if (storyboard != null && storyboard.urls.isNotEmpty()) {
            val sbResult = runCatching {
                val firstUrl = storyboard.urls.first()
                val req = Request.Builder()
                    .url(firstUrl)
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body ?: return@runCatching null
                    if (body.contentLength() > MAX_STORYBOARD_BYTES) return@runCatching null
                    val bytes = body.bytes()
                    if (bytes.isEmpty() || bytes.size > MAX_STORYBOARD_BYTES) return@runCatching null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                    try {
                        analyzeStoryboardBitmap(
                            bitmap = bmp,
                            cols = storyboard.framesPerPageX,
                            rows = storyboard.framesPerPageY,
                            frameW = storyboard.frameWidth,
                            frameH = storyboard.frameHeight,
                            totalCount = storyboard.totalCount,
                        )
                    } finally {
                        bmp.recycle()
                    }
                }
            }.getOrNull()

            if (sbResult != null && sbResult.verdict != ShortMotionVerdict.INCONCLUSIVE) {
                return sbResult.copy(kbpsPerMegapixel = kbpsPerMp)
            }
        }

        // Metadata bitrate fallback when storyboard sprite wasn't decisive
        if (kbpsPerMp != null) {
            return when {
                kbpsPerMp < 145.0 -> ShortMotionAssessment(
                    verdict = ShortMotionVerdict.STATIC_IMAGE,
                    kbpsPerMegapixel = kbpsPerMp,
                    reason = "ultra_low_bitrate_density",
                )
                kbpsPerMp >= 320.0 -> ShortMotionAssessment(
                    verdict = ShortMotionVerdict.REAL_MOTION,
                    kbpsPerMegapixel = kbpsPerMp,
                    reason = "high_motion_bitrate_density",
                )
                else -> ShortMotionAssessment(
                    verdict = ShortMotionVerdict.INCONCLUSIVE,
                    kbpsPerMegapixel = kbpsPerMp,
                    reason = "moderate_bitrate_density",
                )
            }
        }

        return ShortMotionAssessment(ShortMotionVerdict.INCONCLUSIVE, reason = "no_motion_signals")
    }

    internal fun analyzeStoryboardBitmap(
        bitmap: Bitmap,
        cols: Int,
        rows: Int,
        frameW: Int,
        frameH: Int,
        totalCount: Int,
    ): ShortMotionAssessment {
        if (cols <= 0 || rows <= 0 || frameW <= 0 || frameH <= 0) {
            return ShortMotionAssessment(ShortMotionVerdict.INCONCLUSIVE, reason = "invalid_storyboard_grid")
        }
        val availableOnSheet = minOf(totalCount.coerceAtLeast(1), cols * rows)
        if (availableOnSheet < 2) {
            return ShortMotionAssessment(ShortMotionVerdict.INCONCLUSIVE, reason = "single_storyboard_frame")
        }

        // Sample up to 5 evenly spaced frames across this sheet, 6x6 luma samples per frame
        val sampleIndices = if (availableOnSheet <= 5) {
            (0 until availableOnSheet).toList()
        } else {
            listOf(
                0,
                availableOnSheet / 4,
                availableOnSheet / 2,
                (availableOnSheet * 3) / 4,
                availableOnSheet - 1,
            ).distinct()
        }

        val gridCols = 6
        val gridRows = 6
        val frames = mutableListOf<FloatArray>()

        for (index in sampleIndices) {
            val col = index % cols
            val row = index / cols
            val baseX = col * frameW
            val baseY = row * frameH
            if (baseX + frameW > bitmap.width || baseY + frameH > bitmap.height) continue

            val luma = FloatArray(gridCols * gridRows)
            for (gy in 0 until gridRows) {
                val py = baseY + ((gy + 0.5f) / gridRows * frameH).toInt().coerceIn(0, frameH - 1)
                for (gx in 0 until gridCols) {
                    val px = baseX + ((gx + 0.5f) / gridCols * frameW).toInt().coerceIn(0, frameW - 1)
                    val pixel = bitmap.getPixel(px, py)
                    val r = (pixel shr 16) and 0xFF
                    val g = (pixel shr 8) and 0xFF
                    val b = pixel and 0xFF
                    luma[gy * gridCols + gx] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                }
            }
            frames += luma
        }

        return evaluateLumaFrameGrid(frames, gridCols, gridRows)
    }
}
