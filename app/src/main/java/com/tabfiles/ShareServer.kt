package com.tabfiles

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.webkit.MimeTypeMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Alamat IPv4 lokal (Wi-Fi / hotspot / tethering) perangkat ini. */
object NetUtil {
    fun ipv4Addresses(): List<String> {
        val res = mutableListOf<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) {
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        val h = a.hostAddress
                        if (h != null) res.add(h)
                    }
                }
            }
        } catch (e: Exception) { }
        return res
    }
}

/** Pemegang server aktif (satu per proses). */
object ShareHost {
    @Volatile var server: HttpFileServer? = null
    val running: Boolean get() = server != null

    /** Mengembalikan pesan galat, atau null jika berhasil. */
    fun start(ctx: Context, root: File, password: String?, write: Boolean): String? {
        stop()
        val prefs = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
        val s = HttpFileServer(root, password, write) { f -> isBlocked(prefs, root, f) }
        return try { s.start(); server = s; null } catch (e: Exception) { e.message ?: "tidak diketahui" }
    }

    fun stop() {
        server?.stop()
        server = null
    }

    /** Item terkunci (PIN) dan file tersembunyi (sesuai pengaturan) tidak ditampilkan lewat jaringan. */
    private fun isBlocked(prefs: SharedPreferences, root: File, f: File): Boolean {
        val locked = prefs.getStringSet("locked", emptySet()) ?: emptySet()
        if (locked.any { f.path == it || f.path.startsWith("$it/") }) return true
        if (!prefs.getBoolean("showHidden", false)) {
            val rel = f.path.removePrefix(root.path)
            if (rel.split('/').any { it.isNotEmpty() && it.startsWith(".") }) return true
        }
        return false
    }
}

/** Server HTTP sederhana: jelajah folder, unduh (dengan Range), unduh ZIP, dan (opsional) unggah/hapus/folder baru. */
class HttpFileServer(
    val root: File,
    val password: String?,
    val allowWrite: Boolean,
    private val blocked: (File) -> Boolean
) {
    var port = 0
        private set
    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var stopped = false
    private val rootAbs: String = root.toPath().normalize().toFile().path
    private val rootCanon: String = try { root.canonicalPath } catch (e: IOException) { rootAbs }
    private val fails = ConcurrentHashMap<String, Int>()
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    private class Req(val method: String, val path: String, val query: Map<String, String>,
                      val headers: Map<String, String>, val ip: String)

    fun start() {
        var lastErr: Exception? = null
        for (p in 8080..8099) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(p))
                ss = s; port = p
                break
            } catch (e: Exception) { lastErr = e }
        }
        val s = ss ?: throw (lastErr ?: IOException("Port 8080-8099 tidak tersedia"))
        pool.execute {
            while (!stopped) {
                try {
                    val c = s.accept()
                    pool.execute { handle(c) }
                } catch (e: Exception) { if (stopped) break }
            }
        }
    }

    fun stop() {
        stopped = true
        try { ss?.close() } catch (e: Exception) { }
        pool.shutdownNow()
    }

    // ---------------- Koneksi ----------------

    private fun handle(c: Socket) {
        try {
            c.soTimeout = 60000
            val input = BufferedInputStream(c.getInputStream(), 16384)
            val out = BufferedOutputStream(c.getOutputStream(), 16384)
            val req = readRequest(input, c.inetAddress?.hostAddress ?: "?") ?: return
            route(req, input, out)
            out.flush()
        } catch (e: Exception) {
        } finally {
            try { c.close() } catch (e: Exception) { }
        }
    }

    private fun readRequest(input: InputStream, ip: String): Req? {
        val sb = ByteArrayOutputStream()
        var last4 = 0
        var complete = false
        while (sb.size() < 16384) {
            val b = input.read()
            if (b < 0) return null
            sb.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) { complete = true; break }
        }
        if (!complete) return null
        val lines = sb.toString("ISO-8859-1").split("\r\n")
        val first = lines[0].split(" ")
        if (first.size < 3) return null
        val target = first[1]
        val q = target.indexOf('?')
        val rawPath = if (q >= 0) target.substring(0, q) else target
        val rawQuery = if (q >= 0) target.substring(q + 1) else ""
        val query = HashMap<String, String>()
        for (kv in rawQuery.split('&')) {
            if (kv.isEmpty()) continue
            val e = kv.indexOf('=')
            val k = if (e >= 0) kv.substring(0, e) else kv
            val v = if (e >= 0) kv.substring(e + 1) else ""
            query[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
        }
        return Req(first[0].uppercase(), URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8"), query, headers, ip)
    }

    // ---------------- Routing & keamanan ----------------

    private fun authorized(r: Req): Boolean {
        val pw = password ?: return true
        val h = r.headers["authorization"] ?: return false
        if (!h.startsWith("Basic ", ignoreCase = true)) return false
        val decoded = try {
            String(Base64.decode(h.substring(6).trim(), Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) { return false }
        val given = decoded.substringAfter(':', "")
        return MessageDigest.isEqual(given.toByteArray(), pw.toByteArray())
    }

    private fun route(r: Req, input: InputStream, out: OutputStream) {
        if (r.path == "/favicon.ico") { sendBytes(out, 404, "text/plain", "Not found".toByteArray()); return }
        val now = System.currentTimeMillis()
        if (now < (blockedUntil[r.ip] ?: 0L)) {
            sendBytes(out, 429, "text/plain; charset=utf-8", "Terlalu banyak percobaan. Coba lagi nanti.".toByteArray()); return
        }
        if (!authorized(r)) {
            if (r.headers.containsKey("authorization")) {
                val n = (fails[r.ip] ?: 0) + 1
                if (n >= 10) { fails.remove(r.ip); blockedUntil[r.ip] = now + 60000L } else fails[r.ip] = n
            }
            sendBytes(out, 401, "text/plain; charset=utf-8", "Perlu kata sandi".toByteArray(),
                mapOf("WWW-Authenticate" to "Basic realm=\"TABFile\", charset=\"UTF-8\""))
            return
        }
        fails.remove(r.ip)
        val rel = r.query["p"] ?: ""
        when {
            r.method == "GET" && (r.path == "/" || r.path == "/browse") -> browse(out, rel)
            r.method == "GET" && r.path == "/dl" -> download(r, out, rel)
            r.method == "GET" && r.path == "/zip" -> zip(out, rel)
            r.method == "PUT" && r.path == "/up" -> if (writeOk(r, out)) upload(r, input, out, rel)
            r.method == "POST" && r.path == "/mkdir" -> if (writeOk(r, out)) mkdir(r, out, rel)
            r.method == "POST" && r.path == "/del" -> if (writeOk(r, out)) delete(out, rel)
            else -> sendBytes(out, 404, "text/plain; charset=utf-8", "Tidak ditemukan".toByteArray())
        }
    }

    /** Operasi tulis: harus diizinkan + header X-TabFile (mencegah serangan CSRF dari situs lain). */
    private fun writeOk(r: Req, out: OutputStream): Boolean {
        if (!allowWrite) { sendJson(out, 403, false, "Mode unggah/hapus tidak diaktifkan di perangkat"); return false }
        if (r.headers["x-tabfile"] != "1") { sendJson(out, 403, false, "Permintaan tidak valid"); return false }
        return true
    }

    private fun resolve(rel: String): File? {
        return try {
            val clean = rel.trim('/')
            val f = if (clean.isEmpty()) root else File(root, clean)
            val norm = f.toPath().normalize().toFile()
            if (norm.path != rootAbs && !norm.path.startsWith(rootAbs + File.separator)) return null
            val canon = norm.canonicalPath
            if (canon != rootCanon && !canon.startsWith(rootCanon + File.separator)) return null
            if (norm.path != rootAbs && blocked(norm)) return null
            norm
        } catch (e: Exception) { null }
    }

    private fun relOf(f: File) = f.path.removePrefix(rootAbs).trim('/')

    // ---------------- Respons ----------------

    private fun reason(s: Int) = when (s) {
        200 -> "OK"; 206 -> "Partial Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"
        403 -> "Forbidden"; 404 -> "Not Found"; 416 -> "Range Not Satisfiable"; 429 -> "Too Many Requests"
        else -> "Error"
    }

    private fun sendHeaders(out: OutputStream, status: Int, headers: Map<String, String>) {
        val sb = StringBuilder("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
        for ((k, v) in headers) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun sendBytes(out: OutputStream, status: Int, type: String, body: ByteArray,
                          extra: Map<String, String> = emptyMap()) {
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = type
        h["Content-Length"] = body.size.toString()
        h["Connection"] = "close"
        h["Cache-Control"] = "no-store"
        h["X-Content-Type-Options"] = "nosniff"
        h.putAll(extra)
        sendHeaders(out, status, h)
        out.write(body)
    }

    private fun sendJson(out: OutputStream, status: Int, ok: Boolean, msg: String) {
        val body = "{\"ok\":" + ok + ",\"msg\":" + jsStr(msg) + "}"
        sendBytes(out, status, "application/json; charset=utf-8", body.toByteArray())
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun jsStr(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '<' -> sb.append("\\u003c")
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private fun mimeOf(f: File) = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    private fun disposition(name: String, inline: Boolean): String {
        val ascii = name.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
        return (if (inline) "inline" else "attachment") + "; filename=\"" + ascii + "\"; filename*=UTF-8''" + enc(name)
    }

    private fun fmtSize(n: Long): String {
        val kb = 1024.0
        return when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", n / kb)
            n < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", n / (kb * kb))
            else -> String.format(Locale.US, "%.2f GB", n / (kb * kb * kb))
        }
    }

    private fun icon(f: File): String {
        if (f.isDirectory) return "\uD83D\uDCC1"
        val e = f.extension.lowercase()
        return when {
            Media.isImage(f) -> "\uD83D\uDDBC"
            Media.isVideo(f) -> "\uD83C\uDFAC"
            e in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus") -> "\uD83C\uDFB5"
            e in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "apk") -> "\uD83D\uDCE6"
            else -> "\uD83D\uDCC4"
        }
    }

    // ---------------- Halaman daftar ----------------

    private fun browse(out: OutputStream, relIn: String) {
        val dir = resolve(relIn)
        if (dir == null || !dir.isDirectory) {
            sendBytes(out, 404, "text/html; charset=utf-8", page("Tidak ditemukan", "", "<p>Folder tidak ditemukan.</p>").toByteArray()); return
        }
        val rel = relOf(dir)
        val list = (dir.listFiles() ?: emptyArray()).filter { !blocked(it) }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        val rows = StringBuilder()
        for (f in list) {
            val childRel = relOf(f)
            val isDir = f.isDirectory
            val href = if (isDir) "/?p=" + enc(childRel) else "/dl?p=" + enc(childRel) + "&inline=1"
            val actions = StringBuilder()
            if (isDir) actions.append("<a href=\"/zip?p=").append(esc(enc(childRel))).append("\">ZIP</a>")
            else actions.append("<a href=\"/dl?p=").append(esc(enc(childRel))).append("\">Unduh</a>")
            if (allowWrite) {
                actions.append(" &nbsp; <a href=\"#\" class=\"danger\" data-p=\"").append(esc(childRel))
                    .append("\" data-n=\"").append(esc(f.name)).append("\" onclick=\"del(this);return false\">Hapus</a>")
            }
            rows.append("<tr><td class=\"ic\">").append(icon(f)).append("</td><td class=\"nm\"><a href=\"")
                .append(esc(href)).append("\">").append(esc(f.name)).append("</a></td><td class=\"sz\">")
                .append(if (isDir) "" else fmtSize(f.length())).append("</td><td class=\"dt\">")
                .append(sdf.format(Date(f.lastModified()))).append("</td><td class=\"ac\">")
                .append(actions).append("</td></tr>")
        }
        val crumbs = StringBuilder("<a href=\"/\">Beranda</a>")
        var acc = ""
        for (seg in rel.split('/').filter { it.isNotEmpty() }) {
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            crumbs.append(" / <a href=\"/?p=").append(esc(enc(acc))).append("\">").append(esc(seg)).append("</a>")
        }
        val tools = StringBuilder()
        tools.append("<a class=\"btn\" href=\"/zip?p=").append(esc(enc(rel))).append("\">Unduh folder (ZIP)</a>")
        var writeUi = ""
        if (allowWrite) {
            tools.append("<label class=\"btn\">Unggah file<input type=\"file\" multiple hidden onchange=\"uploadFiles(this.files)\"></label>")
            tools.append("<button class=\"btn\" onclick=\"mkdir()\">Folder baru</button>")
            writeUi = "<div id=\"drop\" class=\"drop\">Seret file ke sini untuk mengunggah</div><div id=\"prog\" class=\"mut\"></div>"
        }
        val body = "<nav class=\"crumbs\">" + crumbs + "</nav><div class=\"tools\">" + tools + "</div>" + writeUi +
            "<table>" + (if (list.isEmpty()) "<tr><td class=\"mut\">Folder kosong</td></tr>" else rows.toString()) + "</table>"
        val script = "var CAN_WRITE = " + allowWrite + "; var CUR = " + jsStr(rel) + ";"
        sendBytes(out, 200, "text/html; charset=utf-8", page(if (rel.isEmpty()) "Beranda" else rel, script, body).toByteArray())
    }

    private fun page(title: String, script: String, body: String): String = """<!doctype html>
<html lang="id"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TABFile - ${esc(title)}</title>
<style>
:root{--bg:#f5f7fa;--card:#fff;--fg:#1b2430;--mut:#5f6b7a;--line:#e3e8ef;--acc:#2f80ed;--head:#1f3a5f}
@media(prefers-color-scheme:dark){:root{--bg:#10151c;--card:#18202a;--fg:#e6ebf2;--mut:#93a0b2;--line:#263040;--acc:#5a9bff;--head:#0f2342}}
*{box-sizing:border-box}body{margin:0;font:15px/1.4 system-ui,sans-serif;background:var(--bg);color:var(--fg)}
header{background:var(--head);color:#fff;padding:14px 20px}.brand{font-size:20px;font-weight:700}.sub{font-size:11px;opacity:.75}
main{max-width:980px;margin:0 auto;padding:16px}.crumbs{margin:4px 0 12px;word-break:break-all}
a{color:var(--acc);text-decoration:none}a:hover{text-decoration:underline}
.tools{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:12px}
.btn{background:var(--card);border:1px solid var(--line);color:var(--fg);padding:8px 12px;border-radius:8px;cursor:pointer;font:inherit}
.drop{border:2px dashed var(--line);border-radius:10px;padding:18px;text-align:center;color:var(--mut);margin-bottom:8px}
.drop.on{border-color:var(--acc);color:var(--acc)}.mut{color:var(--mut);margin-bottom:8px}
table{width:100%;border-collapse:collapse;background:var(--card);border-radius:10px;overflow:hidden}
td{padding:10px 8px;border-bottom:1px solid var(--line);vertical-align:middle}
.ic{width:34px;font-size:20px;text-align:center}.nm{word-break:break-all}
.sz,.dt{color:var(--mut);white-space:nowrap;font-size:13px}.ac{white-space:nowrap;text-align:right;font-size:13px}
.danger{color:#e4572e}@media(max-width:640px){.dt{display:none}}
</style></head><body>
<header><div class="brand">TABFile</div><div class="sub">by NOOR IRFAN</div></header>
<main>$body</main>
<script>
$script
function enc(s){return encodeURIComponent(s);}
function reload(){location.reload();}
function uploadFiles(files){
  if(!CAN_WRITE){alert('Unggah tidak diizinkan');return;}
  var list=Array.prototype.slice.call(files);var i=0;var box=document.getElementById('prog');
  function next(){
    if(i>=list.length){box.textContent='Selesai';setTimeout(reload,600);return;}
    var f=list[i];var x=new XMLHttpRequest();
    x.open('PUT','/up?p='+enc(CUR)+'&name='+enc(f.name));
    x.setRequestHeader('X-TabFile','1');
    x.upload.onprogress=function(e){if(e.lengthComputable){box.textContent='Mengunggah '+(i+1)+'/'+list.length+' '+f.name+' '+Math.round(e.loaded*100/e.total)+'%';}};
    x.onload=function(){if(x.status!==200){box.textContent='Gagal: '+f.name+' ('+x.status+')';}i++;next();};
    x.onerror=function(){box.textContent='Koneksi terputus';};
    x.send(f);
  }
  next();
}
function post(url){
  var x=new XMLHttpRequest();x.open('POST',url);x.setRequestHeader('X-TabFile','1');
  x.onload=function(){if(x.status===200){reload();}else{alert('Gagal: '+x.responseText);}};x.send();
}
function mkdir(){var n=prompt('Nama folder baru');if(!n)return;post('/mkdir?p='+enc(CUR)+'&name='+enc(n));}
function del(el){var n=el.getAttribute('data-n');if(!confirm('Hapus "'+n+'"?'))return;post('/del?p='+enc(el.getAttribute('data-p')));}
var d=document.getElementById('drop');
if(d){
  d.addEventListener('dragover',function(e){e.preventDefault();d.className='drop on';});
  d.addEventListener('dragleave',function(){d.className='drop';});
  d.addEventListener('drop',function(e){e.preventDefault();d.className='drop';uploadFiles(e.dataTransfer.files);});
}
</script></body></html>"""

    // ---------------- Unduh ----------------

    private fun download(r: Req, out: OutputStream, rel: String) {
        val f = resolve(rel)
        if (f == null || !f.isFile) { sendBytes(out, 404, "text/plain; charset=utf-8", "File tidak ditemukan".toByteArray()); return }
        val len = f.length()
        var start = 0L
        var end = len - 1
        var status = 200
        val range = r.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.substring(6).split(",")[0].trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val a = spec.substring(0, dash)
                val b = spec.substring(dash + 1)
                if (a.isEmpty()) {
                    val n = b.toLongOrNull()
                    if (n != null) start = maxOf(0L, len - n)
                } else {
                    start = a.toLongOrNull() ?: 0L
                    if (b.isNotEmpty()) end = minOf(b.toLongOrNull() ?: end, len - 1)
                }
                if (start > end || start >= len) {
                    sendBytes(out, 416, "text/plain", ByteArray(0), mapOf("Content-Range" to "bytes */$len")); return
                }
                status = 206
            }
        }
        val mime = mimeOf(f)
        // Hanya tipe aman yang boleh dibuka langsung di browser; HTML/SVG/JS selalu diunduh.
        val safeInline = mime.startsWith("image/") && mime != "image/svg+xml" || mime.startsWith("video/") ||
            mime.startsWith("audio/") || mime == "application/pdf" || mime == "text/plain"
        val inline = r.query["inline"] == "1" && safeInline
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = mime
        h["Content-Length"] = (end - start + 1).toString()
        h["Accept-Ranges"] = "bytes"
        h["Content-Disposition"] = disposition(f.name, inline)
        h["X-Content-Type-Options"] = "nosniff"
        h["Connection"] = "close"
        if (status == 206) h["Content-Range"] = "bytes $start-$end/$len"
        sendHeaders(out, status, h)
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(65536)
            var left = end - start + 1
            while (left > 0) {
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    private fun zip(out: OutputStream, rel: String) {
        val dir = resolve(rel)
        if (dir == null || !dir.isDirectory) { sendBytes(out, 404, "text/plain; charset=utf-8", "Folder tidak ditemukan".toByteArray()); return }
        val name = (if (dir.path == rootAbs) "TABFile" else dir.name) + ".zip"
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = "application/zip"
        h["Content-Disposition"] = disposition(name, false)
        h["Connection"] = "close"
        sendHeaders(out, 200, h)
        val z = ZipOutputStream(out)
        for (f in dir.walkTopDown().onEnter { it.path == dir.path || !blocked(it) }) {
            if (f.path == dir.path || blocked(f)) continue
            val entry = f.relativeTo(dir).path.replace('\\', '/')
            try {
                if (f.isDirectory) { z.putNextEntry(ZipEntry("$entry/")); z.closeEntry() }
                else { z.putNextEntry(ZipEntry(entry)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            } catch (e: IOException) { }
        }
        z.finish()
    }

    // ---------------- Tulis (unggah / folder baru / hapus) ----------------

    private fun uniqueFile(dir: File, name: String): File {
        var t = File(dir, name)
        if (!t.exists()) return t
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (t.exists()) { t = File(dir, "$base ($i)$ext"); i++ }
        return t
    }

    private fun safeName(n: String?): String? {
        val s = (n ?: return null).replace('\\', '/').substringAfterLast('/').trim()
        return if (s.isEmpty() || s == "." || s == "..") null else s
    }

    private fun upload(r: Req, input: InputStream, out: OutputStream, rel: String) {
        val dir = resolve(rel)
        val name = safeName(r.query["name"])
        val len = r.headers["content-length"]?.toLongOrNull()
        if (dir == null || !dir.isDirectory || name == null || len == null || len < 0) {
            sendJson(out, 400, false, "Permintaan tidak valid"); return
        }
        if ((r.headers["expect"] ?: "").contains("100-continue", ignoreCase = true)) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); out.flush()
        }
        val target = uniqueFile(dir, name)
        try {
            FileOutputStream(target).use { fos ->
                val buf = ByteArray(65536)
                var left = len
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw EOFException()
                    fos.write(buf, 0, n)
                    left -= n
                }
            }
        } catch (e: Exception) {
            target.delete()
            sendJson(out, 500, false, "Gagal menyimpan: " + (e.message ?: e.javaClass.simpleName)); return
        }
        sendJson(out, 200, true, target.name)
    }

    private fun mkdir(r: Req, out: OutputStream, rel: String) {
        val dir = resolve(rel)
        val name = safeName(r.query["name"])
        if (dir == null || !dir.isDirectory || name == null) { sendJson(out, 400, false, "Permintaan tidak valid"); return }
        val t = File(dir, name)
        if (t.exists()) { sendJson(out, 400, false, "Sudah ada"); return }
        if (t.mkdirs()) sendJson(out, 200, true, name) else sendJson(out, 500, false, "Gagal membuat folder")
    }

    private fun delete(out: OutputStream, rel: String) {
        val f = resolve(rel)
        if (f == null || f.path == rootAbs || !f.exists()) { sendJson(out, 404, false, "Tidak ditemukan"); return }
        if (f.deleteRecursively()) sendJson(out, 200, true, "Dihapus") else sendJson(out, 500, false, "Gagal menghapus")
    }
}
