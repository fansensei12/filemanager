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

    private val root: File = Environment.getExternalStorageDirectory()
    private var current: File = root
    private var loaded = false
    private var asked = false
    private var sortKey = 0          // 0 nama, 1 tanggal, 2 jenis, 3 ukuran
    private var asc = true
    private lateinit var adapter: FileAdapter
    private lateinit var pathText: TextView
    private lateinit var statusText: TextView
    private lateinit var selectionText: TextView
    private lateinit var emptyText: TextView
    private lateinit var btnExtract: TextView
    private lateinit var btnRename: TextView
    private lateinit var headers: List<TextView>
    private val headerTitles = listOf("Nama", "Tanggal diubah", "Jenis", "Ukuran")
    private val placeViews = mutableListOf<Pair<View, File>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        pathText = findViewById(R.id.pathText)
        statusText = findViewById(R.id.statusText)
        selectionText = findViewById(R.id.selectionText)
        emptyText = findViewById(R.id.emptyText)
        btnExtract = findViewById(R.id.btnExtract)
        btnRename = findViewById(R.id.btnRename)

        headers = listOf(R.id.hName, R.id.hDate, R.id.hType, R.id.hSize).map { findViewById<TextView>(it) }
        headers.forEachIndexed { i, h ->
            h.setOnClickListener {
                if (sortKey == i) asc = !asc else { sortKey = i; asc = true }
                load(current)
            }
        }

        adapter = FileAdapter(::openItem, ::updateStatus, ::startDrag)
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }
        findViewById<View>(R.id.btnUp).setOnClickListener { goUp() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { load(current) }
        findViewById<View>(R.id.btnAll).setOnClickListener { adapter.selectAll() }
        findViewById<View>(R.id.btnNone).setOnClickListener { adapter.clearSelection() }
        btnExtract.setOnClickListener { extractSelected() }
        btnRename.setOnClickListener { renameSelected() }

        val sidebar = findViewById<LinearLayout>(R.id.sidebar)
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
            v.setOnClickListener { load(dir) }
            sidebar.addView(v)
            placeViews.add(Pair(v, dir))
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
        selectionText.text = if (sel > 0) "$sel dipilih" else ""
        btnRename.isEnabled = sel == 1
        btnExtract.isEnabled = adapter.selected.any { it.isFile && Archives.isArchive(it) }
        statusText.text = if (sel > 0)
            "$sel dari $total item dipilih  \u2022  tekan lama item terpilih lalu seret ke aplikasi lain"
        else "$total item  \u2022  tekan lama file/folder untuk menyeretnya ke aplikasi lain"
    }

    private fun mimeOf(f: File) = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    private fun openItem(f: File) {
        if (f.isDirectory) { load(f); return }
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
