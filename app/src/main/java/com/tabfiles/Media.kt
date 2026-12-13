package com.tabfiles

import android.webkit.MimeTypeMap
import java.io.File

/** Daftar format foto & video yang dikenali aplikasi. */
object Media {
    val imageExt = setOf("jpg", "jpeg", "jpe", "jfif", "png", "gif", "webp", "bmp", "heic", "heif",
        "avif", "ico", "wbmp", "svg", "tif", "tiff", "dng")
    val videoExt = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "3gp", "3g2", "flv",
        "mts", "m2ts", "wmv", "asf", "mpg", "mpeg", "ogv", "vob")

    val audioExt = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus")

    fun isImage(f: File) = f.extension.lowercase() in imageExt
    fun isVideo(f: File) = f.extension.lowercase() in videoExt

    fun mime(f: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
            ?: if (isVideo(f)) "video/*" else "image/*"
}

/** Daftar media yang sedang dibuka di penampil (dalam proses yang sama). */
object MediaSession {
    var items: List<File> = emptyList()
}
