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
