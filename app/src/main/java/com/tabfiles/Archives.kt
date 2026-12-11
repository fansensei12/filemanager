package com.tabfiles

import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

object Archives {
    private val exts = listOf(".tar.gz", ".tar.bz2", ".tgz", ".tbz2", ".zip", ".apk", ".jar",
        ".7z", ".rar", ".tar", ".gz", ".bz2")

    fun isArchive(f: File) = exts.any { f.name.lowercase().endsWith(it) }

    fun baseName(f: File): String {
        val ext = exts.firstOrNull { f.name.lowercase().endsWith(it) } ?: return f.nameWithoutExtension
        return f.name.dropLast(ext.length).ifEmpty { "hasil" }
    }

    /** Folder tujuan = <nama arsip>, ditambah (2), (3)... jika sudah ada. */
    fun uniqueDest(f: File): File {
        val base = baseName(f)
        var d = File(f.parentFile, base)
        var i = 2
        while (d.exists()) { d = File(f.parentFile, "$base ($i)"); i++ }
        return d
    }

    private fun buf(f: File) = BufferedInputStream(f.inputStream())

    private fun save(dest: File, name: String, isDir: Boolean, copy: (OutputStream) -> Unit): Int {
        val clean = name.replace('\\', '/')
        val out = File(dest, clean)
        // Cegah zip-slip (path keluar dari folder tujuan)
        if (!out.canonicalPath.startsWith(dest.canonicalPath + File.separator)) return 0
        if (isDir) { out.mkdirs(); return 0 }
        out.parentFile?.mkdirs()
        out.outputStream().use { copy(it) }
        return 1
    }

    fun extract(f: File, dest: File): Int {
        val n = f.name.lowercase()
        dest.mkdirs()
        return when {
            n.endsWith(".zip") || n.endsWith(".apk") || n.endsWith(".jar") -> zip(f, dest)
            n.endsWith(".7z") -> sevenZ(f, dest)
            n.endsWith(".rar") -> rar(f, dest)
            n.endsWith(".tar.gz") || n.endsWith(".tgz") -> tar(GzipCompressorInputStream(buf(f)), dest)
            n.endsWith(".tar.bz2") || n.endsWith(".tbz2") -> tar(BZip2CompressorInputStream(buf(f)), dest)
            n.endsWith(".tar") -> tar(buf(f), dest)
            n.endsWith(".gz") -> single(GzipCompressorInputStream(buf(f)), dest, baseName(f))
            n.endsWith(".bz2") -> single(BZip2CompressorInputStream(buf(f)), dest, baseName(f))
            else -> 0
        }
    }

    private fun zip(f: File, dest: File): Int {
        var c = 0
        ZipFile(f).use { z ->
            for (e in z.entries) c += save(dest, e.name, e.isDirectory) { o -> z.getInputStream(e).use { it.copyTo(o) } }
        }
        return c
    }

    private fun sevenZ(f: File, dest: File): Int {
        var c = 0
        SevenZFile(f).use { s ->
            while (true) {
                val e = s.nextEntry ?: break
                c += save(dest, e.name, e.isDirectory) { o ->
                    val b = ByteArray(8192)
                    while (true) { val r = s.read(b); if (r < 0) break; o.write(b, 0, r) }
                }
            }
        }
        return c
    }

    private fun rar(f: File, dest: File): Int {
        var c = 0
        Archive(f).use { a ->
            var h = a.nextFileHeader()
            while (h != null) {
                val hh = h
                c += save(dest, hh.fileName, hh.isDirectory) { o -> a.extractFile(hh, o) }
                h = a.nextFileHeader()
            }
        }
        return c
    }

    private fun tar(input: InputStream, dest: File): Int {
        var c = 0
        TarArchiveInputStream(input).use { t ->
            while (true) {
                val e = t.nextTarEntry ?: break
                c += save(dest, e.name, e.isDirectory) { o -> t.copyTo(o) }
            }
        }
        return c
    }

    private fun single(input: InputStream, dest: File, name: String): Int =
        input.use { i -> save(dest, name, false) { o -> i.copyTo(o) } }
}
