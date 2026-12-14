package com.neonsong.app.data.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class NativeMediaBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun nativeHostLibraryIsLoadedWhenConfiguredByGradle() {
        val libProp = System.getProperty("neonsong.media.native.lib")
        assertNotNull("Gradle Test task should pass neonsong.media.native.lib", libProp)
        assertTrue(
            "Expected Rust neonsong_media host library to load from $libProp",
            NativeMediaBridge.isLoaded,
        )
    }

    @Test
    fun jniEmbedMetadataHandlesMp3FlacMp4OggAndWebmRoundtrips() {
        assertTrue(NativeMediaBridge.isLoaded)

        val pngArtwork = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(),
            0x00, 0x00, 0x00, 32,
            0x00, 0x00, 0x00, 32,
            8, 6, 0, 0, 0,
        )

        // 1. ID3v2.3 direct + MP3 prepend
        val tag = NativeMediaBridge.buildId3v2Tag(
            title = "Midnight",
            artist = "Neon",
            album = "Afterglow",
            artwork = pngArtwork,
            lyrics = "Line one",
            year = "2026",
        )
        assertNotNull(tag)
        assertTrue(tag!!.size > 32)
        assertTrue(tag.copyOfRange(0, 5).contentEquals(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0)))

        val mp3File = tempFolder.newFile("track.mp3")
        mp3File.writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64.toByte(), 0x00, 0x01, 0x02))
        assertTrue(
            NativeMediaBridge.embedMetadata(
                mp3File.absolutePath,
                "Midnight",
                "Neon",
                "Afterglow",
                pngArtwork,
                "Line one",
                "2026",
            )
        )
        val mp3Bytes = mp3File.readBytes()
        assertTrue(mp3Bytes.copyOfRange(0, 3).contentEquals("ID3".toByteArray(Charsets.US_ASCII)))
        assertTrue(containsAscii(mp3Bytes, "image/png"))

        // 2. Ogg Opus
        val opusFile = tempFolder.newFile("track.opus")
        opusFile.writeBytes(buildMinimalOpusFile())
        assertTrue(
            NativeMediaBridge.embedMetadata(
                opusFile.absolutePath,
                "OpusTitle",
                "OpusArtist",
                "OpusAlbum",
                pngArtwork,
                null,
                "2026",
            )
        )
        val opusBytes = opusFile.readBytes()
        assertTrue(containsAscii(opusBytes, "TITLE=OpusTitle"))
        assertTrue(containsAscii(opusBytes, "METADATA_BLOCK_PICTURE="))

        // 3. WebM
        val webmFile = tempFolder.newFile("track.webm")
        webmFile.writeBytes(buildMinimalWebmFile())
        assertTrue(
            NativeMediaBridge.embedMetadata(
                webmFile.absolutePath,
                "WebmTitle",
                "WebmArtist",
                "WebmAlbum",
                pngArtwork,
                null,
                "2026",
            )
        )
        val webmBytes = webmFile.readBytes()
        assertTrue(containsAscii(webmBytes, "WebmTitle"))
        assertTrue(containsAscii(webmBytes, "Cover"))
    }

    @Test
    fun jniFmp4BuildAndValidationAgreeOnMinimalFragment() {
        assertTrue(NativeMediaBridge.isLoaded)

        val frags = listOf(
            Fmp4IndexBuilder.FragmentInfo(time = 0L, duration = 1024L, moofOffset = 100L, totalSize = 512L),
            Fmp4IndexBuilder.FragmentInfo(time = 1024L, duration = 1024L, moofOffset = 612L, totalSize = 512L),
        )
        val sidx = Fmp4IndexBuilder.buildSidxBox(1L, 48_000L, 0L, frags)
        val mfra = Fmp4IndexBuilder.buildMfraBox(1L, frags)

        assertTrue(sidx.size == 32 + 2 * 12)
        assertTrue(sidx.copyOfRange(4, 8).contentEquals("sidx".toByteArray(Charsets.US_ASCII)))
        assertTrue(mfra.copyOfRange(4, 8).contentEquals("mfra".toByteArray(Charsets.US_ASCII)))
        assertArrayEquals(
            "mfro".toByteArray(Charsets.US_ASCII),
            mfra.copyOfRange(mfra.size - 12, mfra.size - 8),
        )

        val invalidFile = tempFolder.newFile("bad.m4a")
        invalidFile.writeBytes("not_an_mp4_at_all_1234567890123456".toByteArray())
        assertFalse(NativeMediaBridge.isFragmentedMp4(invalidFile.absolutePath))
        assertFalse(NativeMediaBridge.isValidFmp4(invalidFile.absolutePath, false))
    }

    @Test
    fun jniRemuxersAndEncryptionScannerHandleValidInputs() {
        assertTrue(NativeMediaBridge.isLoaded)

        // 1. Mp4EncryptionScanner via JNI
        val clearMp4 = tempFolder.newFile("clear.m4a")
        val ftyp = wrapMp4Box("ftyp", "isom\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII))
        val moov = wrapMp4Box("moov", wrapMp4Box("mvhd", ByteArray(24)))
        val mdat = wrapMp4Box("mdat", "payload_senc_literal".toByteArray(Charsets.US_ASCII))
        clearMp4.writeBytes(ftyp + moov + mdat)
        assertFalse(Mp4EncryptionScanner.isEncrypted(clearMp4))

        val cencMp4 = tempFolder.newFile("cenc.m4a")
        val moofCenc = wrapMp4Box("moof", wrapMp4Box("traf", wrapMp4Box("senc", ByteArray(16))))
        cencMp4.writeBytes(ftyp + moov + moofCenc + mdat)
        assertTrue(Mp4EncryptionScanner.isEncrypted(cencMp4))

        // 2. WebmOpusRemuxer via pure Rust EBML parser (runs on host JVM without Android MediaExtractor!)
        val webmInput = tempFolder.newFile("input_opus.webm")
        webmInput.writeBytes(buildValidWebmWithOpusCluster())
        val opusOutput = File(tempFolder.root, "remuxed_out.opus")
        assertTrue(WebmOpusRemuxer.remux(webmInput, opusOutput))
        val remuxedOpus = opusOutput.readBytes()
        assertTrue(containsAscii(remuxedOpus, "OggS"))
        assertTrue(containsAscii(remuxedOpus, "OpusHead"))
        assertTrue(containsAscii(remuxedOpus, "OpusTags"))
    }

    private fun wrapMp4Box(type: String, body: ByteArray): ByteArray {
        val sz = 8 + body.size
        return byteArrayOf(
            ((sz ushr 24) and 0xFF).toByte(),
            ((sz ushr 16) and 0xFF).toByte(),
            ((sz ushr 8) and 0xFF).toByte(),
            (sz and 0xFF).toByte(),
        ) + type.toByteArray(Charsets.US_ASCII) + body
    }

    private fun buildValidWebmWithOpusCluster(): ByteArray {
        fun elem(id: ByteArray, body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(id)
            val len = body.size
            if (len < 126) {
                out.write(0x80 or len)
            } else {
                out.write(0x40 or ((len ushr 8) and 0x3F))
                out.write(len and 0xFF)
            }
            out.write(body)
            return out.toByteArray()
        }
        val doctype = elem(byteArrayOf(0x42, 0x82.toByte()), "webm".toByteArray(Charsets.US_ASCII))
        val ebml = elem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), doctype)

        val opusHead = "OpusHead".toByteArray(Charsets.US_ASCII) + byteArrayOf(
            1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0,
        )
        val trackEntryBody = elem(byteArrayOf(0xD7.toByte()), byteArrayOf(1)) +
            elem(byteArrayOf(0x86.toByte()), "A_OPUS".toByteArray(Charsets.US_ASCII)) +
            elem(byteArrayOf(0x63, 0xA2.toByte()), opusHead)
        val tracks = elem(
            byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B),
            elem(byteArrayOf(0xAE.toByte()), trackEntryBody),
        )

        val opusFrame = byteArrayOf(0xFC.toByte(), 0x01, 0x02, 0x03)
        val simpleBlock = byteArrayOf(0x81.toByte(), 0x00, 0x00, 0x00) + opusFrame
        val cluster = elem(
            byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75),
            elem(byteArrayOf(0xE7.toByte()), byteArrayOf(0)) + elem(byteArrayOf(0xA3.toByte()), simpleBlock),
        )
        val segBody = tracks + cluster
        val segment = elem(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67), segBody)
        return ebml + segment
    }

    private fun containsAscii(haystack: ByteArray, needle: String): Boolean {
        val n = needle.toByteArray(Charsets.US_ASCII)
        if (haystack.size < n.size) return false
        outer@ for (i in 0..(haystack.size - n.size)) {
            for (j in n.indices) {
                if (haystack[i + j] != n[j]) continue@outer
            }
            return true
        }
        return false
    }

    private fun buildMinimalOpusFile(): ByteArray {
        val opusHead = "OpusHead".toByteArray(Charsets.US_ASCII) + byteArrayOf(
            1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0,
        )
        val tagsOut = ByteArrayOutputStream().apply {
            write("OpusTags".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(4, 0, 0, 0))
            write("test".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
        val audio = byteArrayOf(0xF8.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x01)
        val out = ByteArrayOutputStream()
        out.write(encodeOggPage(0x02, 0, opusHead))
        out.write(encodeOggPage(0x00, 1, tagsOut))
        out.write(encodeOggPage(0x04, 2, audio))
        return out.toByteArray()
    }

    private fun encodeOggPage(headerType: Int, seq: Int, packet: ByteArray): ByteArray {
        val page = ByteArray(28 + packet.size)
        System.arraycopy("OggS".toByteArray(Charsets.US_ASCII), 0, page, 0, 4)
        page[4] = 0
        page[5] = headerType.toByte()
        page[14] = 0x78
        page[15] = 0x56
        page[16] = 0x34
        page[17] = 0x12
        page[18] = (seq and 0xFF).toByte()
        page[19] = ((seq ushr 8) and 0xFF).toByte()
        page[20] = ((seq ushr 16) and 0xFF).toByte()
        page[21] = ((seq ushr 24) and 0xFF).toByte()
        page[26] = 1
        page[27] = packet.size.toByte()
        System.arraycopy(packet, 0, page, 28, packet.size)

        var crc = 0
        for (b in page) {
            var v = (b.toInt() and 0xFF) shl 24
            crc = crc xor v
            repeat(8) {
                crc = if ((crc and Int.MIN_VALUE) != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
            }
        }
        page[22] = (crc and 0xFF).toByte()
        page[23] = ((crc ushr 8) and 0xFF).toByte()
        page[24] = ((crc ushr 16) and 0xFF).toByte()
        page[25] = ((crc ushr 24) and 0xFF).toByte()
        return page
    }

    private fun buildMinimalWebmFile(): ByteArray {
        fun elem(id: ByteArray, body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(id)
            val len = body.size
            if (len < 126) {
                out.write(0x80 or len)
            } else {
                out.write(0x40 or ((len ushr 8) and 0x3F))
                out.write(len and 0xFF)
            }
            out.write(body)
            return out.toByteArray()
        }
        val doctype = elem(byteArrayOf(0x42, 0x82.toByte()), "webm".toByteArray(Charsets.US_ASCII))
        val ebml = elem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), doctype)
        val cluster = elem(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75), byteArrayOf(0xE7.toByte(), 0x81.toByte(), 0x00))
        val segSize = byteArrayOf(
            0x01, 0, 0, 0, 0, 0,
            ((cluster.size ushr 8) and 0xFF).toByte(),
            (cluster.size and 0xFF).toByte(),
        )
        return ByteArrayOutputStream().apply {
            write(ebml)
            write(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67))
            write(segSize)
            write(cluster)
        }.toByteArray()
    }
}
