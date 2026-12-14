package com.neonsong.app.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.neonsong.app.ui.common.NeonBrand
import java.io.File
import java.util.UUID

/** Only a square, re-encoded crop is kept. Never store picker URIs or original EXIF data. */
internal class LogoPhotos(context: Context) {
    private val directory = File(context.noBackupFilesDir, "logos")

    fun save(crop: Bitmap): String {
        require(crop.width == crop.height && crop.width in 1..640)
        val key = "photo_" + UUID.randomUUID().toString().replace("-", "")
        check(directory.isDirectory || directory.mkdirs())
        val file = File(directory, key)
        try {
            file.outputStream().buffered().use { out ->
                check(crop.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        return key
    }

    fun read(key: String): Bitmap? {
        if (!NeonBrand.isPhoto(key)) return null
        val file = File(directory, key)
        if (!file.isFile || file.length() !in 1..2_000_000L) return null
        val bounds = BitmapFactory.Options().also { it.inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth != bounds.outHeight || bounds.outWidth !in 1..640) return null
        return BitmapFactory.decodeFile(file.path)
    }

    fun remove(key: String?) {
        if (NeonBrand.isPhoto(key)) File(directory, requireNotNull(key)).delete()
    }
}
