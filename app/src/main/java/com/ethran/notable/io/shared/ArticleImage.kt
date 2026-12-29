package com.ethran.notable.io.shared

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.File

/** Wider ones are halved until they are not: the text is about this many pixels wide on the largest tablets. */
private const val MAX_WIDTH = 1600

/** Smaller ones are icons and tracking pixels. */
private const val MIN_SIDE = 48

private const val JPEG_QUALITY = 85

/** The image in [file] as a JPEG, as MuPDF reads fewer formats than Android. Null if it is none, or too small. */
internal fun articleImage(file: File): ByteArray? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth < MIN_SIDE || options.outHeight < MIN_SIDE) return null
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (options.outWidth / options.inSampleSize > MAX_WIDTH) options.inSampleSize *= 2
    val decoded = BitmapFactory.decodeFile(file.path, options) ?: return null
    // JPEG has no transparency, and would show it black.
    val opaque = createBitmap(decoded.width, decoded.height)
    try {
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(decoded, 0f, 0f, null)
        }
        return ByteArrayOutputStream().also { val _ = opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
    } finally {
        decoded.recycle()
        opaque.recycle()
    }
}
