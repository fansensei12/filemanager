package com.tabfiles

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors

/** Pemuat thumbnail gambar & video (cache memori + thread latar belakang). */
object Thumbs {
    private val cache = object : LruCache<String, Bitmap>(
        minOf((Runtime.getRuntime().maxMemory() / 8).toInt(), 48 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    private fun key(f: File, px: Int) = f.path + "|" + f.lastModified() + "|" + px

    fun get(f: File, px: Int): Bitmap? = cache.get(key(f, px))

    /** [wanted] dicek sebelum memproses agar baris yang sudah di-scroll lewat dilewati. */
    fun load(f: File, px: Int, video: Boolean, wanted: () -> Boolean, done: (Bitmap?) -> Unit) {
        pool.execute {
            if (!wanted()) return@execute
            val bmp = try { if (video) videoThumb(f, px) else imageThumb(f, px) } catch (e: Throwable) { null }
            if (bmp != null) cache.put(key(f, px), bmp)
            main.post { done(bmp) }
        }
    }

    /** Thumbnail persegi (JPEG) untuk halaman web berbagi. */
    fun jpegThumb(f: File, px: Int): ByteArray? {
        val b = (if (Media.isVideo(f)) videoThumb(f, px) else imageThumb(f, px)) ?: return null
        return toJpeg(b, 78)
    }

    /** Gambar diperkecil (tanpa dipotong) menjadi JPEG, untuk format yang tidak bisa dibuka browser (HEIC, dll). */
    fun fitJpeg(f: File, maxPx: Int): ByteArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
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
        val side = maxOf(b.width, b.height)
        if (side > maxPx) {
            val k = maxPx.toFloat() / side
            b = Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true)
        }
        return toJpeg(b, 85)
    }

    private fun toJpeg(b: Bitmap, quality: Int): ByteArray {
        val os = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, quality, os)
        return os.toByteArray()
    }

    private fun square(b: Bitmap, px: Int): Bitmap {
        val side = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        return if (side == px) sq else Bitmap.createScaledBitmap(sq, px, px, true)
    }

    private fun imageThumb(f: File, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        var b = BitmapFactory.decodeFile(f.path, o2) ?: return null
        val rot = try {
            when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90; 3 -> 180; 8 -> 270; else -> 0
            }
        } catch (e: Exception) { 0 }
        if (rot != 0) {
            val m = Matrix().apply { postRotate(rot.toFloat()) }
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        }
        return square(b, px)
    }

    private fun videoThumb(f: File, px: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            val b = r.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0) ?: return null
            return square(b, px)
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }
}
