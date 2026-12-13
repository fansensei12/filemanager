package com.tabfiles

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/** Memuat gambar ukuran penuh (diperkecil bila terlalu besar) untuk penampil. */
object ImageLoader {
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun loadImage(f: File, maxPx: Int, wanted: () -> Boolean, done: (Drawable?) -> Unit) {
        pool.execute {
            if (!wanted()) return@execute
            val d = try { decode(f, maxPx) } catch (e: Throwable) { null }
            main.post { done(d) }
        }
    }

    fun loadVideoFrame(f: File, maxPx: Int, wanted: () -> Boolean, done: (Drawable?) -> Unit) {
        pool.execute {
            if (!wanted()) return@execute
            val d = try { videoFrame(f, maxPx) } catch (e: Throwable) { null }
            main.post { done(d) }
        }
    }

    private fun decode(f: File, maxPx: Int): Drawable? {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                // ImageDecoder: JPEG/PNG/WebP/GIF (termasuk animasi)/BMP/HEIF/AVIF (sesuai versi Android)
                return ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { decoder, info, _ ->
                    val side = maxOf(info.size.width, info.size.height)
                    val s = (side + maxPx - 1) / maxPx
                    if (s > 1) decoder.setTargetSampleSize(s)
                }
            } catch (e: Throwable) { /* coba cara lama */ }
        }
        return legacy(f, maxPx)
    }

    private fun legacy(f: File, maxPx: Int): Drawable? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / s > maxPx) s *= 2
        var b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val rot = try {
            when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90; 3 -> 180; 8 -> 270; else -> 0
            }
        } catch (e: Exception) { 0 }
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        }
        return BitmapDrawable(Resources.getSystem(), b)
    }

    private fun videoFrame(f: File, maxPx: Int): Drawable? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            var b = r.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0) ?: return null
            val side = maxOf(b.width, b.height)
            if (side > maxPx) {
                val k = maxPx.toFloat() / side
                b = Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
            }
            return BitmapDrawable(Resources.getSystem(), b)
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }
}
