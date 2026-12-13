package com.tabfiles

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.content.res.ColorStateList
import android.os.StatFs
import android.os.storage.StorageManager
import android.text.format.Formatter
import android.view.DragEvent
import android.view.Gravity
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.CheckBox
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.GridLayoutManager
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
    private lateinit var placesBox: LinearLayout
    private lateinit var storageBox: LinearLayout
    private var volumes: List<Pair<String, File>> = listOf(Pair("Penyimpanan internal", root))
    private var virtualTitle: String? = null          // non-null = sedang menampilkan daftar hasil/kategori
    private var virtualFiles: List<File> = emptyList()
    private var virtualCat = -1
    private var needRefresh = false
    private val categoryViews = mutableListOf<View>()
    private lateinit var btnZip: TextView
    private lateinit var btnHide: TextView
    private lateinit var btnLockItem: TextView
    private lateinit var btnEdit: TextView
    private lateinit var recycler: RecyclerView
    private val lockedSet = java.util.concurrent.CopyOnWriteArraySet<String>()
    private var unlockedUntil = 0L
    private var pinFails = 0
    private var pinBlockedUntil = 0L
    private var showHidden = false
    private var scanning = false
    private var catIndex: List<List<File>>? = null   // cache indeks kategori
    private var indexTime = 0L
    private var indexDirty = false
    private var recentCutoff = 0L

    private class Cat(val label: String, val icon: Int, val match: (File) -> Boolean)
    private val docExt = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "md")
    private val imgExt = Media.imageExt
    private val vidExt = Media.videoExt
    private val audExt = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus")
    private val categories by lazy {
        listOf(
            Cat("Dokumen", R.drawable.ic_file) { it.extension.lowercase() in docExt },
            Cat("Gambar", R.drawable.ic_image) { it.extension.lowercase() in imgExt },
            Cat("Video", R.drawable.ic_video) { it.extension.lowercase() in vidExt },
            Cat("Audio", R.drawable.ic_audio) { it.extension.lowercase() in audExt },
            Cat("Arsip", R.drawable.ic_archive) { Archives.isArchive(it) && !it.extension.equals("apk", true) },
            Cat("APK", R.drawable.ic_download) { it.extension.equals("apk", true) },
            Cat("Terbaru", R.drawable.ic_history) { it.lastModified() > recentCutoff },
            Cat("Besar", R.drawable.ic_storage) { it.length() > 100L * 1024 * 1024 }
        )
    }
    private lateinit var btnShare: TextView
    private lateinit var btnDelete: TextView
    private val compact by lazy { resources.configuration.screenWidthDp < 600 }
    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }
    private val arcRoot by lazy { File(cacheDir, "arc") }
    private val archiveOf = mutableMapOf<String, File>()   // folder cache -> file arsip asli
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
        btnZip = findViewById(R.id.btnZip)
        btnHide = findViewById(R.id.btnHide)
        btnLockItem = findViewById(R.id.btnLockItem)
        btnEdit = findViewById(R.id.btnEdit)
        btnDelete = findViewById(R.id.btnDelete)
        btnExtract = findViewById(R.id.btnExtract)
        btnRename = findViewById(R.id.btnRename)
        btnNone = findViewById(R.id.btnNone)

        // Bersihkan cache arsip yang lebih dari 24 jam
        Thread {
            arcRoot.listFiles()?.forEach {
                if (System.currentTimeMillis() - it.lastModified() > 24L * 3600 * 1000) it.deleteRecursively()
            }
        }.start()

        showHidden = prefs.getBoolean("showHidden", false)
        lockedSet.addAll(prefs.getStringSet("locked", emptySet()) ?: emptySet())
        Thread { loadIndexFromDisk() }.start()

        tabs.add(Tab(root))
        renderTabs()

        headers = listOf(R.id.hName, R.id.hDate, R.id.hType, R.id.hSize).map { findViewById<TextView>(it) }
        headers.forEachIndexed { i, h ->
            h.setOnClickListener {
                if (sortKey == i) asc = !asc else { sortKey = i; asc = true }
                resort()
            }
        }

        adapter = FileAdapter(::openItem, ::updateStatus, ::startDrag, compact)
        adapter.isLocked = { f -> isLocked(f) }
        recycler = findViewById(R.id.list)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
        recycler.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateSpan()
        }
        findViewById<View>(R.id.btnUp).setOnClickListener { goUp() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { refreshButton() }
        findViewById<View>(R.id.btnSearch).setOnClickListener { searchDialog() }
        findViewById<View>(R.id.btnSort).setOnClickListener { sortDialog() }
        findViewById<View>(R.id.btnView).setOnClickListener { viewDialog() }
        findViewById<View>(R.id.btnNewText).setOnClickListener { newTextFile() }
        btnZip.setOnClickListener { guarded { zipSelected() } }
        btnHide.setOnClickListener { guarded { toggleHideSelected() } }
        btnLockItem.setOnClickListener { toggleLockSelected() }
        btnEdit.setOnClickListener { guarded { adapter.selected.firstOrNull()?.let { openEditor(it) } } }
        findViewById<View>(R.id.btnLock).setOnClickListener { lockMenu() }
        findViewById<View>(R.id.btnNet).setOnClickListener { shareNetDialog() }
        updateNetIcon()
        findViewById<View>(R.id.btnHidden).setOnClickListener { toggleHidden() }
        findViewById<View>(R.id.btnInfo).setOnClickListener { showAbout() }
        findViewById<View>(R.id.titleBox).setOnClickListener { showAbout() }
        updateHiddenIcon()
        findViewById<View>(R.id.btnAll).setOnClickListener { adapter.selectAll() }
        btnNone.setOnClickListener { adapter.clearSelection() }
        btnCopy.setOnClickListener { guarded { copySelected(false) } }
        btnCut.setOnClickListener { guarded { copySelected(true) } }
        btnPaste.setOnClickListener { pasteHere() }
        btnShare.setOnClickListener { guarded { shareSelected() } }
        btnDelete.setOnClickListener { guarded { deleteSelected() } }
        findViewById<View>(R.id.btnNewFolder).setOnClickListener { newFolder() }
        btnExtract.setOnClickListener { guarded { extractSelected() } }
        btnRename.setOnClickListener { guarded { renameSelected() } }

        sidebar = findViewById(R.id.sidebar)
        divider = findViewById(R.id.divider)
        placesBox = findViewById(R.id.placesBox)
        storageBox = findViewById(R.id.storageBox)
        val places = listOf(Triple("Penyimpanan internal", root, R.drawable.ic_storage)) + listOf(
            Triple("Download", File(root, "Download"), R.drawable.ic_download),
            Triple("DCIM", File(root, "DCIM"), R.drawable.ic_image),
            Triple("Documents", File(root, "Documents"), R.drawable.ic_file),
            Triple("Pictures", File(root, "Pictures"), R.drawable.ic_image),
            Triple("Music", File(root, "Music"), R.drawable.ic_audio),
            Triple("Movies", File(root, "Movies"), R.drawable.ic_video)
        )
        places.filter { it.second.exists() }.forEach { (label, dir, icon) ->
            val v = layoutInflater.inflate(R.layout.item_place, placesBox, false)
            v.findViewById<TextView>(R.id.placeLabel).text = label
            v.findViewById<ImageView>(R.id.placeIcon).setImageResource(icon)
            v.setOnClickListener { openDir(dir); if (compact) setSidebarVisible(false) }
            // Tekan lama lokasi = buka di tab baru
            v.setOnLongClickListener { openInNewTab(dir); true }
            attachDropTarget(v) { dir }
            placesBox.addView(v)
            placeViews.add(Pair(v, dir))
        }

        // Kategori file (dokumen, gambar, video, ...) di panel kiri
        val catHeader = TextView(this).apply {
            text = "KATEGORI"; textSize = 11f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFF8A96A6.toInt()); letterSpacing = 0.1f
            setPadding(dp(20), dp(14), 0, dp(6))
        }
        placesBox.addView(catHeader)
        categories.forEachIndexed { i, c ->
            val v = layoutInflater.inflate(R.layout.item_place, placesBox, false)
            v.findViewById<TextView>(R.id.placeLabel).text = c.label
            v.findViewById<ImageView>(R.id.placeIcon).setImageResource(c.icon)
            v.setOnClickListener { openCategory(i); if (compact) setSidebarVisible(false) }
            placesBox.addView(v)
            categoryViews.add(v)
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
                else if (virtualTitle != null || !isTopLevel(current)) goUp() else finish()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        updateNetIcon()
        updateStorage()
        if (hasAccess()) {
            if (!loaded) load(current)
            else if (needRefresh) { needRefresh = false; refreshAfterChange() }
        }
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

    // ---------------- Pilihan tampilan (daftar / kotak) ----------------

    private fun isMediaContext(): Boolean {
        val c = virtualCat
        return virtualTitle != null && c >= 0 && c < categories.size &&
            (categories[c].label == "Gambar" || categories[c].label == "Video")
    }

    private fun viewKey() = if (isMediaContext()) "viewMedia" else "viewMain"

    // Gambar & Video: default kotak sedang. Folder biasa: default daftar.
    private fun currentViewMode() = prefs.getInt(viewKey(), if (isMediaContext()) 2 else 0)

    private fun tileDp(mode: Int) = when (mode) { 1 -> 84; 2 -> 120; else -> 180 }

    private fun spanFor(mode: Int): Int {
        val w = recycler.width
        return if (w <= 0) 3 else maxOf(2, w / dp(tileDp(mode)))
    }

    private fun applyViewMode() {
        val mode = currentViewMode()
        adapter.viewMode = mode
        adapter.thumbPx = when (mode) { 0 -> 96; 1 -> 160; 2 -> 240; else -> 340 }
        findViewById<View>(R.id.headerRow).visibility = if (mode == 0) View.VISIBLE else View.GONE
        if (mode == 0) {
            if (recycler.layoutManager is GridLayoutManager) recycler.layoutManager = LinearLayoutManager(this)
        } else {
            val gm = (recycler.layoutManager as? GridLayoutManager)
                ?: GridLayoutManager(this, 3).also { recycler.layoutManager = it }
            gm.spanCount = spanFor(mode)
        }
    }

    private fun updateSpan() {
        val m = adapter.viewMode
        if (m != 0) (recycler.layoutManager as? GridLayoutManager)?.spanCount = spanFor(m)
    }

    private fun viewDialog() {
        val key = viewKey()
        val title = if (isMediaContext()) "Tampilan Gambar & Video" else "Tampilan daftar file"
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(arrayOf("Daftar", "Kotak kecil", "Kotak sedang", "Kotak besar"), currentViewMode()) { d, which ->
                prefs.edit().putInt(key, which).apply()
                d.dismiss()
                applyViewMode()
                adapter.notifyDataSetChanged()
            }.show()
    }

    // ---------------- Pencarian, kategori, urutan ----------------

    private fun progress(title: String) = AlertDialog.Builder(this).setTitle(title)
        .setMessage("Mohon tunggu").setCancelable(false).show()

    private fun walkFiles(base: File, includeHidden: Boolean = showHidden): Sequence<File> = base.walkTopDown().onEnter { d ->
        d.path == base.path || ((includeHidden || !d.name.startsWith(".")) &&
            !(d.parentFile?.path == root.path && d.name == "Android"))
    }

    /** Tampilkan file dari banyak lokasi sebagai satu daftar (hasil cari / kategori). */
    private fun showVirtual(base: String, files: List<File>, cat: Int = -1) {
        virtualTitle = base; virtualFiles = files; virtualCat = cat
        val list = files.filter { showHidden || !it.name.startsWith(".") }
            .sortedWith(compareBy<File> { !it.isDirectory }.then(comparator()))
        pathText.text = base + " (" + list.size + ")"
        emptyText.text = "Tidak ada hasil"
        emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        adapter.showPath = true
        applyViewMode()
        adapter.submit(list)
        updateHeaders()
        placeViews.forEach { it.first.isActivated = false }
        categoryViews.forEachIndexed { i, v -> v.isActivated = (i == cat) }
    }

    private fun resort() {
        val t = virtualTitle
        if (t != null) showVirtual(t, virtualFiles, virtualCat) else load(current)
    }

    private fun refreshAfterChange() {
        indexDirty = true
        val t = virtualTitle
        if (t == null) load(current)
        else { virtualFiles = virtualFiles.filter { it.exists() }; showVirtual(t, virtualFiles, virtualCat) }
    }

    private fun searchDialog() {
        val input = EditText(this).apply { hint = "Nama file atau folder"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Cari file").setView(input)
            .setPositiveButton("Di folder ini") { _, _ -> runSearch(input.text.toString().trim(), current) }
            .setNeutralButton("Seluruh penyimpanan") { _, _ -> runSearch(input.text.toString().trim(), root) }
            .setNegativeButton("Batal", null).show()
    }

    private fun runSearch(q: String, base: File) {
        if (q.isEmpty()) { toast("Ketik kata kunci pencarian"); return }
        val dlg = progress("Mencari \"" + q + "\"...")
        Thread {
            val res = try {
                walkFiles(base).filter { it.path != base.path && it.name.contains(q, ignoreCase = true) &&
                    (showHidden || !it.name.startsWith(".")) }
                    .take(5000).toList()
            } catch (e: Throwable) { emptyList() }
            runOnUiThread { dlg.dismiss(); showVirtual("Hasil: \"" + q + "\"", res) }
        }.start()
    }

    private fun openCategory(i: Int) {
        val c = categories[i]
        if (c.label == "Terbaru") { sortKey = 1; asc = false }
        if (c.label == "Besar") { sortKey = 3; asc = false }
        val idx = catIndex
        if (idx != null && i < idx.size) {
            // Tampil instan dari cache, lalu segarkan di latar belakang jika sudah lama/ada perubahan
            showVirtual(c.label, idx[i].filter { it.exists() }, i)
            if (indexDirty || System.currentTimeMillis() - indexTime > 5 * 60 * 1000L) rescanIndex(i, true)
        } else rescanIndex(i, false)
    }

    private fun rescanIndex(show: Int, silent: Boolean) {
        if (scanning) { if (!silent) toast("Sedang memindai, coba lagi sebentar"); return }
        scanning = true
        val dlg = if (silent) null else progress("Memindai penyimpanan...")
        Thread {
            val res = try { buildIndex() } catch (e: Throwable) { null }
            if (res != null) saveIndex(res)
            runOnUiThread {
                scanning = false
                dlg?.dismiss()
                if (res != null) {
                    catIndex = res; indexTime = System.currentTimeMillis(); indexDirty = false
                    val sameView = virtualTitle != null && virtualCat == show
                    if (!silent || (sameView && adapter.selected.isEmpty())) {
                        showVirtual(categories[show].label, res[show], show)
                    }
                }
            }
        }.start()
    }

    /** Satu kali pindai penyimpanan untuk semua kategori sekaligus. */
    private fun buildIndex(): List<List<File>> {
        recentCutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        val cats = categories
        val lists = cats.map { mutableListOf<File>() }
        for (f in walkFiles(root, false)) {
            if (!f.isFile) continue
            for (i in cats.indices) {
                val l = lists[i]
                if (l.size < 20000 && cats[i].match(f)) l.add(f)
            }
        }
        return lists.mapIndexed { i, l ->
            when (cats[i].label) {
                "Terbaru" -> l.sortedByDescending { it.lastModified() }.take(1000)
                "Besar" -> l.sortedByDescending { it.length() }.take(500)
                else -> l.take(5000)
            }
        }
    }

    private val indexFile by lazy { File(cacheDir, "index.txt") }

    private fun saveIndex(idx: List<List<File>>) {
        try {
            indexFile.bufferedWriter().use { w ->
                idx.forEachIndexed { i, l -> l.forEach { w.write("$i\t${it.path}\n") } }
            }
        } catch (e: Exception) { }
    }

    private fun loadIndexFromDisk() {
        try {
            if (!indexFile.exists()) return
            val lists = categories.map { mutableListOf<File>() }
            indexFile.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) {
                    val i = line.substring(0, tab).toIntOrNull()
                    if (i != null && i in lists.indices) lists[i].add(File(line.substring(tab + 1)))
                }
            }
            val t = indexFile.lastModified()
            runOnUiThread { if (catIndex == null) { catIndex = lists; indexTime = t } }
        } catch (e: Exception) { }
    }

    private fun refreshButton() {
        if (virtualTitle != null && virtualCat >= 0) rescanIndex(virtualCat, false) else refreshAfterChange()
    }

    // ---------------- File tersembunyi ----------------

    private fun updateHiddenIcon() {
        val b = findViewById<ImageButton>(R.id.btnHidden)
        b.setImageResource(if (showHidden) R.drawable.ic_visibility else R.drawable.ic_visibility_off)
        b.imageTintList = ColorStateList.valueOf(if (showHidden) 0xFF2F80ED.toInt() else 0xFF1F3A5F.toInt())
    }

    private fun toggleHidden() {
        showHidden = !showHidden
        prefs.edit().putBoolean("showHidden", showHidden).apply()
        updateHiddenIcon()
        Toast.makeText(this, if (showHidden) "File tersembunyi ditampilkan" else "File tersembunyi disembunyikan",
            Toast.LENGTH_SHORT).show()
        resort()
    }

    /** Sembunyikan = tambah titik di depan nama (.nama). Munculkan = hapus titik tersebut. */
    private fun toggleHideSelected() {
        val items = adapter.selected.toList()
        if (items.isEmpty()) return
        val unhide = items.all { it.name.startsWith(".") }
        var n = 0
        var failed = 0
        for (f in items) {
            if (!unhide && f.name.startsWith(".")) continue
            val newName = if (unhide) f.name.trimStart('.') else "." + f.name
            if (newName.isEmpty()) continue
            val t = File(f.parentFile, newName)
            if (t.exists()) { failed++; continue }
            if (f.renameTo(t)) { n++; relock(f.path, t.path); virtualFiles = virtualFiles.map { if (it == f) t else it } } else failed++
        }
        refreshAfterChange()
        var msg = "$n item " + (if (unhide) "dimunculkan" else "disembunyikan")
        if (failed > 0) msg += ", $failed gagal"
        if (!unhide && !showHidden) msg += ". Tekan ikon mata untuk melihatnya"
        toast(msg)
    }

    // ---------------- Kunci (PIN) ----------------

    private fun hasPin() = prefs.getString("pin_hash", null) != null

    private fun hashPin(pin: String, salt: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun saveLocked() { prefs.edit().putStringSet("locked", HashSet(lockedSet)).apply() }

    private fun isLocked(f: File): Boolean =
        lockedSet.isNotEmpty() && lockedSet.any { f.path == it || f.path.startsWith("$it/") }

    private fun sessionOpen() = System.currentTimeMillis() < unlockedUntil

    private fun pinInput(h: String): EditText = EditText(this).apply {
        hint = h
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        setSingleLine()
    }

    /** Minta PIN (jika perlu) lalu jalankan [action]. Setelah PIN benar, sesi terbuka 5 menit. */
    private fun requirePin(force: Boolean = false, action: () -> Unit) {
        if (!hasPin() || (!force && sessionOpen())) { action(); return }
        val now = System.currentTimeMillis()
        if (now < pinBlockedUntil) {
            toast("Terlalu banyak percobaan. Coba lagi " + ((pinBlockedUntil - now) / 1000 + 1) + " detik lagi"); return
        }
        val input = pinInput("PIN")
        AlertDialog.Builder(this).setTitle("Masukkan PIN").setView(input)
            .setPositiveButton("Buka") { _, _ ->
                val ok = hashPin(input.text.toString(), prefs.getString("pin_salt", "") ?: "") ==
                    prefs.getString("pin_hash", "")
                if (ok) {
                    pinFails = 0
                    unlockedUntil = System.currentTimeMillis() + 5 * 60 * 1000L
                    action()
                } else {
                    pinFails++
                    if (pinFails >= 5) {
                        pinFails = 0; pinBlockedUntil = System.currentTimeMillis() + 30000L
                        toast("PIN salah 5 kali. Tunggu 30 detik")
                    } else toast("PIN salah")
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun createPin(onDone: () -> Unit) {
        val p1 = pinInput("PIN baru (4-8 angka)")
        val p2 = pinInput("Ulangi PIN")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(p1); addView(p2)
        }
        AlertDialog.Builder(this).setTitle("Buat PIN")
            .setMessage("PIN melindungi akses ke item terkunci lewat aplikasi TABFile. File tidak dienkripsi.")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val a = p1.text.toString()
                val b = p2.text.toString()
                if (a.length < 4 || a.length > 8) { toast("PIN harus 4-8 angka"); return@setPositiveButton }
                if (a != b) { toast("PIN tidak sama"); return@setPositiveButton }
                val salt = java.util.UUID.randomUUID().toString()
                prefs.edit().putString("pin_salt", salt).putString("pin_hash", hashPin(a, salt)).apply()
                unlockedUntil = System.currentTimeMillis() + 5 * 60 * 1000L
                toast("PIN disimpan")
                onDone()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun lockMenu() {
        if (!hasPin()) { createPin { }; return }
        AlertDialog.Builder(this).setTitle("Kunci")
            .setItems(arrayOf("Kunci sekarang (akhiri sesi)", "Ubah PIN")) { _, which ->
                if (which == 0) { unlockedUntil = 0L; toast("Sesi dikunci kembali") }
                else requirePin(true) { createPin { } }
            }
            .setNegativeButton("Tutup", null).show()
    }

    /** Jalankan [action]; bila ada item terpilih yang terkunci, minta PIN dulu. */
    private fun guarded(action: () -> Unit) {
        if (adapter.selected.any { isLocked(it) }) requirePin { action() } else action()
    }

    private fun toggleLockSelected() {
        val items = adapter.selected.toList()
        if (items.isEmpty()) return
        if (!items.all { lockedSet.contains(it.path) }) {
            val doLock = {
                items.forEach { lockedSet.add(it.path) }
                saveLocked()
                adapter.clearSelection()
                toast(items.size.toString() + " item dikunci")
            }
            if (!hasPin()) createPin { doLock() } else doLock()
        } else {
            requirePin(true) {
                items.forEach { lockedSet.remove(it.path) }
                saveLocked()
                adapter.clearSelection()
                toast("Kunci dibuka untuk " + items.size + " item")
            }
        }
    }

    /** Perbarui daftar kunci saat item diganti nama / dipindah. */
    private fun relock(old: String, new: String) {
        val upd = lockedSet.filter { it == old || it.startsWith("$old/") }
        if (upd.isEmpty()) return
        upd.forEach { lockedSet.remove(it); lockedSet.add(new + it.removePrefix(old)) }
        saveLocked()
    }

    private fun openDir(dir: File) {
        if (isLocked(dir)) requirePin { load(dir) } else load(dir)
    }

    // ---------------- Buka HTML di browser ----------------

    private fun openInBrowser(f: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/html")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(intent, "Buka dengan browser")) }
        catch (e: ActivityNotFoundException) { toast("Tidak ada browser terpasang") }
    }

    // ---------------- Penampil foto & video bawaan ----------------

    /** Buka foto/video di penampil bawaan; geser untuk foto/video lain di daftar yang sama. */
    private fun openViewer(f: File) {
        var list = adapter.snapshot().filter {
            it.isFile && (Media.isImage(it) || Media.isVideo(it)) && (it == f || !isLocked(it) || sessionOpen())
        }
        if (!list.contains(f)) list = listOf(f)
        MediaSession.items = list
        startActivity(Intent(this, ViewerActivity::class.java).putExtra("index", list.indexOf(f)))
    }

    // ---------------- Berbagi lewat jaringan lokal (Wi-Fi / hotspot) ----------------

    private val shareHandler = Handler(Looper.getMainLooper())
    private var shareTicker: Runnable? = null

    private fun updateNetIcon() {
        val b = findViewById<ImageButton>(R.id.btnNet)
        b.imageTintList = ColorStateList.valueOf(if (ShareHost.running) 0xFF2ECC71.toInt() else 0xFFFFFFFF.toInt())
    }

    private fun roundBg(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun txt(text: String, sp: Float, color: Int, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            typeface = Typeface.create(if (mono) Typeface.MONOSPACE else Typeface.DEFAULT,
                if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun pill(text: String, fill: Int, fg: Int, stroke: Int? = null, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(fg)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundBg(fill, 10, stroke)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun vlp(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun sectionCard(title: String?, vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundBg(0xFFF3F6FA.toInt(), 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        if (title != null) addView(txt(title, 12f, 0xFF5F6B7A.toInt(), true))
        views.forEach { addView(it) }
    }

    private fun shareHeader(title: String, subtitle: String, color: Int): View {
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_wifi)
            imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            background = roundBg(color, 24)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(txt(title, 18f, 0xFF1B2430.toInt(), true))
            addView(txt(subtitle, 12f, 0xFF5F6B7A.toInt()))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        }
    }

    private fun shareNetDialog() {
        val holder = FrameLayout(this)
        val scroll = ScrollView(this).apply { addView(holder) }
        val dlg = AlertDialog.Builder(this).setView(scroll).create()
        dlg.setOnDismissListener {
            shareTicker?.let { shareHandler.removeCallbacks(it) }
            shareTicker = null
        }
        var render: () -> Unit = {}
        render = {
            holder.removeAllViews()
            holder.addView(
                if (ShareHost.running) shareRunningView(dlg) { render() }
                else shareConfigView(dlg) { render() }
            )
        }
        render()
        dlg.show()
    }

    private fun shareConfigView(dlg: AlertDialog, onStarted: () -> Unit): View {
        val eps = NetUtil.endpoints()
        val dirHere = if (virtualTitle == null && !inCache(current)) current else root
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        box.addView(shareHeader("Berbagi lewat Wi-Fi / Hotspot",
            "Kirim dan terima file dari PC atau HP lain tanpa kabel", 0xFF1F3A5F.toInt()))

        // Status jaringan
        val net = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(if (eps.isEmpty()) 0xFFFFF4E5.toInt() else 0xFFE8F5EC.toInt(), 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        if (eps.isEmpty()) {
            net.addView(txt("Tidak ada jaringan lokal terdeteksi.\nSambungkan ke Wi-Fi atau aktifkan hotspot lebih dulu.",
                13f, 0xFF9A5B00.toInt()))
        } else {
            net.addView(txt("Jaringan terdeteksi", 12f, 0xFF2E7D32.toInt(), true))
            eps.forEach { net.addView(txt("\u25CF " + it.label + "   " + it.ip, 14f, 0xFF1B2430.toInt(), false, true)) }
        }
        box.addView(net, vlp(14))

        // Folder
        val rbHere = RadioButton(this).apply { id = View.generateViewId(); text = "Folder ini: " + tabTitle(dirHere); textSize = 14f }
        val rbAll = RadioButton(this).apply { id = View.generateViewId(); text = "Seluruh penyimpanan internal"; textSize = 14f }
        val rg = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL; addView(rbHere); addView(rbAll) }
        rbHere.isChecked = true
        box.addView(sectionCard("FOLDER YANG DIBAGIKAN", rg), vlp(12))

        // Keamanan
        val pass = EditText(this).apply {
            hint = "Kata sandi (kosong = tanpa sandi)"
            setText((java.security.SecureRandom().nextInt(900000) + 100000).toString())
            setSingleLine(); textSize = 15f; typeface = Typeface.MONOSPACE
        }
        val rnd = pill("Acak", 0xFFE8EEF7.toInt(), 0xFF1F3A5F.toInt()) {
            pass.setText((java.security.SecureRandom().nextInt(900000) + 100000).toString())
        }
        val passRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(pass, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rnd, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        val sw = SwitchCompat(this).apply { text = "Izinkan unggah, folder baru & hapus"; textSize = 14f }
        box.addView(sectionCard("KEAMANAN", passRow, sw), vlp(12))

        box.addView(txt("Buka alamat di browser perangkat lain yang tersambung ke jaringan yang sama. " +
            "Koneksi HTTP tidak terenkripsi, gunakan hanya di jaringan yang Anda percaya.",
            11.5f, 0xFF5F6B7A.toInt()), vlp(12))

        val cancel = pill("Batal", 0x00FFFFFF, 0xFF1F3A5F.toInt(), 0xFFB8C2CF.toInt()) { dlg.dismiss() }
        val start = pill("Mulai berbagi", if (eps.isEmpty()) 0xFFB0BAC8.toInt() else 0xFF2E9E5B.toInt(), 0xFFFFFFFF.toInt()) {
            if (eps.isEmpty()) {
                toast("Sambungkan ke Wi-Fi atau aktifkan hotspot dulu")
            } else {
                startShare(if (rbAll.isChecked) root else dirHere, pass.text.toString().trim(), sw.isChecked, onStarted)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(start, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { marginStart = dp(10) })
        }
        box.addView(row, vlp(16))
        return box
    }

    private fun startShare(dir: File, pw: String, write: Boolean, onOk: () -> Unit) {
        if (pw.isEmpty() && write) { toast("Isi kata sandi jika mengizinkan unggah/hapus"); return }
        val doStart = {
            val err = ShareHost.start(applicationContext, dir, if (pw.isEmpty()) null else pw, write)
            if (err != null) toast("Gagal memulai server: $err")
            else {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
                }
                ContextCompat.startForegroundService(this, Intent(this, ShareService::class.java))
                updateNetIcon()
                onOk()
            }
        }
        if (isLocked(dir)) requirePin { doStart() } else doStart()
    }

    private fun shareRunningView(dlg: AlertDialog, onStopped: () -> Unit): View {
        val s = ShareHost.server ?: return View(this)
        val eps = NetUtil.endpoints()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        box.addView(shareHeader("Berbagi aktif", "Buka salah satu alamat di bawah dari perangkat lain", 0xFF2E9E5B.toInt()))

        if (eps.isEmpty()) {
            box.addView(sectionCard(null, txt("Jaringan tidak terdeteksi. Pastikan Wi-Fi/hotspot masih aktif.",
                13f, 0xFF9A5B00.toInt())), vlp(14))
        }
        eps.forEach { ep ->
            val url = "http://" + ep.ip + ":" + s.port
            val urlTv = txt(url, 18f, 0xFF1F3A5F.toInt(), true, true).apply { setTextIsSelectable(true) }
            val copy = pill("Salin", 0xFF1F3A5F.toInt(), 0xFFFFFFFF.toInt()) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("alamat", url))
                toast("Alamat disalin")
            }
            val share = pill("Bagikan", 0xFFE8EEF7.toInt(), 0xFF1F3A5F.toInt()) {
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Bagikan alamat"))
            }
            val btns = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
                addView(copy)
                addView(share, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            }
            box.addView(sectionCard(ep.label + "  (" + ep.iface + ")", urlTv, btns), vlp(12))
        }

        fun infoRow(k: String, v: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(3), 0, dp(3))
            addView(txt(k, 12f, 0xFF5F6B7A.toInt()), LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(txt(v, 13f, 0xFF1B2430.toInt()).apply { setTextIsSelectable(true) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(sectionCard("PENGATURAN",
            infoRow("Folder", s.root.path),
            infoRow("Nama pengguna", "bebas (isi apa saja)"),
            infoRow("Kata sandi", s.password ?: "(tanpa kata sandi)"),
            infoRow("Mode", if (s.allowWrite) "Unduh + unggah/hapus" else "Hanya unduh")), vlp(12))

        val stats = txt("", 12f, 0xFF5F6B7A.toInt())
        box.addView(stats, vlp(12))
        val tick = object : Runnable {
            override fun run() {
                val sv = ShareHost.server ?: return
                stats.text = "Perangkat aktif: " + sv.activeClients() +
                    "   \u2022   Terkirim: " + Formatter.formatShortFileSize(this@MainActivity, sv.bytesOut.get()) +
                    "   \u2022   Diterima: " + Formatter.formatShortFileSize(this@MainActivity, sv.bytesIn.get())
                shareHandler.postDelayed(this, 1000)
            }
        }
        shareTicker?.let { shareHandler.removeCallbacks(it) }
        shareTicker = tick
        tick.run()

        val stop = pill("Hentikan", 0x00FFFFFF, 0xFFE4572E.toInt(), 0xFFE4572E.toInt()) {
            ShareHost.stop()
            stopService(Intent(this, ShareService::class.java))
            updateNetIcon()
            toast("Berbagi dihentikan")
            onStopped()
        }
        val close = pill("Tutup", 0xFF1F3A5F.toInt(), 0xFFFFFFFF.toInt()) { dlg.dismiss() }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(stop, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        }
        box.addView(row, vlp(16))
        return box
    }

    // ---------------- Tentang ----------------

    private fun showAbout() {
        val ver = (try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { null }) ?: "1.0"
        AlertDialog.Builder(this).setTitle("Tentang TABFile")
            .setMessage("TABFile v$ver\n\nOleh NOOR IRFAN\n\n" +
                "File manager bergaya Windows Explorer untuk tablet dan HP Android: multi-tab, " +
                "drag & drop file dan folder ke aplikasi lain, buka arsip (zip, rar, 7z, tar) tanpa ekstrak manual, " +
                "salin/potong/tempel, bagikan, buat zip, pencarian, kategori file, dan editor teks.\n\n" +
                "\u00A9 2026 NOOR IRFAN")
            .setPositiveButton("Tutup", null).show()
    }

    private fun sortDialog() {
        val opts = listOf(
            Triple("Nama (A-Z)", 0, true), Triple("Nama (Z-A)", 0, false),
            Triple("Tanggal (terbaru)", 1, false), Triple("Tanggal (terlama)", 1, true),
            Triple("Jenis (A-Z)", 2, true),
            Triple("Ukuran (terbesar)", 3, false), Triple("Ukuran (terkecil)", 3, true)
        )
        val checked = opts.indexOfFirst { it.second == sortKey && it.third == asc }
        AlertDialog.Builder(this).setTitle("Urutkan berdasarkan")
            .setSingleChoiceItems(opts.map { it.first }.toTypedArray(), checked) { d, which ->
                sortKey = opts[which].second; asc = opts[which].third
                d.dismiss(); resort()
            }.show()
    }

    // ---------------- Buat zip & file teks baru ----------------

    private fun uniqueName(dir: File, name: String): File {
        var t = File(dir, name)
        if (!t.exists()) return t
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (t.exists()) { t = File(dir, "$base ($i)$ext"); i++ }
        return t
    }

    private fun zipSelected() {
        val items = adapter.selected.toList()
        if (items.isEmpty()) return
        val first = items[0]
        val def = (if (items.size == 1) (if (first.isFile) first.nameWithoutExtension else first.name) else "Arsip") + ".zip"
        val input = EditText(this).apply { setText(def); setSingleLine(); setSelection(0, def.length - 4) }
        AlertDialog.Builder(this).setTitle("Buat file zip").setView(input)
            .setPositiveButton("Buat") { _, _ ->
                var name = input.text.toString().trim()
                if (name.isEmpty() || name.contains('/')) { toast("Nama tidak valid"); return@setPositiveButton }
                if (!name.lowercase().endsWith(".zip")) name += ".zip"
                val out = uniqueName(current, name)
                val dlg = progress("Membuat " + out.name + "...")
                Thread {
                    var n = 0
                    var err: String? = null
                    try {
                        ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { z ->
                            for (item in items) {
                                val base = item.parentFile ?: continue
                                for (f in item.walkTopDown()) {
                                    if (f.path == out.path) continue
                                    val rel = f.relativeTo(base).path
                                    if (f.isDirectory) { z.putNextEntry(ZipEntry("$rel/")); z.closeEntry() }
                                    else { z.putNextEntry(ZipEntry(rel)); f.inputStream().use { it.copyTo(z) }; z.closeEntry(); n++ }
                                }
                            }
                        }
                    } catch (e: Throwable) { err = e.message ?: e.javaClass.simpleName; out.delete() }
                    runOnUiThread {
                        dlg.dismiss(); indexDirty = true; load(current)
                        toast(if (err == null) "Zip dibuat: " + out.name + " ($n file)" else "Gagal membuat zip: $err")
                    }
                }.start()
            }
            .setNegativeButton("Batal", null).show()
    }

    private val textExt = setOf("txt", "md", "log", "json", "xml", "csv", "tsv", "html", "htm", "css", "js", "kt",
        "java", "py", "sh", "ini", "conf", "yml", "yaml", "properties", "gradle", "c", "cpp", "h", "sql")

    private fun isTextFile(f: File) = f.extension.lowercase() in textExt && f.length() <= 2L * 1024 * 1024

    private fun openEditor(f: File) {
        needRefresh = true
        startActivity(Intent(this, EditorActivity::class.java)
            .putExtra("path", f.path).putExtra("readonly", inCache(f)))
    }

    private fun newTextFile() {
        val input = EditText(this).apply { setText("Dokumen baru.txt"); setSingleLine(); setSelection(0, 12) }
        AlertDialog.Builder(this).setTitle("File teks baru").setView(input)
            .setPositiveButton("Buat & buka") { _, _ ->
                var name = input.text.toString().trim()
                if (name.isEmpty() || name.contains('/')) { toast("Nama tidak valid"); return@setPositiveButton }
                if (!name.contains('.')) name += ".txt"
                val f = uniqueName(current, name)
                try { f.createNewFile(); load(current); openEditor(f) }
                catch (e: Exception) { toast("Gagal membuat file: " + (e.message ?: "")) }
            }
            .setNegativeButton("Batal", null).show()
    }

    // ---------------- Info penyimpanan (panel kiri) ----------------

    private fun isTopLevel(f: File) = volumes.any { it.second.path == f.path }

    private fun storageVolumes(): List<Pair<String, File>> {
        val list = mutableListOf(Pair("Penyimpanan internal", root))
        if (Build.VERSION.SDK_INT >= 30) {
            val sm = getSystemService(StorageManager::class.java)
            for (v in sm.storageVolumes) {
                val d = v.directory
                if (d != null && !v.isPrimary && v.state == Environment.MEDIA_MOUNTED) {
                    list.add(Pair(v.getDescription(this), d))
                }
            }
        }
        return list
    }

    /** Pair(total, tersedia) dalam byte, atau null jika gagal dibaca. */
    private fun diskStats(dir: File): Pair<Long, Long>? = try {
        val st = StatFs(dir.path)
        Pair(st.blockCountLong * st.blockSizeLong, st.availableBlocksLong * st.blockSizeLong)
    } catch (e: Exception) { null }

    private fun updateStorage() {
        volumes = storageVolumes()
        storageBox.removeAllViews()
        val best = volumes.filter { current.path == it.second.path || current.path.startsWith(it.second.path + "/") }
            .maxByOrNull { it.second.path.length }
        for (vol in volumes) {
            val (label, dir) = vol
            val (total, free) = diskStats(dir) ?: continue
            val used = total - free
            val frac = if (total > 0) used.toDouble() / total else 0.0
            val v = layoutInflater.inflate(R.layout.item_storage, storageBox, false)
            v.findViewById<TextView>(R.id.storageName).text = label
            val bar = v.findViewById<ProgressBar>(R.id.storageBar)
            bar.progress = (frac * 1000).toInt()
            bar.progressTintList = ColorStateList.valueOf(
                when { frac > 0.9 -> 0xFFE4572E.toInt(); frac > 0.75 -> 0xFFF5A800.toInt(); else -> 0xFF2F80ED.toInt() })
            v.findViewById<TextView>(R.id.storageText).text =
                Formatter.formatFileSize(this, used) + " terpakai dari " + Formatter.formatFileSize(this, total) +
                    "\nTersedia " + Formatter.formatFileSize(this, free)
            v.isActivated = (vol === best)
            v.setOnClickListener { openDir(dir); if (compact) setSidebarVisible(false) }
            storageBox.addView(v)
        }
    }

    // ---------------- Tab ----------------

    private fun renderTabs() {
        tabContainer.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val v = layoutInflater.inflate(R.layout.item_tab, tabContainer, false)
            v.findViewById<TextView>(R.id.tabTitle).text =
                tabTitle(t.dir)
            val close = v.findViewById<View>(R.id.tabClose)
            close.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
            close.setOnClickListener { closeTab(i) }
            v.isActivated = (i == activeTab)
            v.setOnClickListener { switchTab(i) }
            attachDropTarget(v) { tabs.getOrNull(i)?.dir ?: current }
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
        virtualTitle = null
        adapter.showPath = false
        emptyText.text = "Folder ini kosong"
        categoryViews.forEach { it.isActivated = false }
        if (activeTab in tabs.indices) tabs[activeTab].dir = dir
        renderTabs()
        val list = (dir.listFiles()?.toList() ?: emptyList())
            .filter { showHidden || !it.name.startsWith(".") }
            .sortedWith(compareBy<File> { !it.isDirectory }.then(comparator()))
        pathText.text = displayPath(dir)
        emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        applyViewMode()
        adapter.submit(list)
        updateHeaders()
        updateStorage()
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
        if (virtualTitle != null) { load(current); return }
        val r = archiveRootOf(current)
        if (r != null && r.path == current.path) {
            // Dari isi arsip kembali ke folder tempat file arsip berada
            load(archiveOf[r.path]?.parentFile ?: root); return
        }
        if (!isTopLevel(current)) current.parentFile?.let { load(it) }
    }

    private fun updateStatus(sel: Int) {
        val total = adapter.itemCount
        val mode = sel > 0
        val ro = inCache(current)   // sedang melihat isi arsip (hanya-baca)
        val virt = virtualTitle != null
        findViewById<View>(R.id.btnNewFolder).isEnabled = !ro && !virt
        findViewById<View>(R.id.btnNewText).isEnabled = !ro && !virt
        btnZip.isEnabled = mode && !ro && !virt
        btnHide.isEnabled = mode && !ro
        btnLockItem.isEnabled = mode && !ro
        btnLockItem.text = if (mode && adapter.selected.all { lockedSet.contains(it.path) }) "Buka kunci" else "Kunci"
        btnEdit.isEnabled = sel == 1 && isTextFile(adapter.selected.first())
        btnHide.text = if (mode && adapter.selected.all { it.name.startsWith(".") }) "Munculkan" else "Sembunyikan"
        selectionText.text = if (mode) "$sel dipilih" else ""
        btnCopy.isEnabled = mode
        btnShare.isEnabled = mode
        btnDelete.isEnabled = mode && !ro
        btnCut.isEnabled = mode && !ro
        btnNone.isEnabled = mode
        btnPaste.isEnabled = clipFiles.isNotEmpty() && !ro && !virt
        btnRename.isEnabled = sel == 1 && !ro
        btnExtract.isEnabled = !ro && adapter.selected.any { it.isFile && Archives.isArchive(it) }
        // Header "Nama" ikut bergeser saat checkbox muncul/hilang
        headers[0].setPaddingRelative(dp(if (mode) 88 else 48), 0, 0, 0)
        val clip = if (clipFiles.isNotEmpty())
            "  \u2022  Clipboard: ${clipFiles.size} item (${if (clipCut) "potong" else "salin"})" else ""
        statusText.text = if (mode)
            "$sel dari $total item dipilih  \u2022  tekan lama item terpilih untuk menyeret (ke tab atau aplikasi lain)$clip"
        else "$total item  \u2022  tekan lama file/folder untuk memilih$clip"
        if (ro) statusText.text = "Isi arsip (hanya-baca)  •  pilih file lalu Salin, atau seret ke tab lain"
        if (virt && !mode) statusText.text = "$total hasil  •  ketuk untuk membuka, tekan lama untuk memilih"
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
        if (inCache(current)) { toast("Isi arsip hanya-baca, tidak bisa ditempel di sini"); return }
        val cut = clipCut
        transfer(clipFiles, current, cut) { if (cut) clipFiles = emptyList() }
    }

    /** Salin/pindahkan [files] ke folder [dest] di thread latar belakang. */
    private fun transfer(files: List<File>, dest: File, cut: Boolean, onDone: () -> Unit = {}) {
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
                    if (ok) { n++; if (cut) relock(src.path, target.path) } else errors.add("${src.name}: gagal")
                } catch (e: Throwable) {
                    errors.add("${src.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            runOnUiThread {
                dlg.dismiss()
                onDone()
                refreshAfterChange()
                toast(if (errors.isEmpty()) "Selesai: $n item ${if (cut) "dipindahkan" else "disalin"}"
                      else "Selesai ($n item). Gagal: " + errors.joinToString("; "))
            }
        }.start()
    }

    // ---------------- Drag & drop ke tab / lokasi ----------------

    private fun attachDropTarget(v: View, destProvider: () -> File) {
        v.setOnDragListener { view, e ->
            when (e.action) {
                // Hanya terima drag dari dalam aplikasi ini (localState berisi daftar file)
                DragEvent.ACTION_DRAG_STARTED -> e.localState is List<*>
                DragEvent.ACTION_DRAG_ENTERED -> { view.alpha = 0.55f; true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { view.alpha = 1f; true }
                DragEvent.ACTION_DROP -> {
                    view.alpha = 1f
                    val files = (e.localState as? List<*>)?.filterIsInstance<File>() ?: emptyList()
                    if (files.isNotEmpty()) dropFiles(files, destProvider())
                    true
                }
                else -> true
            }
        }
    }

    private fun dropFiles(files: List<File>, dest: File) {
        if (inCache(dest)) { toast("Isi arsip hanya-baca, tidak bisa menaruh file di sini"); return }
        // File dari dalam arsip hanya bisa disalin
        if (files.any { inCache(it) }) { transfer(files, dest, false); return }
        AlertDialog.Builder(this).setTitle("${files.size} item ke \"${tabTitle(dest)}\"")
            .setItems(arrayOf("Salin ke sini", "Pindahkan ke sini")) { _, which -> transfer(files, dest, which == 1) }
            .setNegativeButton("Batal", null).show()
    }

    // ---------------- Buka arsip tanpa ekstrak manual ----------------

    private fun inCache(f: File) = f.path.startsWith(arcRoot.path + File.separator)

    private fun archiveRootOf(dir: File): File? {
        var d: File? = dir
        while (d != null) {
            if (archiveOf.containsKey(d.path)) return d
            d = d.parentFile
        }
        return null
    }

    private fun displayPath(dir: File): String {
        val r = archiveRootOf(dir) ?: return dir.path
        val arc = archiveOf[r.path] ?: return dir.path
        return displayPath(arc) + dir.path.removePrefix(r.path)
    }

    private fun tabTitle(dir: File): String {
        if (dir.path == root.path) return "Penyimpanan internal"
        archiveOf[dir.path]?.let { return it.name }
        return dir.name
    }

    /** Isi arsip diekstrak otomatis ke cache sementara lalu ditampilkan seperti folder (hanya-baca). */
    private fun openArchive(f: File) {
        val key = Integer.toHexString("${f.path}|${f.lastModified()}|${f.length()}".hashCode())
        val dir = File(arcRoot, key)
        val done = File(arcRoot, "$key.done")
        archiveOf[dir.path] = f
        if (done.exists() && dir.exists()) { load(dir); return }
        val dlg = AlertDialog.Builder(this).setTitle("Membuka ${f.name}...")
            .setMessage("Mohon tunggu").setCancelable(false).show()
        Thread {
            var err: String? = null
            try {
                arcRoot.mkdirs()
                dir.deleteRecursively()
                Archives.extract(f, dir)
                done.createNewFile()
            } catch (e: Throwable) {
                err = e.message ?: e.javaClass.simpleName
                dir.deleteRecursively()
            }
            runOnUiThread {
                dlg.dismiss()
                if (err == null) load(dir) else toast("Gagal membuka arsip: $err")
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
                        lockedSet.filter { !File(it).exists() }.forEach { lockedSet.remove(it) }
                        saveLocked()
                        refreshAfterChange()
                        toast(if (failed.isEmpty()) "$n item dihapus" else "$n dihapus. Gagal: " + failed.joinToString(", "))
                    }
                }.start()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun installApk(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this).setTitle("Izin instal diperlukan")
                .setMessage("Izinkan TABFile memasang aplikasi, lalu kembali dan buka file APK ini lagi.")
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
        if (isLocked(f)) requirePin { openItemChecked(f) } else openItemChecked(f)
    }

    private fun openItemChecked(f: File) {
        if (f.isDirectory) { load(f); return }
        if (f.extension.equals("apk", ignoreCase = true)) { installApk(f); return }
        if (Archives.isArchive(f)) { openArchive(f); return }
        if (Media.isImage(f) || Media.isVideo(f)) { openViewer(f); return }
        if (f.extension.lowercase() in setOf("html", "htm")) { openInBrowser(f); return }
        if (isTextFile(f)) { openEditor(f); return }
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
        if (hasPin() && !sessionOpen() && items.any { isLocked(it) }) {
            requirePin { toast("Terbuka 5 menit. Silakan seret lagi") }
            return
        }
        val files = items.flatMap { if (it.isDirectory) it.walkTopDown().filter { f -> f.isFile }.toList() else listOf(it) }
            .distinct().take(500)
        if (files.isEmpty()) {
            Toast.makeText(this, "Tidak ada file untuk diseret (folder kosong)", Toast.LENGTH_SHORT).show(); return
        }
        val uris = files.map { FileProvider.getUriForFile(this, "$packageName.fileprovider", it) }
        val clip = ClipData(ClipDescription("files", arrayOf(mimeOf(files[0]))), ClipData.Item(uris[0]))
        for (i in 1 until uris.size) clip.addItem(contentResolver, ClipData.Item(uris[i]))
        val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
        view.startDragAndDrop(clip, View.DragShadowBuilder(view), items, flags)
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
            if (f.renameTo(target)) { relock(f.path, target.path); virtualFiles = virtualFiles.map { if (it == f) target else it }; refreshAfterChange() } else toast("Gagal mengubah nama")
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
                dlg.dismiss(); refreshAfterChange()
                toast(if (errors.isEmpty()) "Selesai: $total file diekstrak" else "Selesai ($total file). Gagal: " + errors.joinToString("; "))
            }
        }.start()
    }
}
