// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.camera.core.ImageProxy
import io.github.abijitinu.tessera.engine.PixelBuffer
import java.nio.ByteOrder

/** Reads RGBA camera frames, reusing one buffer. The result is only valid until the next call. */
class FrameReader {
    private var pixels = IntArray(0)

    fun read(image: ImageProxy): PixelBuffer {
        val plane = image.planes[0]
        val width = image.width
        val height = image.height
        if (pixels.size < width * height) pixels = IntArray(width * height)
        val ints = plane.buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { rewind() }.asIntBuffer()
        val rowInts = plane.rowStride / 4
        for (y in 0 until height) {
            ints.position(y * rowInts)
            ints.get(pixels, y * width, width)
        }
        for (i in 0 until width * height) {
            // Little-endian RGBA bytes arrive as ABGR, so swap red and blue.
            val c = pixels[i]
            pixels[i] = (c and 0x00FF00) or ((c and 0xFF) shl 16) or ((c shr 16) and 0xFF) or (0xFF shl 24)
        }
        return PixelBuffer(width, height, pixels)
    }
}

/** Opens a photo at a sensible size, the right way up. */
fun decodePhoto(resolver: ContentResolver, uri: Uri): PixelBuffer {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val long = maxOf(info.size.width, info.size.height)
        if (long > MAX_PHOTO_SIDE) {
            val scale = MAX_PHOTO_SIDE.toFloat() / long
            decoder.setTargetSize(
                maxOf(1, (info.size.width * scale).toInt()),
                maxOf(1, (info.size.height * scale).toInt()),
            )
        }
    }
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return PixelBuffer(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() }
}

fun PixelBuffer.toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)

private const val MAX_PHOTO_SIDE = 1280

/**
 * Turns a JPEG still from the camera into pixels, upright, mirrored for the front camera like the
 * preview, and shrunk so its long side is at most [maxSide]. Decoding at a reduced sample size first
 * keeps a 50-megapixel sensor's picture within memory.
 */
fun decodeStill(jpeg: ByteArray, rotation: Int, mirror: Boolean, maxSide: Int): PixelBuffer {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    val decoded = android.graphics.BitmapFactory.decodeByteArray(
        jpeg, 0, jpeg.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: throw java.io.IOException("The camera's photo couldn't be read")
    val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
    val matrix = android.graphics.Matrix().apply {
        postScale(scale, scale)
        postRotate(rotation.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (upright !== decoded) decoded.recycle()
    val pixels = IntArray(upright.width * upright.height)
    upright.getPixels(pixels, 0, upright.width, 0, 0, upright.width, upright.height)
    return PixelBuffer(upright.width, upright.height, pixels).also { upright.recycle() }
}
