package com.tabfiles

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class MainActivity : AppCompatActivity() {

    private class Tab(var dir: File)

    private val root: File = Environment.getExternalStorageDirectory()
    private var current: File = root
    private var loaded = false
    private var asked = false
    private var sortKey = 0          // 0 nama, 1 tanggal, 2 jenis, 3 ukuran
    private var asc = true
    private val tabs = mutableListOf<Tab>()
    private var activeTab = 0
    private var clipFiles: List<File> = emptyList()
    private var clipCut = false

    private lateinit var adapter: FileAdapter
    private lateinit var pathText: TextView
    private lateinit var statusText: TextView
    private lateinit var selectionText: TextView
    private lateinit var emptyText: TextView
    private lateinit var tabContainer: LinearLayout
    private lateinit var sidebar: LinearLayout
    private lateinit var divider: View
    private lateinit var btnShare: TextView
    private lateinit var btnDelete: TextView
    private val compact by lazy { resources.configuration.screenWidthDp < 600 }
    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private lateinit var btnCopy: TextView
    private lateinit var btnCut: TextView
    private lateinit var btnPaste: TextView
    private lateinit var btnExtract: TextView
    private lateinit var btnRename: TextView
    private lateinit var btnNone: TextView
    private lateinit var headers: List<TextView>
    private val headerTitles = listOf("Nama", "Tanggal diubah", "Jenis", "Ukuran")
    private val placeViews = mutableListOf<Pair<View, File>>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        pathText = findViewById(R.id.pathText)
        statusText = findViewById(R.id.statusText)
        selectionText = findViewById(R.id.selectionText)
        emptyText = findViewById(R.id.emptyText)
        tabContainer = findViewById(R.id.tabContainer)
        btnCopy = findViewById(R.id.btnCopy)
        btnCut = findViewById(R.id.btnCut)
        btnPaste = findViewById(R.id.btnPaste)
        btnShare = findViewById(R.id.btnShare)
        btnDelete = findViewById(R.id.btnDelete)
        btnExtract = findViewById(R.id.btnExtract)
        btnRename = findViewById(R.id.btnRename)
        btnNone = findViewById(R.id.btnNone)

        tabs.add(Tab(root))
        renderTabs()

        headers = listOf(R.id.hName, R.id.hDate, R.id.hType, R.id.hSize).map { findViewById<TextView>(it) }
        headers.forEachIndexed { i, h ->
            h.setOnClickListener {
                if (sortKey == i) asc = !asc else { sortKey = i; asc = true }
                load(current)
            }
        }

        adapter = FileAdapter(::openItem, ::updateStatus, ::startDrag, compact)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }
        findViewById<View>(R.id.btnUp).setOnClickListener { goUp() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { load(current) }
        findViewById<View>(R.id.btnAll).setOnClickListener { adapter.selectAll() }
        btnNone.setOnClickListener { adapter.clearSelection() }
        btnCopy.setOnClickListener { copySelected(false) }
        btnCut.setOnClickListener { copySelected(true) }
        btnPaste.setOnClickListener { pasteHere() }
        btnShare.setOnClickListener { shareSelected() }
        btnDelete.setOnClickListener { deleteSelected() }
        findViewById<View>(R.id.btnNewFolder).setOnClickListener { newFolder() }
        btnExtract.setOnClickListener { extractSelected() }
        btnRename.setOnClickListener { renameSelected() }

        sidebar = findViewById(R.id.sidebar)
        divider = findViewById(R.id.divider)
        val places = listOf(Triple("Penyimpanan internal", root, R.drawable.ic_storage)) + listOf(
            Triple("Download", File(root, "Download"), R.drawable.ic_download),
            Triple("DCIM", File(root, "DCIM"), R.drawable.ic_image),
            Triple("Documents", File(root, "Documents"), R.drawable.ic_file),
            Triple("Pictures", File(root, "Pictures"), R.drawable.ic_image),
            Triple("Music", File(root, "Music"), R.drawable.ic_audio),
            Triple("Movies", File(root, "Movies"), R.drawable.ic_video)
        )
        places.filter { it.second.exists() }.forEach { (label, dir, icon) ->
            val v = layoutInflater.inflate(R.layout.item_place, sidebar, false)
            v.findViewById<TextView>(R.id.placeLabel).text = label
            v.findViewById<ImageView>(R.id.placeIcon).setImageResource(icon)
            v.setOnClickListener { load(dir); if (compact) setSidebarVisible(false) }
            // Tekan lama lokasi = buka di tab baru
            v.setOnLongClickListener { openInNewTab(dir); true }
            sidebar.addView(v)
            placeViews.add(Pair(v, dir))
        }

        // Layar HP: kolom tanggal & jenis disembunyikan di header
        if (compact) { headers[1].visibility = View.GONE; headers[2].visibility = View.GONE }

        // Panel kiri: lebar tersimpan, bisa disembunyikan, garis pembatas bisa digeser
        val defW = dp(if (compact) 150 else 220)
        sidebar.layoutParams.width = prefs.getInt("sidebarW", defW).coerceAtLeast(dp(100))
        setSidebarVisible(prefs.getBoolean("sidebarVisible", !compact))
        findViewById<View>(R.id.btnMenu).setOnClickListener { setSidebarVisible(sidebar.visibility != View.VISIBLE) }
        divider.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.parent.requestDisallowInterceptTouchEvent(true); true }
                MotionEvent.ACTION_MOVE -> {
                    val loc = IntArray(2)
                    sidebar.getLocationOnScreen(loc)
                    val maxW = maxOf(dp(100), (findViewById<View>(R.id.body).width * 0.7f).toInt())
                    sidebar.layoutParams.width = (e.rawX - loc[0]).toInt().coerceIn(dp(100), maxW)
                    sidebar.requestLayout()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit().putInt("sidebarW", sidebar.layoutParams.width).apply()
                    true
                }
                else -> true
            }
        }

        updateHeaders()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (adapter.selected.isNotEmpty()) adapter.clearSelection()
                else if (current != root) goUp() else finish()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (hasAccess()) { if (!loaded) load(current) }
        else {
            statusText.text = "Izin \"Akses semua file\" diperlukan"
            if (!asked) { asked = true; askAccess() }
        }
    }

    private fun hasAccess() =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")))
        } else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        if (hasAccess()) load(current)
    }

    private fun setSidebarVisible(show: Boolean) {
        sidebar.visibility = if (show) View.VISIBLE else View.GONE
        divider.visibility = if (show) View.VISIBLE else View.GONE
        prefs.edit().putBoolean("sidebarVisible", show).apply()
    }

    // ---------------- Tab ----------------

    private fun renderTabs() {
        tabContainer.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val v = layoutInflater.inflate(R.layout.item_tab, tabContainer, false)
            v.findViewById<TextView>(R.id.tabTitle).text =
                if (t.dir.path == root.path) "Penyimpanan internal" else t.dir.name
            val close = v.findViewById<View>(R.id.tabClose)
            close.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
            close.setOnClickListener { closeTab(i) }
            v.isActivated = (i == activeTab)
            v.setOnClickListener { switchTab(i) }
            tabContainer.addView(v)
        }
        val add = layoutInflater.inflate(R.layout.item_tab_add, tabContainer, false)
        add.setOnClickListener { openInNewTab(current) }
        tabContainer.addView(add)
    }

    private fun openInNewTab(dir: File) {
        tabs.add(Tab(dir))
        activeTab = tabs.size - 1
        load(dir)
    }

    private fun switchTab(i: Int) {
        if (i == activeTab || i !in tabs.indices) return
        activeTab = i
        load(tabs[i].dir.takeIf { it.exists() } ?: root)
    }

    private fun closeTab(i: Int) {
        if (tabs.size <= 1 || i !in tabs.indices) return
        tabs.removeAt(i)
        if (i < activeTab) {
            activeTab--
            renderTabs()
        } else {
            if (i == activeTab) activeTab = minOf(i, tabs.size - 1)
            load(tabs[activeTab].dir.takeIf { it.exists() } ?: root)
        }
    }

    // ---------------- Daftar file ----------------

    private fun comparator(): Comparator<File> {
        val base: Comparator<File> = when (sortKey) {
            1 -> compareBy<File> { it.lastModified() }
            2 -> compareBy<File> { if (it.isDirectory) "" else it.extension.lowercase() }
            3 -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
            else -> compareBy<File> { it.name.lowercase() }
        }
        return if (asc) base else base.reversed()
    }

    private fun load(dir: File) {
        current = dir; loaded = true
        if (activeTab in tabs.indices) tabs[activeTab].dir = dir
        renderTabs()
        val list = (dir.listFiles()?.toList() ?: emptyList())
            .sortedWith(compareBy<File> { !it.isDirectory }.then(comparator()))
        pathText.text = dir.path
        emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        adapter.submit(list)
        updateHeaders()
        val best = placeViews.filter { current.path == it.second.path || current.path.startsWith(it.second.path + "/") }
            .maxByOrNull { it.second.path.length }
        placeViews.forEach { it.first.isActivated = (it === best) }
    }

    private fun updateHeaders() {
        headers.forEachIndexed { i, h ->
            h.text = headerTitles[i] + if (i == sortKey) (if (asc) "  \u25B2" else "  \u25BC") else ""
        }
    }

    private fun goUp() {
        if (current != root) current.parentFile?.let { load(it) }
    }

    private fun updateStatus(sel: Int) {
        val total = adapter.itemCount
        val mode = sel > 0
        selectionText.text = if (mode) "$sel dipilih" else ""
        btnCopy.isEnabled = mode
        btnShare.isEnabled = mode
        btnDelete.isEnabled = mode
        btnCut.isEnabled = mode
        btnNone.isEnabled = mode
        btnPaste.isEnabled = clipFiles.isNotEmpty()
        btnRename.isEnabled = sel == 1
        btnExtract.isEnabled = adapter.selected.any { it.isFile && Archives.isArchive(it) }
        // Header "Nama" ikut bergeser saat checkbox muncul/hilang
        headers[0].setPaddingRelative(dp(if (mode) 88 else 48), 0, 0, 0)
        val clip = if (clipFiles.isNotEmpty())
            "  \u2022  Clipboard: ${clipFiles.size} item (${if (clipCut) "potong" else "salin"})" else ""
        statusText.text = if (mode)
            "$sel dari $total item dipilih  \u2022  tekan lama item terpilih untuk menyeret ke aplikasi lain$clip"
        else "$total item  \u2022  tekan lama file/folder untuk memilih$clip"
    }

    // ---------------- Salin / Potong / Tempel ----------------

    private fun copySelected(cut: Boolean) {
        if (adapter.selected.isEmpty()) return
        clipFiles = adapter.selected.toList()
        clipCut = cut
        toast("${clipFiles.size} item ${if (cut) "dipotong" else "disalin"}. Buka folder tujuan (bisa di tab lain) lalu tekan Tempel")
        adapter.clearSelection()
    }

    private fun uniqueTarget(dir: File, src: File): File {
        var t = File(dir, src.name)
        if (!t.exists()) return t
        val dot = src.name.lastIndexOf('.')
        val hasExt = src.isFile && dot > 0
        val base = if (hasExt) src.name.substring(0, dot) else src.name
        val ext = if (hasExt) src.name.substring(dot) else ""
        var i = 2
        while (t.exists()) { t = File(dir, "$base ($i)$ext"); i++ }
        return t
    }

    private fun pasteHere() {
        if (clipFiles.isEmpty()) return
        val files = clipFiles
        val cut = clipCut
        val dest = current
        val dlg = AlertDialog.Builder(this).setTitle(if (cut) "Memindahkan..." else "Menyalin...")
            .setMessage("Mohon tunggu").setCancelable(false).show()
        Thread {
            var n = 0
            val errors = mutableListOf<String>()
            for (src in files) {
                try {
                    if (!src.exists()) continue
                    if (src.isDirectory && (dest.path == src.path || dest.path.startsWith(src.path + "/"))) {
                        errors.add("${src.name}: tidak bisa ditempel ke dalam dirinya sendiri"); continue
                    }
                    if (cut && src.parentFile?.path == dest.path) continue
                    val target = uniqueTarget(dest, src)
                    val ok = if (cut) (src.renameTo(target) || (src.copyRecursively(target) && src.deleteRecursively()))
                             else src.copyRecursively(target)
                    if (ok) n++ else errors.add("${src.name}: gagal")
                } catch (e: Throwable) {
                    errors.add("${src.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            runOnUiThread {
                dlg.dismiss()
                if (cut) clipFiles = emptyList()
                load(current)
                toast(if (errors.isEmpty()) "Selesai: $n item ${if (cut) "dipindahkan" else "ditempel"}"
                      else "Selesai ($n item). Gagal: " + errors.joinToString("; "))
            }
        }.start()
    }

    // ---------------- Bagikan ----------------

    private fun commonMime(files: List<File>): String {
        val m = files.map { mimeOf(it) }.distinct()
        if (m.size == 1) return m[0]
        val top = m.map { it.substringBefore('/') }.distinct()
        return if (top.size == 1) top[0] + "/*" else "*/*"
    }

    /** Folder diperluas menjadi semua file di dalamnya (maks. 500). */
    private fun expandFiles(items: List<File>): List<File> =
        items.flatMap { if (it.isDirectory) it.walkTopDown().filter { f -> f.isFile }.toList() else listOf(it) }
            .distinct().take(500)

    private fun shareSelected() {
        val files = expandFiles(adapter.selected.toList())
        if (files.isEmpty()) { toast("Tidak ada file untuk dibagikan"); return }
        val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(this, "$packageName.fileprovider", it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply { type = mimeOf(files[0]); putExtra(Intent.EXTRA_STREAM, uris[0]) }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonMime(files); putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        val clip = ClipData.newRawUri(null, uris[0])
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(intent, "Bagikan ${files.size} file ke"))
        } catch (e: ActivityNotFoundException) {
            toast("Tidak ada aplikasi untuk membagikan file")
        }
    }

    // ---------------- Folder baru, hapus, instal APK ----------------

    private fun newFolder() {
        val input = EditText(this).apply { setText("Folder baru"); setSingleLine(); selectAll() }
        AlertDialog.Builder(this).setTitle("Folder baru").setView(input)
            .setPositiveButton("Buat") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() || name.contains('/') -> toast("Nama folder tidak valid")
                    File(current, name).exists() -> toast("\"$name\" sudah ada")
                    File(current, name).mkdirs() -> load(current)
                    else -> toast("Gagal membuat folder")
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun deleteSelected() {
        val items = adapter.selected.toList()
        if (items.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Hapus ${items.size} item?")
            .setMessage("Item (dan isi folder) akan dihapus permanen dan tidak bisa dikembalikan.")
            .setPositiveButton("Hapus") { _, _ ->
                val dlg = AlertDialog.Builder(this).setTitle("Menghapus...")
                    .setMessage("Mohon tunggu").setCancelable(false).show()
                Thread {
                    var n = 0
                    val failed = mutableListOf<String>()
                    for (f in items) {
                        try { if (f.deleteRecursively()) n++ else failed.add(f.name) }
                        catch (e: Throwable) { failed.add(f.name) }
                    }
                    runOnUiThread {
                        dlg.dismiss()
                        clipFiles = clipFiles.filter { it.exists() }
                        load(current)
                        toast(if (failed.isEmpty()) "$n item dihapus" else "$n dihapus. Gagal: " + failed.joinToString(", "))
                    }
                }.start()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun installApk(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this).setTitle("Izin instal diperlukan")
                .setMessage("Izinkan TabFiles memasang aplikasi, lalu kembali dan buka file APK ini lagi.")
                .setPositiveButton("Buka pengaturan") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Batal", null).show()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        try {
            startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            toast("Tidak ditemukan aplikasi pemasang paket")
        }
    }

    private fun mimeOf(f: File) = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    private fun openItem(f: File) {
        if (f.isDirectory) { load(f); return }
        if (f.extension.equals("apk", ignoreCase = true)) { installApk(f); return }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka file ini", Toast.LENGTH_SHORT).show()
        }
    }

    /** Folder diperluas menjadi seluruh isi file di dalamnya (rekursif), karena aplikasi lain
     *  hanya bisa menerima file lewat content:// URI. */
    private fun startDrag(view: View, items: List<File>) {
        val files = items.flatMap { if (it.isDirectory) it.walkTopDown().filter { f -> f.isFile }.toList() else listOf(it) }
            .distinct().take(500)
        if (files.isEmpty()) {
            Toast.makeText(this, "Tidak ada file untuk diseret (folder kosong)", Toast.LENGTH_SHORT).show(); return
        }
        val uris = files.map { FileProvider.getUriForFile(this, "$packageName.fileprovider", it) }
        val clip = ClipData(ClipDescription("files", arrayOf(mimeOf(files[0]))), ClipData.Item(uris[0]))
        for (i in 1 until uris.size) clip.addItem(contentResolver, ClipData.Item(uris[i]))
        val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
        view.startDragAndDrop(clip, View.DragShadowBuilder(view), null, flags)
        Toast.makeText(this, "Menyeret ${files.size} file", Toast.LENGTH_SHORT).show()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun renameSelected() {
        val f = adapter.selected.singleOrNull() ?: run { toast("Pilih tepat satu file/folder"); return }
        val dot = f.name.lastIndexOf('.')
        val input = EditText(this).apply {
            setText(f.name); setSingleLine()
            // Seperti Windows: bagian nama terpilih, ekstensi bisa diedit manual
            setSelection(0, if (f.isFile && dot > 0) dot else f.name.length)
        }
        AlertDialog.Builder(this).setTitle("Ubah nama (termasuk ekstensi)").setView(input)
            .setPositiveButton("OK") { _, _ -> doRename(f, input.text.toString().trim()) }
            .setNegativeButton("Batal", null).show()
    }

    private fun doRename(f: File, newName: String) {
        if (newName.isEmpty() || newName.contains('/')) { toast("Nama tidak valid"); return }
        if (newName == f.name) return
        val target = File(f.parentFile, newName)
        if (target.exists()) { toast("Nama \"$newName\" sudah ada"); return }
        val perform = {
            if (f.renameTo(target)) load(current) else toast("Gagal mengubah nama")
        }
        if (f.isFile && f.extension != target.extension) {
            AlertDialog.Builder(this).setTitle("Ubah ekstensi?")
                .setMessage("Jika ekstensi diubah, file mungkin tidak bisa dibuka lagi. Lanjutkan?")
                .setPositiveButton("Ya") { _, _ -> perform() }
                .setNegativeButton("Batal", null).show()
        } else perform()
    }

    private fun extractSelected() {
        val archives = adapter.selected.filter { it.isFile && Archives.isArchive(it) }
        if (archives.isEmpty()) { toast("Pilih file arsip (zip, rar, 7z, tar, tar.gz, gz, bz2)"); return }
        val dlg = AlertDialog.Builder(this).setTitle("Mengekstrak...")
            .setMessage("Mohon tunggu").setCancelable(false).show()
        Thread {
            var total = 0
            val errors = mutableListOf<String>()
            for (a in archives) {
                try { total += Archives.extract(a, Archives.uniqueDest(a)) }
                catch (e: Throwable) { errors.add("${a.name}: ${e.message ?: e.javaClass.simpleName}") }
            }
            runOnUiThread {
                dlg.dismiss(); load(current)
                toast(if (errors.isEmpty()) "Selesai: $total file diekstrak" else "Selesai ($total file). Gagal: " + errors.joinToString("; "))
            }
        }.start()
    }
}
