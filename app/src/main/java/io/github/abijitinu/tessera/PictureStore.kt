// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import io.github.abijitinu.tessera.engine.PixelBuffer
import io.github.abijitinu.tessera.engine.Settings
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A picture Tessera saved. [version] changes whenever the picture is edited. */
data class Shot(val id: Long, val uri: Uri, val version: Long)

/**
 * Saves finished pictures as PNG in Pictures/Tessera, which keeps every pixel exactly as drawn.
 * Next to each one, in the app's private storage, goes the photo it was made from and its
 * settings, so it can be edited again later.
 */
class PictureStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val originals = File(context.filesDir, "originals")

    /** Saves a new picture and returns it. */
    fun save(image: PixelBuffer, original: PixelBuffer, settings: Settings): Shot {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName())
            put(MediaStore.Images.Media.MIME_TYPE, MIME)
            put(MediaStore.Images.Media.RELATIVE_PATH, "$FOLDER/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(COLLECTION, values) ?: throw IOException("MediaStore refused a new picture")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("No output stream")).use { write(image, it) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        val id = ContentUris.parseId(uri)
        keepOriginal(id, original, settings)
        return Shot(id, uri, System.currentTimeMillis())
    }

    /** Writes an edited picture over [shot]. */
    fun replace(shot: Shot, image: PixelBuffer, original: PixelBuffer, settings: Settings): Shot {
        (resolver.openOutputStream(shot.uri, "wt") ?: throw IOException("No output stream")).use { write(image, it) }
        keepOriginal(shot.id, original, settings)
        return shot.copy(version = System.currentTimeMillis())
    }

    fun delete(shot: Shot) {
        resolver.delete(shot.uri, null, null)
        File(originals, "${shot.id}.jpg").delete()
        File(originals, "${shot.id}.txt").delete()
    }

    /** Every picture in Pictures/Tessera that this app can see, newest first. */
    fun list(): List<Shot> {
        val shots = ArrayList<Shot>()
        resolver.query(
            COLLECTION,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_MODIFIED),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ?",
            arrayOf("$FOLDER/"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                shots += Shot(id, ContentUris.withAppendedId(COLLECTION, id), cursor.getLong(1))
            }
        }
        // Forget the originals of pictures deleted in other apps.
        val known = shots.map { it.id.toString() }.toSet()
        originals.listFiles()?.forEach { if (it.nameWithoutExtension !in known) it.delete() }
        return shots
    }

    /** The photo and settings [shot] was made from, or null if they weren't kept. */
    fun original(shot: Shot): Pair<PixelBuffer, Settings>? {
        val photo = File(originals, "${shot.id}.jpg")
        if (!photo.exists()) return null
        val bitmap = BitmapFactory.decodeFile(photo.path) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val settings = Settings.decode(File(originals, "${shot.id}.txt").takeIf { it.exists() }?.readText())
        return PixelBuffer(bitmap.width, bitmap.height, pixels) to settings
    }

    /** The picture, shrunk so its long side is at most [maxSide]. */
    fun load(shot: Shot, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, shot.uri)) { decoder, info, _ ->
            val long = maxOf(info.size.width, info.size.height)
            if (long > maxSide) decoder.setTargetSampleSize(Integer.highestOneBit(long / maxSide).coerceAtLeast(1))
        }

    fun thumbnail(shot: Shot, side: Int): Bitmap = resolver.loadThumbnail(shot.uri, Size(side, side), null)

    private fun keepOriginal(id: Long, original: PixelBuffer, settings: Settings) {
        originals.mkdirs()
        File(originals, "$id.jpg").outputStream().use {
            original.toBitmap().compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
        File(originals, "$id.txt").writeText(settings.encode())
    }

    private fun write(image: PixelBuffer, out: OutputStream) {
        if (!image.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG encoding failed")
    }

    private fun fileName() = "tessera_" +
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(LocalDateTime.now()) + ".png"

    companion object {
        const val MIME = "image/png"
        val FOLDER = "${Environment.DIRECTORY_PICTURES}/Tessera"
        private val COLLECTION: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }
}
