package com.neonsong.app.data.download

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File

/**
 * JNI bridge to the Rust `neonsong_media` crate (`libneonsong_media.so` on Android,
 * `neonsong_media.dll` / `libneonsong_media.so` / `libneonsong_media.dylib` in host JVM tests
 * when `-Dneonsong.media.native.lib=<path>` is provided by Gradle).
 */
internal object NativeMediaBridge {

    private const val TAG = "NativeMediaBridge"
    private const val HOST_LIB_PROPERTY = "neonsong.media.native.lib"

    private val onAndroid = System.getProperty("java.vm.name") == "Dalvik"

    @Volatile
    var isLoaded: Boolean = false
        private set

    init {
        isLoaded = tryLoadLibrary()
    }

    private fun tryLoadLibrary(): Boolean {
        val explicitPath = System.getProperty(HOST_LIB_PROPERTY)?.takeIf { it.isNotBlank() }
        if (!onAndroid && explicitPath != null) {
            val file = File(explicitPath)
            if (file.isFile) {
                try {
                    System.load(file.absolutePath)
                    if (nativeVersion() >= 3) {
                        return true
                    }
                } catch (t: Throwable) {
                    logWarn("Host media library could not be loaded")
                }
            }
        }

        return try {
            System.loadLibrary("neonsong_media")
            nativeVersion() >= 3
        } catch (t: Throwable) {
            logWarn("Rust media library unavailable. Using Kotlin fallback")
            false
        }
    }

    private fun logWarn(msg: String) {
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {
            // Unit tests without mocked android.util.Log may throw Stub RuntimeException.
        }
    }

    // Keep the descriptor alive through JNI. Reject symlinks and special files before parsing.
    private inline fun withDescriptor(file: File, directory: Boolean, block: (Int) -> Boolean): Boolean {
        return try {
            val flags = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
            val fd = Os.open(file.absolutePath, flags, 0)
            try {
                val mode = Os.fstat(fd).st_mode
                val expectedType = if (directory) OsConstants.S_ISDIR(mode) else OsConstants.S_ISREG(mode)
                if (!expectedType) return false
                ParcelFileDescriptor.dup(fd).use { block(it.fd) }
            } finally {
                Os.close(fd)
            }
        } catch (_: android.system.ErrnoException) {
            false
        } catch (_: java.io.IOException) {
            false
        }
    }

    private enum class Probe(val id: Int) { FRAGMENTED(1), MFRA(2), VALID(3), ENCRYPTED(4), FLAC(5) }

    private fun probe(path: String, kind: Probe, requireSidx: Boolean = false): Boolean {
        if (onAndroid) return withDescriptor(File(path), directory = false) {
            nativeProbeFd(it, kind.id, requireSidx)
        }
        // JVM tests load the host library on platforms without Android file descriptors.
        return when (kind) {
            Probe.FRAGMENTED -> nativeIsFragmentedMp4(path)
            Probe.MFRA -> nativeHasMfraBox(path)
            Probe.VALID -> nativeIsValidFmp4(path, requireSidx)
            Probe.ENCRYPTED -> nativeIsMp4Encrypted(path)
            Probe.FLAC -> nativeIsMp4Flac(path)
        }
    }

    fun isFragmentedMp4(path: String): Boolean = probe(path, Probe.FRAGMENTED)

    fun hasMfraBox(path: String): Boolean = probe(path, Probe.MFRA)

    fun isValidFmp4(path: String, requireSidx: Boolean): Boolean = probe(path, Probe.VALID, requireSidx)

    // Recovery and atomic replacements need a stable parent and a single basename.
    private inline fun withParent(path: String, block: (Int, String) -> Boolean): Boolean {
        val file = File(path).absoluteFile
        return withDescriptor(file.parentFile ?: return false, directory = true) { block(it, file.name) }
    }

    fun finalizeFmp4(path: String, knownDurationMs: Long): Boolean =
        if (onAndroid) withParent(path) { fd, name -> nativeFinalizeFmp4At(fd, name, knownDurationMs) }
        else nativeFinalizeFmp4(path, knownDurationMs)

    fun buildSidxBox(
        trackId: Long,
        timescale: Long,
        earliestPts: Long,
        times: LongArray,
        durations: LongArray,
        moofOffsets: LongArray,
        totalSizes: LongArray,
    ): ByteArray? = nativeBuildSidxBox(
        trackId,
        timescale,
        earliestPts,
        times,
        durations,
        moofOffsets,
        totalSizes,
    )

    fun buildMfraBox(
        trackId: Long,
        times: LongArray,
        durations: LongArray,
        moofOffsets: LongArray,
        totalSizes: LongArray,
    ): ByteArray? = nativeBuildMfraBox(
        trackId,
        times,
        durations,
        moofOffsets,
        totalSizes,
    )

    fun recoverFileBackup(path: String): Boolean =
        if (onAndroid) withParent(path) { fd, name -> nativeRecoverAt(fd, name) }
        else nativeRecoverFileBackup(path)

    fun recoverOrphanedBackups(dir: String) {
        if (onAndroid) withDescriptor(File(dir), directory = true) { nativeRecoverAllAt(it) }
        else nativeRecoverOrphanedBackups(dir)
    }

    fun buildId3v2Tag(
        title: String,
        artist: String,
        album: String?,
        artwork: ByteArray?,
        lyrics: String?,
        year: String?,
    ): ByteArray? = nativeBuildId3v2Tag(title, artist, album, artwork, lyrics, year)

    fun embedMetadata(
        path: String,
        title: String,
        artist: String,
        album: String?,
        artwork: ByteArray?,
        lyrics: String?,
        year: String?,
    ): Boolean = if (onAndroid) withParent(path) { fd, name ->
        nativeEmbedAt(fd, name, title, artist, album, artwork, lyrics, year)
    } else nativeEmbedMetadata(path, title, artist, album, artwork, lyrics, year)

    fun isMp4Encrypted(path: String): Boolean = probe(path, Probe.ENCRYPTED)

    fun isMp4Flac(path: String): Boolean = probe(path, Probe.FLAC)

    private fun remux(input: String, output: String, flac: Boolean): Boolean {
        if (!onAndroid) return if (flac) nativeRemuxMp4ToFlac(input, output) else nativeRemuxWebmToOpus(input, output)
        return withDescriptor(File(input), directory = false) { source ->
            withParent(output) { directory, name -> nativeRemuxAt(source, directory, name, flac) }
        }
    }

    fun remuxMp4ToFlac(inputPath: String, outputPath: String): Boolean =
        remux(inputPath, outputPath, flac = true)

    fun remuxWebmToOpus(inputPath: String, outputPath: String): Boolean =
        remux(inputPath, outputPath, flac = false)

    @JvmStatic
    private external fun nativeRecoverAt(directoryFd: Int, name: String): Boolean

    @JvmStatic
    private external fun nativeRecoverAllAt(directoryFd: Int): Boolean

    @JvmStatic
    private external fun nativeEmbedAt(
        directoryFd: Int, name: String, title: String, artist: String, album: String?,
        artwork: ByteArray?, lyrics: String?, year: String?,
    ): Boolean

    @JvmStatic
    private external fun nativeRemuxAt(inputFd: Int, directoryFd: Int, name: String, flac: Boolean): Boolean

    @JvmStatic
    private external fun nativeProbeFd(fd: Int, kind: Int, requireSidx: Boolean): Boolean

    @JvmStatic
    private external fun nativeFinalizeFmp4At(directoryFd: Int, name: String, knownDurationMs: Long): Boolean

    @JvmStatic
    private external fun nativeIsFragmentedMp4(path: String): Boolean

    @JvmStatic
    private external fun nativeHasMfraBox(path: String): Boolean

    @JvmStatic
    private external fun nativeIsValidFmp4(path: String, requireSidx: Boolean): Boolean

    @JvmStatic
    private external fun nativeFinalizeFmp4(path: String, knownDurationMs: Long): Boolean

    @JvmStatic
    private external fun nativeBuildSidxBox(
        trackId: Long,
        timescale: Long,
        earliestPts: Long,
        times: LongArray,
        durations: LongArray,
        moofOffsets: LongArray,
        totalSizes: LongArray,
    ): ByteArray?

    @JvmStatic
    private external fun nativeBuildMfraBox(
        trackId: Long,
        times: LongArray,
        durations: LongArray,
        moofOffsets: LongArray,
        totalSizes: LongArray,
    ): ByteArray?

    @JvmStatic
    private external fun nativeRecoverFileBackup(path: String): Boolean

    @JvmStatic
    private external fun nativeRecoverOrphanedBackups(dir: String)

    @JvmStatic
    private external fun nativeBuildId3v2Tag(
        title: String,
        artist: String,
        album: String?,
        artwork: ByteArray?,
        lyrics: String?,
        year: String?,
    ): ByteArray?

    @JvmStatic
    private external fun nativeEmbedMetadata(
        path: String,
        title: String,
        artist: String,
        album: String?,
        artwork: ByteArray?,
        lyrics: String?,
        year: String?,
    ): Boolean

    @JvmStatic
    private external fun nativeIsMp4Encrypted(path: String): Boolean

    @JvmStatic
    private external fun nativeIsMp4Flac(path: String): Boolean

    @JvmStatic
    private external fun nativeRemuxMp4ToFlac(inputPath: String, outputPath: String): Boolean

    @JvmStatic
    private external fun nativeRemuxWebmToOpus(inputPath: String, outputPath: String): Boolean

    @JvmStatic
    private external fun nativeVersion(): Int
}
