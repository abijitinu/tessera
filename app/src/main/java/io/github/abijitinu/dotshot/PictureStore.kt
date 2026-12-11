// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.dotshot

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.github.abijitinu.dotshot.engine.PixelBuffer
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Writes finished pictures as PNG, which keeps every pixel exactly as drawn. */
class PictureStore(private val context: Context) {

    fun save(image: PixelBuffer) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName())
            put(MediaStore.Images.Media.MIME_TYPE, MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Dotshot")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        ) ?: throw IOException("MediaStore refused a new picture")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("No output stream")).use { write(image, it) }
            resolver.update(
                uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null,
            )
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Puts a copy in the cache for another app to read, and clears copies from earlier shares. */
    fun prepareShare(image: PixelBuffer): Uri {
        val folder = File(context.cacheDir, "shared")
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw IOException("Couldn't create ${folder.name}")
        val file = File(folder, fileName())
        file.outputStream().use { write(image, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    private fun write(image: PixelBuffer, out: OutputStream) {
        if (!image.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IOException("PNG encoding failed")
        }
    }

    private fun fileName() = "dotshot_" +
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(LocalDateTime.now()) + ".png"

    companion object {
        const val MIME = "image/png"
    }
}
