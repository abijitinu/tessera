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

/** What a picture was made from: its photo, settings, and for Double the other exposure. */
class Kept(val photo: PixelBuffer, val settings: Settings, val second: PixelBuffer?)

/**
 * Saves finished pictures in Pictures/Tessera: pixel art as PNG, which keeps every pixel exactly as
 * drawn, and photographic looks as JPEG.
 * Next to each one, in the app's private storage, goes the photo it was made from and its
 * settings, so it can be edited again later.
 */
class PictureStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val originals = File(context.filesDir, "originals")

    /** Saves a new picture and returns it. */
    fun save(image: PixelBuffer, crisp: Boolean, original: PixelBuffer, settings: Settings, second: PixelBuffer? = null): Shot {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName(png = crisp))
            put(MediaStore.Images.Media.MIME_TYPE, if (crisp) PNG else JPEG)
            put(MediaStore.Images.Media.RELATIVE_PATH, "$FOLDER/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(COLLECTION, values) ?: throw IOException("MediaStore refused a new picture")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("No output stream")).use { write(image, it, png = crisp) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        val id = ContentUris.parseId(uri)
        keepOriginal(id, original, settings, second)
        return Shot(id, uri, System.currentTimeMillis())
    }

    /** Writes an edited picture over [shot]. */
    fun replace(shot: Shot, image: PixelBuffer, original: PixelBuffer, settings: Settings, second: PixelBuffer?): Shot {
        // The picture keeps the format it was first saved in.
        val png = resolver.getType(shot.uri) != JPEG
        (resolver.openOutputStream(shot.uri, "wt") ?: throw IOException("No output stream")).use { write(image, it, png) }
        keepOriginal(shot.id, original, settings, second)
        return shot.copy(version = System.currentTimeMillis())
    }

    fun delete(shot: Shot) {
        resolver.delete(shot.uri, null, null)
        File(originals, "${shot.id}.jpg").delete()
        File(originals, "${shot.id}.txt").delete()
        File(originals, "${shot.id}-2.jpg").delete()
    }

    /** Every picture in Pictures/Tessera that this app can see, newest first. */
    fun list(): List<Shot> {
        val started = System.currentTimeMillis()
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
        // Files written since the query began belong to a shot being saved right now.
        originals.listFiles()?.forEach {
            if (it.nameWithoutExtension.substringBefore('-') !in known && it.lastModified() < started) it.delete()
        }
        return shots
    }

    /** The photo and settings [shot] was made from, or null if they weren't kept. */
    fun original(shot: Shot): Kept? {
        val photo = readPhoto(File(originals, "${shot.id}.jpg")) ?: return null
        val settings = Settings.decode(File(originals, "${shot.id}.txt").takeIf { it.exists() }?.readText())
        return Kept(photo, settings, readPhoto(File(originals, "${shot.id}-2.jpg")))
    }

    private fun readPhoto(file: File): PixelBuffer? {
        if (!file.exists()) return null
        val bitmap = BitmapFactory.decodeFile(file.path) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return PixelBuffer(bitmap.width, bitmap.height, pixels)
    }

    /** The picture, shrunk so its long side is at most [maxSide]. */
    fun load(shot: Shot, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, shot.uri)) { decoder, info, _ ->
            val long = maxOf(info.size.width, info.size.height)
            if (long > maxSide) decoder.setTargetSampleSize(Integer.highestOneBit(long / maxSide).coerceAtLeast(1))
        }

    fun thumbnail(shot: Shot, side: Int): Bitmap = resolver.loadThumbnail(shot.uri, Size(side, side), null)

    private fun keepOriginal(id: Long, original: PixelBuffer, settings: Settings, second: PixelBuffer?) {
        originals.mkdirs()
        writeJpeg(original, File(originals, "$id.jpg"))
        val other = File(originals, "$id-2.jpg")
        if (second != null) writeJpeg(second, other) else other.delete()
        File(originals, "$id.txt").writeText(settings.encode())
    }

    private fun writeJpeg(image: PixelBuffer, file: File) = file.outputStream().use {
        if (!image.toBitmap().compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("JPEG encoding failed")
    }

    /** Sharp pixel art goes in PNG, which keeps every pixel; photographic looks in JPEG, which is far smaller. */
    private fun write(image: PixelBuffer, out: OutputStream, png: Boolean) {
        val ok = if (png) image.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)
        else image.toBitmap().compress(Bitmap.CompressFormat.JPEG, 94, out)
        if (!ok) throw IOException("Encoding failed")
    }

    private fun fileName(png: Boolean) = "tessera_" +
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(LocalDateTime.now()) + if (png) ".png" else ".jpg"

    companion object {
        const val PNG = "image/png"
        const val JPEG = "image/jpeg"
        val FOLDER = "${Environment.DIRECTORY_PICTURES}/Tessera"
        private val COLLECTION: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }
}
