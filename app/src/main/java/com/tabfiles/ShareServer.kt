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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Satu alamat jaringan lokal perangkat ini. */
class Endpoint(val iface: String, val label: String, val ip: String)

object NetUtil {
    private fun labelFor(name: String): String? = when {
        name.startsWith("wlan") -> "Wi-Fi / Hotspot"
        name.startsWith("swlan") || name.startsWith("softap") || name.startsWith("ap") -> "Hotspot"
        name.startsWith("p2p") -> "Wi-Fi Direct"
        name.startsWith("rndis") || name.startsWith("usb") -> "USB tethering"
        name.startsWith("eth") || name.startsWith("en") -> "Ethernet"
        name.startsWith("bt-pan") || name.startsWith("bnep") -> "Bluetooth tethering"
        else -> null
    }

    // Antarmuka data seluler / VPN / virtual: bukan jaringan lokal yang bisa dijangkau perangkat lain
    private fun isMobileOrVirtual(name: String) = listOf("rmnet", "ccmni", "pdp", "ppp", "tun", "dummy",
        "v4-", "clat", "ifb", "sit", "ip6", "lo", "tap", "wg").any { name.startsWith(it) }

    private fun order(label: String) = when (label) {
        "Wi-Fi / Hotspot" -> 0; "Hotspot" -> 1; "Ethernet" -> 2; "USB tethering" -> 3; else -> 4
    }

    /** Alamat jaringan lokal. Data seluler (mis. 10.x dari rmnet) sengaja tidak ditampilkan. */
    fun endpoints(): List<Endpoint> {
        val known = mutableListOf<Endpoint>()
        val other = mutableListOf<Endpoint>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                val name = ni.name.lowercase()
                for (a in ni.inetAddresses) {
                    if (a !is Inet4Address || a.isLoopbackAddress || !a.isSiteLocalAddress) continue
                    val ip = a.hostAddress ?: continue
                    val label = labelFor(name)
                    if (label != null) known.add(Endpoint(ni.name, label, ip))
                    else if (!isMobileOrVirtual(name)) other.add(Endpoint(ni.name, "Jaringan (" + ni.name + ")", ip))
                }
            }
        } catch (e: Exception) { }
        return (if (known.isNotEmpty()) known else other).sortedBy { order(it.label) }
    }

    fun ipv4Addresses(): List<String> = endpoints().map { it.ip }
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

/** Server HTTP: jelajah folder, pratinjau gambar/video, unduh (Range), ZIP, dan (opsional) unggah/hapus/folder baru. */
class HttpFileServer(
    val root: File,
    val password: String?,
    val allowWrite: Boolean,
    private val blocked: (File) -> Boolean
) {
    var port = 0
        private set
    val bytesOut = AtomicLong()
    val bytesIn = AtomicLong()
    private val clients = ConcurrentHashMap<String, Long>()
    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val thumbSem = Semaphore(3)
    @Volatile private var stopped = false
    private val rootAbs: String = root.toPath().normalize().toFile().path
    private val rootCanon: String = try { root.canonicalPath } catch (e: IOException) { rootAbs }
    private val fails = ConcurrentHashMap<String, Int>()
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    private class Req(val method: String, val path: String, val query: Map<String, String>,
                      val headers: Map<String, String>, val ip: String)

    fun activeClients(): Int {
        val cut = System.currentTimeMillis() - 300000L
        return clients.values.count { it > cut }
    }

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
        val srv = ss ?: throw (lastErr ?: IOException("Port 8080-8099 tidak tersedia"))
        pool.execute {
            while (!stopped) {
                try {
                    val c = srv.accept()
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
        clients[r.ip] = now
        val rel = r.query["p"] ?: ""
        when {
            r.method == "GET" && (r.path == "/" || r.path == "/browse") -> browse(out, rel)
            r.method == "GET" && r.path == "/dl" -> download(r, out, rel)
            r.method == "GET" && r.path == "/thumb" -> thumb(r, out, rel)
            r.method == "GET" && r.path == "/view" -> view(r, out, rel)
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
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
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

    private fun kindOf(f: File): String {
        if (f.isDirectory) return "dir"
        val e = f.extension.lowercase()
        return when {
            Media.isImage(f) -> "img"
            Media.isVideo(f) -> "vid"
            e in Media.audioExt -> "aud"
            e == "pdf" -> "pdf"
            e in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "apk") -> "arc"
            e in setOf("txt", "md", "log", "json", "xml", "csv", "html", "css", "js", "kt", "java", "py", "sh") -> "txt"
            else -> "oth"
        }
    }

    // ---------------- Halaman daftar ----------------

    private fun browse(out: OutputStream, relIn: String) {
        val dir = resolve(relIn)
        if (dir == null || !dir.isDirectory) {
            sendBytes(out, 404, "text/html; charset=utf-8",
                page("Tidak ditemukan", "", "<p>Folder tidak ditemukan.</p>").toByteArray()); return
        }
        val rel = relOf(dir)
        val list = (dir.listFiles() ?: emptyArray()).filter { !blocked(it) }
        val items = StringBuilder("[")
        list.forEachIndexed { i, f ->
            if (i > 0) items.append(',')
            items.append("{\"n\":").append(jsStr(f.name))
                .append(",\"p\":").append(jsStr(relOf(f)))
                .append(",\"d\":").append(f.isDirectory)
                .append(",\"s\":").append(if (f.isDirectory) 0L else f.length())
                .append(",\"t\":").append(f.lastModified())
                .append(",\"k\":").append(jsStr(kindOf(f))).append('}')
        }
        items.append(']')
        val script = "var CAN_WRITE = " + allowWrite + "; var CUR = " + jsStr(rel) + "; var ROOT = \"Beranda\"; var ITEMS = " + items + ";\n" + APP_JS
        sendBytes(out, 200, "text/html; charset=utf-8", page(if (rel.isEmpty()) "Beranda" else rel, script, SKELETON).toByteArray())
    }

    private fun page(title: String, script: String, body: String): String = """<!doctype html>
<html lang="id"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TABFile - ${esc(title)}</title>
<style>
:root{--bg:#f3f5f9;--card:#fff;--fg:#1b2430;--mut:#5f6b7a;--line:#e3e8ef;--acc:#2f80ed;--head:#1f3a5f;--hov:#eef4ff;--thbg:#eaeff6}
@media(prefers-color-scheme:dark){:root{--bg:#0f141b;--card:#171f29;--fg:#e6ebf2;--mut:#93a0b2;--line:#263040;--acc:#5a9bff;--head:#0f2342;--hov:#1d2a3b;--thbg:#202b3a}}
*{box-sizing:border-box}[hidden]{display:none!important}
body{margin:0;font:15px/1.45 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--fg)}
header{background:var(--head);color:#fff;padding:12px 24px;display:flex;align-items:center;gap:12px;box-shadow:0 2px 6px rgba(0,0,0,.2)}
.lg{font-size:26px}.brand{font-size:19px;font-weight:700;line-height:1.1}.sub{font-size:11px;opacity:.75}
main{max-width:1280px;margin:0 auto;padding:18px 24px 40px}
.bar{display:flex;flex-wrap:wrap;gap:12px;align-items:center;justify-content:space-between;margin-bottom:14px}
.crumbs{font-size:15px;word-break:break-all}.crumbs span{color:var(--mut);margin:0 2px}
a{color:var(--acc);text-decoration:none}a:hover{text-decoration:underline}
.ctl{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
input[type=search],select{background:var(--card);color:var(--fg);border:1px solid var(--line);border-radius:8px;padding:8px 10px;font:inherit}
input[type=search]{min-width:200px}
.btn{background:var(--card);border:1px solid var(--line);color:var(--fg);padding:8px 12px;border-radius:8px;cursor:pointer;font:inherit;display:inline-block}
.btn:hover{background:var(--hov);text-decoration:none}
.seg{display:inline-flex;border:1px solid var(--line);border-radius:8px;overflow:hidden}
.seg button{background:var(--card);color:var(--fg);border:0;padding:8px 12px;cursor:pointer;font:inherit}.seg button.on{background:var(--acc);color:#fff}
.drop{border:2px dashed var(--line);border-radius:12px;padding:16px;text-align:center;color:var(--mut);margin-bottom:10px}
.drop.on{border-color:var(--acc);color:var(--acc);background:var(--hov)}.mut{color:var(--mut)}.c{text-align:center;margin:14px 0}
.list{background:var(--card);border:1px solid var(--line);border-radius:12px;overflow:hidden}
.lh,.row{display:grid;grid-template-columns:52px 1fr 110px 160px 130px;align-items:center;gap:8px;padding:8px 14px}
.lh{font-size:12px;color:var(--mut);background:var(--thbg);text-transform:uppercase;letter-spacing:.04em}
.row{border-top:1px solid var(--line);cursor:pointer}.row:hover{background:var(--hov)}
.nm{word-break:break-all;color:var(--fg);font-weight:500}.c-sz,.c-dt{color:var(--mut);font-size:13px}.c-ac{text-align:right;font-size:13px;white-space:nowrap}
.danger{color:#e4572e}
.th{position:relative;background:var(--thbg);display:flex;align-items:center;justify-content:center;overflow:hidden}
.th.s{width:40px;height:40px;border-radius:8px;font-size:20px}
.th.g{aspect-ratio:1/1;font-size:54px}
.th img{position:absolute;left:0;top:0;width:100%;height:100%;object-fit:cover}
.pl{position:absolute;right:8px;bottom:8px;background:rgba(0,0,0,.6);color:#fff;border-radius:50%;width:30px;height:30px;line-height:30px;text-align:center;font-size:13px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(180px,1fr));gap:14px}
.card{display:block;background:var(--card);border:1px solid var(--line);border-radius:12px;overflow:hidden;color:var(--fg);cursor:pointer}
.card:hover{box-shadow:0 4px 14px rgba(0,0,0,.18);text-decoration:none;transform:translateY(-1px)}
.cn{padding:8px 10px 0;font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.cm{padding:0 10px 8px;font-size:12px;color:var(--mut)}
.lb{position:fixed;inset:0;background:rgba(5,8,12,.94);z-index:50;display:flex;flex-direction:column}
.lbt{display:flex;gap:12px;align-items:center;padding:10px 16px;color:#fff;background:rgba(0,0,0,.4)}
.lbt #lbTitle{flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-weight:600}.lbt .btn{background:rgba(255,255,255,.12);border-color:transparent;color:#fff}
.stage{flex:1;display:flex;align-items:center;justify-content:center;overflow:auto;padding:8px}
.stage img{max-width:96vw;max-height:calc(100vh - 80px);object-fit:contain;cursor:zoom-in}
.stage img.full{max-width:none;max-height:none;cursor:zoom-out}
.stage video{max-width:96vw;max-height:calc(100vh - 80px);background:#000;outline:none}
.stage .msg{color:#fff;text-align:center;padding:24px}
.nv{position:absolute;top:50%;transform:translateY(-50%);background:rgba(255,255,255,.14);color:#fff;border:0;width:48px;height:72px;font-size:26px;cursor:pointer;border-radius:10px}
.nv:hover{background:rgba(255,255,255,.28)}.nv.l{left:10px}.nv.r{right:10px}
.meta{display:none;color:var(--mut);font-size:12px}.nmw{min-width:0}.c-ac a{display:inline-block}.c-ac i{font-style:normal}
@media(max-width:1024px){main{padding:14px 16px}.lh,.row{grid-template-columns:52px 1fr 100px 140px 110px}}
@media(max-width:760px){main{padding:10px}header{padding:10px 14px}
.lh{display:none}.row{grid-template-columns:48px 1fr auto;padding:8px 10px}
.c-sz,.c-dt{display:none}.meta{display:block}
.c-ac b{display:none}.c-ac a{padding:8px 10px;font-size:18px}
.grid{grid-template-columns:repeat(auto-fill,minmax(130px,1fr));gap:10px}
.ctl{width:100%}.ctl input[type=search]{flex:1 1 100%;min-width:0}
.lbt{padding:8px 10px;gap:8px}.nv{width:40px;height:60px}}
@media(hover:none){.drop{display:none}}
</style></head><body>
<header><span class="lg">&#128193;</span><div><div class="brand">TABFile</div><div class="sub">by NOOR IRFAN</div></div></header>
<main>$body</main>
<script>
$script
</script></body></html>"""

    private val SKELETON = """<div class="bar">
  <nav id="crumbs" class="crumbs"></nav>
  <div class="ctl">
    <input id="q" type="search" placeholder="Cari di folder ini">
    <select id="sort"><option value="name">Nama</option><option value="date">Terbaru</option><option value="size">Ukuran</option><option value="type">Jenis</option></select>
    <div class="seg"><button id="vList" title="Daftar">&#9776;</button><button id="vGrid" title="Kotak">&#9638;</button></div>
    <a id="zipBtn" class="btn" href="#">&#11015; ZIP</a>
    <label class="btn w">Unggah<input id="file" type="file" multiple hidden></label>
    <button id="mk" class="btn w">Folder baru</button>
  </div>
</div>
<div id="drop" class="drop w">Seret file ke sini untuk mengunggah</div>
<div id="prog" class="mut"></div>
<div id="view"></div>
<div id="empty" class="mut c" hidden>Tidak ada item</div>
<div id="count" class="mut c"></div>
<div id="lb" class="lb" hidden>
  <div class="lbt"><span id="lbTitle"></span><span id="lbCnt"></span><a id="lbDl" class="btn" href="#">Unduh</a><button id="lbX" class="btn">&#10005;</button></div>
  <button class="nv l" id="lbP">&#10094;</button><button class="nv r" id="lbN">&#10095;</button>
  <div id="lbStage" class="stage"></div>
</div>"""

    private val APP_JS = """
var VIS=[];var S={sort:'name',view:'list',q:''};
try{S.sort=localStorage.getItem('tf_sort')||'name';S.view=localStorage.getItem('tf_view')||'list';}catch(e){}
function enc(s){return encodeURIComponent(s);}
function esc(s){return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');}
function fmtSize(n){if(n<1024)return n+' B';if(n<1048576)return (n/1024).toFixed(1)+' KB';if(n<1073741824)return (n/1048576).toFixed(1)+' MB';return (n/1073741824).toFixed(2)+' GB';}
function z2(x){return x<10?'0'+x:''+x;}
function fmtDate(t){var d=new Date(t);return z2(d.getDate())+'/'+z2(d.getMonth()+1)+'/'+d.getFullYear()+' '+z2(d.getHours())+':'+z2(d.getMinutes());}
var ICON={dir:'\uD83D\uDCC1',img:'\uD83D\uDDBC',vid:'\uD83C\uDFAC',aud:'\uD83C\uDFB5',arc:'\uD83D\uDCE6',pdf:'\uD83D\uDCD5',txt:'\uD83D\uDCDD',oth:'\uD83D\uDCC4'};
function visible(){
  var q=S.q.toLowerCase();
  var a=ITEMS.filter(function(it){return !q||it.n.toLowerCase().indexOf(q)>=0;});
  a.sort(function(x,y){
    if(x.d!==y.d)return x.d?-1:1;
    var r=0;
    if(S.sort==='date')r=y.t-x.t;
    else if(S.sort==='size')r=y.s-x.s;
    else if(S.sort==='type')r=(x.k<y.k?-1:(x.k>y.k?1:0));
    if(r===0)r=x.n.toLowerCase().localeCompare(y.n.toLowerCase());
    return r;
  });
  return a;
}
function href(it){return it.d?('/?p='+enc(it.p)):('/dl?p='+enc(it.p)+'&amp;inline=1');}
function thumb(it,size){
  var h='<span>'+ICON[it.k]+'</span>';
  if(it.k==='img'||it.k==='vid'){
    h+='<img loading="lazy" src="/thumb?p='+enc(it.p)+'&amp;s='+size+'" onerror="this.style.display=\'none\'">';
    if(it.k==='vid'&&size>100)h+='<i class="pl">&#9654;</i>';
  }
  return h;
}
function acts(it){
  var s='';
  if(it.d)s+='<a data-act="zip" title="Unduh ZIP" href="/zip?p='+enc(it.p)+'"><i>&#11015;</i><b> ZIP</b></a>';
  else s+='<a data-act="dl" title="Unduh" href="/dl?p='+enc(it.p)+'"><i>&#11015;</i><b> Unduh</b></a>';
  if(CAN_WRITE)s+=' <a data-act="del" title="Hapus" href="#" class="danger" data-p="'+esc(it.p)+'" data-n="'+esc(it.n)+'"><i>&#128465;</i><b> Hapus</b></a>';
  return s;
}
function render(){
  VIS=visible();var h='';
  if(S.view==='grid'){
    h='<div class="grid">';
    VIS.forEach(function(it,i){
      h+='<a class="card" data-i="'+i+'" href="'+href(it)+'" title="'+esc(it.n)+'"><div class="th g">'+thumb(it,280)+'</div><div class="cn">'+esc(it.n)+'</div><div class="cm">'+(it.d?'Folder':fmtSize(it.s))+'</div></a>';
    });
    h+='</div>';
  }else{
    h='<div class="list"><div class="lh"><span></span><span>Nama</span><span class="c-sz">Ukuran</span><span class="c-dt">Diubah</span><span class="c-ac"></span></div>';
    VIS.forEach(function(it,i){
      h+='<div class="row" data-i="'+i+'"><div class="th s">'+thumb(it,96)+'</div><div class="nmw"><a class="nm" href="'+href(it)+'">'+esc(it.n)+'</a><span class="meta">'+(it.d?'Folder':fmtSize(it.s))+' &bull; '+fmtDate(it.t)+'</span></div><span class="c-sz">'+(it.d?'':fmtSize(it.s))+'</span><span class="c-dt">'+fmtDate(it.t)+'</span><span class="c-ac">'+acts(it)+'</span></div>';
    });
    h+='</div>';
  }
  document.getElementById('view').innerHTML=h;
  document.getElementById('empty').hidden=VIS.length>0;
  document.getElementById('count').textContent=VIS.length+' item';
  document.getElementById('vList').className=S.view==='list'?'on':'';
  document.getElementById('vGrid').className=S.view==='grid'?'on':'';
}
function isMedia(it){return it.k==='img'||it.k==='vid'||it.k==='aud';}
document.getElementById('view').addEventListener('click',function(e){
  var act=e.target.closest('[data-act]');
  if(act){if(act.getAttribute('data-act')==='del'){e.preventDefault();delItem(act);}return;}
  var el=e.target.closest('[data-i]');if(!el)return;
  var it=VIS[parseInt(el.getAttribute('data-i'),10)];
  if(isMedia(it)){e.preventDefault();openLB(it);}
  else if(!e.target.closest('a')){if(it.d)location.href=href(it);else window.open(href(it),'_blank');}
});
/* ---- Lightbox (gambar / video / audio) ---- */
var LB={list:[],i:0};
function lbEl(id){return document.getElementById(id);}
function openLB(it){LB.list=VIS.filter(isMedia);LB.i=LB.list.indexOf(it);lbEl('lb').hidden=false;document.body.style.overflow='hidden';showLB();}
function stopMedia(){var st=lbEl('lbStage');var m=st.querySelector('video,audio');if(m){m.pause();m.removeAttribute('src');m.load();}st.innerHTML='';}
function closeLB(){stopMedia();lbEl('lb').hidden=true;document.body.style.overflow='';}
function showLB(){
  var it=LB.list[LB.i];if(!it)return;stopMedia();
  var st=lbEl('lbStage');
  var src='/dl?p='+enc(it.p)+'&inline=1';
  var dl='/dl?p='+enc(it.p);
  lbEl('lbTitle').textContent=it.n;
  lbEl('lbCnt').textContent=(LB.i+1)+' / '+LB.list.length;
  lbEl('lbDl').href=dl;
  function fail(){st.innerHTML='<div class="msg">Browser ini tidak bisa menampilkan file ini.<br><br><a class="btn" href="'+dl+'">Unduh file</a></div>';}
  if(it.k==='img'){
    var nat=/\.(jpe?g|jfif|png|gif|webp|bmp|svg|ico|avif)$/i.test(it.n);
    var img=new Image();img.alt=it.n;
    img.src=nat?src:('/view?p='+enc(it.p)+'&w=2400');
    img.onclick=function(){img.classList.toggle('full');};
    img.onerror=fail;st.appendChild(img);
  }else if(it.k==='vid'){
    var v=document.createElement('video');v.controls=true;v.autoplay=true;v.src=src;v.onerror=fail;st.appendChild(v);
  }else{
    var a=document.createElement('audio');a.controls=true;a.autoplay=true;a.src=src;a.onerror=fail;st.appendChild(a);
  }
}
function navLB(d){if(!LB.list.length)return;LB.i=(LB.i+d+LB.list.length)%LB.list.length;showLB();}
lbEl('lbX').onclick=closeLB;lbEl('lbP').onclick=function(){navLB(-1);};lbEl('lbN').onclick=function(){navLB(1);};
document.addEventListener('keydown',function(e){
  if(lbEl('lb').hidden)return;
  if(e.key==='Escape')closeLB();else if(e.key==='ArrowLeft')navLB(-1);else if(e.key==='ArrowRight')navLB(1);
});
(function(){var x0=null;var st=lbEl('lbStage');
  st.addEventListener('touchstart',function(e){x0=e.touches[0].clientX;},{passive:true});
  st.addEventListener('touchend',function(e){if(x0===null)return;var dx=e.changedTouches[0].clientX-x0;x0=null;if(Math.abs(dx)>70)navLB(dx<0?1:-1);},{passive:true});
  st.addEventListener('click',function(e){if(e.target===st)closeLB();});
})();
/* ---- Unggah / folder baru / hapus ---- */
function uploadFiles(files){
  if(!CAN_WRITE){alert('Unggah tidak diizinkan');return;}
  var list=Array.prototype.slice.call(files);var i=0;var box=lbEl('prog');
  function next(){
    if(i>=list.length){box.textContent='Selesai';setTimeout(function(){location.reload();},600);return;}
    var f=list[i];var x=new XMLHttpRequest();
    x.open('PUT','/up?p='+enc(CUR)+'&name='+enc(f.name));
    x.setRequestHeader('X-TabFile','1');
    x.upload.onprogress=function(e){if(e.lengthComputable){box.textContent='Mengunggah '+(i+1)+'/'+list.length+'  '+f.name+'  '+Math.round(e.loaded*100/e.total)+'%';}};
    x.onload=function(){if(x.status!==200){box.textContent='Gagal: '+f.name+' ('+x.status+')';}i++;next();};
    x.onerror=function(){box.textContent='Koneksi terputus';};
    x.send(f);
  }
  next();
}
function post(url){
  var x=new XMLHttpRequest();x.open('POST',url);x.setRequestHeader('X-TabFile','1');
  x.onload=function(){if(x.status===200){location.reload();}else{alert('Gagal: '+x.responseText);}};x.send();
}
function delItem(el){var n=el.getAttribute('data-n');if(!confirm('Hapus "'+n+'"?'))return;post('/del?p='+enc(el.getAttribute('data-p')));}
lbEl('mk').onclick=function(){var n=prompt('Nama folder baru');if(!n)return;post('/mkdir?p='+enc(CUR)+'&name='+enc(n));};
lbEl('file').onchange=function(){uploadFiles(this.files);};
var dz=lbEl('drop');
dz.addEventListener('dragover',function(e){e.preventDefault();dz.className='drop w on';});
dz.addEventListener('dragleave',function(){dz.className='drop w';});
dz.addEventListener('drop',function(e){e.preventDefault();dz.className='drop w';uploadFiles(e.dataTransfer.files);});
/* ---- Inisialisasi ---- */
if(!CAN_WRITE){var ws=document.querySelectorAll('.w');for(var wi=0;wi<ws.length;wi++)ws[wi].style.display='none';}
lbEl('zipBtn').href='/zip?p='+enc(CUR);
(function(){var h='<a href="/">'+esc(ROOT)+'</a>';var acc='';
  CUR.split('/').filter(Boolean).forEach(function(s){acc=acc?acc+'/'+s:s;h+=' <span>/</span> <a href="/?p='+enc(acc)+'">'+esc(s)+'</a>';});
  lbEl('crumbs').innerHTML=h;document.title='TABFile - '+(CUR||ROOT);})();
lbEl('q').oninput=function(){S.q=this.value;render();};
var sel=lbEl('sort');sel.value=S.sort;
sel.onchange=function(){S.sort=this.value;try{localStorage.setItem('tf_sort',S.sort);}catch(e){}render();};
lbEl('vList').onclick=function(){S.view='list';try{localStorage.setItem('tf_view','list');}catch(e){}render();};
lbEl('vGrid').onclick=function(){S.view='grid';try{localStorage.setItem('tf_view','grid');}catch(e){}render();};
render();
"""

    // ---------------- Unduh / pratinjau ----------------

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
        // Hanya tipe aman yang boleh dibuka langsung di browser; HTML/JS selalu diunduh.
        val safeInline = (mime.startsWith("image/") && mime != "image/svg+xml") || mime.startsWith("video/") ||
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
                bytesOut.addAndGet(n.toLong())
                left -= n
            }
        }
    }

    private fun thumb(r: Req, out: OutputStream, rel: String) {
        val f = resolve(rel)
        if (f == null || !f.isFile || !(Media.isImage(f) || Media.isVideo(f))) {
            sendBytes(out, 404, "text/plain", "Tidak ada".toByteArray()); return
        }
        val s = (r.query["s"]?.toIntOrNull() ?: 240).coerceIn(64, 512)
        val bytes = try {
            thumbSem.acquire()
            try { Thumbs.jpegThumb(f, s) } catch (e: Throwable) { null } finally { thumbSem.release() }
        } catch (e: InterruptedException) { null }
        if (bytes == null) sendBytes(out, 404, "text/plain", "Tidak ada".toByteArray())
        else sendBytes(out, 200, "image/jpeg", bytes, mapOf("Cache-Control" to "private, max-age=300"))
    }

    /** Gambar diperkecil jadi JPEG (untuk HEIC/TIFF/DNG yang tidak bisa dibuka browser). */
    private fun view(r: Req, out: OutputStream, rel: String) {
        val f = resolve(rel)
        if (f == null || !f.isFile || !Media.isImage(f)) { sendBytes(out, 404, "text/plain", "Tidak ada".toByteArray()); return }
        val w = (r.query["w"]?.toIntOrNull() ?: 2000).coerceIn(256, 4096)
        val bytes = try {
            thumbSem.acquire()
            try { Thumbs.fitJpeg(f, w) } catch (e: Throwable) { null } finally { thumbSem.release() }
        } catch (e: InterruptedException) { null }
        if (bytes == null) sendBytes(out, 404, "text/plain", "Tidak bisa diproses".toByteArray())
        else sendBytes(out, 200, "image/jpeg", bytes, mapOf("Cache-Control" to "private, max-age=300"))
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
                    bytesIn.addAndGet(n.toLong())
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
