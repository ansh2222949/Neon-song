package com.neonsong.app.data.gateway

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM/Android port of `neon-audio-gateway` DES-ECB deciphering and
 * CDN normalization helpers (`38346591` static key, PKCS#5/PKCS#7 unpadding).
 */
internal object JioSaavnDecipher {
    private val DES_KEY_BYTES = "38346591".toByteArray(Charsets.US_ASCII)
    private val HTML_WHITESPACE_REGEX = Regex("""\s+""")
    private val CDN_QUALITY_REGEX = Regex("""_(96|160|320)\.mp4""", RegexOption.IGNORE_CASE)
    private val ARTWORK_SIZE_REGEX = Regex("""(50x50|150x150)""")

    fun sanitizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        return input
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("\\\"", "\"")
            .replace(HTML_WHITESPACE_REGEX, " ")
            .trim()
    }

    fun upscaleArtwork(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return ""
        return rawUrl
            .replace(ARTWORK_SIZE_REGEX, "500x500")
            .replace(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
            .trim()
    }

    fun normalizeQualityKbps(qualityKbps: Int): Int = when {
        qualityKbps <= 96 -> 96
        qualityKbps <= 160 -> 160
        else -> 320
    }

    fun applyQualityToCdnUrl(baseCdnUrl: String, qualityKbps: Int): String {
        val httpsUrl = baseCdnUrl.trim()
            .replace(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        val target = "_${normalizeQualityKbps(qualityKbps)}.mp4"
        return httpsUrl.replace(CDN_QUALITY_REGEX, target)
    }

    /**
     * Decrypts a Base64-encoded `encrypted_media_url` from JioSaavn using DES/ECB.
     * Returns an empty string if the input is malformed.
     */
    fun decryptUrl(base64Cipher: String?): String {
        val cleanB64 = base64Cipher?.trim().orEmpty()
        if (cleanB64.isEmpty()) return ""
        return runCatching {
            val cipherBytes = Base64.getDecoder().decode(cleanB64)
            if (cipherBytes.isEmpty() || cipherBytes.size % 8 != 0) return ""
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(DES_KEY_BYTES, "DES"))
            val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8).trim()
            if (plain.startsWith("http://", ignoreCase = true)) {
                "https://" + plain.substring(7)
            } else {
                plain
            }
        }.getOrElse { "" }
    }
}
