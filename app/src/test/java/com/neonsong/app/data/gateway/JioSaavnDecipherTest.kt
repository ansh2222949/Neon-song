package com.neonsong.app.data.gateway

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class JioSaavnDecipherTest {

    private fun encryptTestVector(plainUrl: String): String {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("38346591".toByteArray(Charsets.US_ASCII), "DES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plainUrl.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `decryptUrl decrypts DES-ECB 38346591 payload and upgrades http to https`() {
        val plain = "http://aac.saavncdn.com/123/456789abcdef_96.mp4"
        val encoded = encryptTestVector(plain)

        val decrypted = JioSaavnDecipher.decryptUrl(encoded)

        assertThat(decrypted).isEqualTo("https://aac.saavncdn.com/123/456789abcdef_96.mp4")
    }

    @Test
    fun `decryptUrl rejects malformed or unaligned ciphertexts cleanly`() {
        assertThat(JioSaavnDecipher.decryptUrl(null)).isEmpty()
        assertThat(JioSaavnDecipher.decryptUrl("   ")).isEmpty()
        assertThat(JioSaavnDecipher.decryptUrl("not-valid-base64!!!")).isEmpty()
        // 5 bytes is not an 8-byte DES block multiple
        assertThat(JioSaavnDecipher.decryptUrl(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5)))).isEmpty()
    }

    @Test
    fun `applyQualityToCdnUrl normalizes quality suffix and upgrades scheme`() {
        val raw96 = "http://aac.saavncdn.com/42/song_96.mp4"

        assertThat(JioSaavnDecipher.applyQualityToCdnUrl(raw96, 320))
            .isEqualTo("https://aac.saavncdn.com/42/song_320.mp4")
        assertThat(JioSaavnDecipher.applyQualityToCdnUrl(raw96, 160))
            .isEqualTo("https://aac.saavncdn.com/42/song_160.mp4")
        assertThat(JioSaavnDecipher.applyQualityToCdnUrl(raw96, 96))
            .isEqualTo("https://aac.saavncdn.com/42/song_96.mp4")
        assertThat(JioSaavnDecipher.applyQualityToCdnUrl(raw96, 999))
            .isEqualTo("https://aac.saavncdn.com/42/song_320.mp4")
    }

    @Test
    fun `upscaleArtwork upgrades small thumbnails to 500x500 https`() {
        assertThat(JioSaavnDecipher.upscaleArtwork("http://c.saavncdn.com/123/art-150x150.jpg"))
            .isEqualTo("https://c.saavncdn.com/123/art-500x500.jpg")
        assertThat(JioSaavnDecipher.upscaleArtwork("https://c.saavncdn.com/123/art-50x50.jpg"))
            .isEqualTo("https://c.saavncdn.com/123/art-500x500.jpg")
        assertThat(JioSaavnDecipher.upscaleArtwork(null)).isEmpty()
    }

    @Test
    fun `sanitizeText decodes html entities and collapses whitespace`() {
        val raw = "Arijit&#039;s &quot;Tum   Hi Ho&quot; &amp; More&nbsp;"
        assertThat(JioSaavnDecipher.sanitizeText(raw)).isEqualTo("Arijit's \"Tum Hi Ho\" & More")
    }
}
