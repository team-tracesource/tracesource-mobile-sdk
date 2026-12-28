package co.tracesource.sdk.tracesight.picture

import co.tracesource.sdk.InternalTraceSourceApi
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

@InternalTraceSourceApi
public actual fun readUpright(photo: RawPhoto, size: PhotoSize): Pixels? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(photo.bytes, 0, photo.bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    // Halved while reading as long as it stays larger than needed, so a big photo fits in memory.
    val options = BitmapFactory.Options().apply {
        inSampleSize = generateSequence(1) { it * 2 }.takeWhile { minOf(bounds.outWidth, bounds.outHeight) / it >= maxOf(size.width, size.height) }.lastOrNull() ?: 1
    }
    val read = BitmapFactory.decodeByteArray(photo.bytes, 0, photo.bytes.size, options) ?: return null
    return try { read.upright(photo.turn ?: turnIn(photo.bytes), size) } finally { read.recycle() }
}

private fun turnIn(bytes: ByteArray) =
    try { ExifInterface(ByteArrayInputStream(bytes)).rotationDegrees } catch (_: java.io.IOException) { 0 }

/** Turned clockwise by [turn], cut to the middle and scaled to [size]. */
@InternalTraceSourceApi
public fun Bitmap.upright(turn: Int, size: PhotoSize): Pixels {
    val isSideways = turn % 180 != 0
    val middle = PhotoSize(if (isSideways) height else width, if (isSideways) width else height).middleFor(size)
    val place = Matrix().apply {
        postTranslate(-width / 2f, -height / 2f)
        postRotate(turn.toFloat())
        postScale(size.width.toFloat() / middle.width, size.height.toFloat() / middle.height)
        postTranslate(size.width / 2f, size.height / 2f)
    }
    val drawn = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    try {
        Canvas(drawn).drawBitmap(this, place, Paint(Paint.FILTER_BITMAP_FLAG))
        return ByteArray(size.width * size.height * 4).also { drawn.copyPixelsToBuffer(ByteBuffer.wrap(it)) }.let { Pixels(it, size.width, size.height) }
    } finally { drawn.recycle() }
}

@InternalTraceSourceApi
public actual fun writeJpeg(pixels: Pixels, quality: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
    try {
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels.data))
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    } finally { bitmap.recycle() }
}
