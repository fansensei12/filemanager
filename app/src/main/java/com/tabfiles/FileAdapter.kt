package com.tabfiles

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileAdapter(
    private val onOpen: (File) -> Unit,
    private val onSelectionChanged: (Int) -> Unit,
    private val onDrag: (View, List<File>) -> Unit,
    private val compact: Boolean = false
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<File> = emptyList()
    val selected = linkedSetOf<File>()
    var showPath = false                         // mode daftar hasil: tampilkan folder asal
    var isLocked: (File) -> Boolean = { false }  // lencana gembok
    var viewMode = 0                             // 0 daftar, 1..3 kotak (kecil/sedang/besar)
    var thumbPx = 96                             // ukuran thumbnail yang diminta
    private val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    private class Kind(val label: String, val icon: Int, val fg: Int, val bg: Int, val colored: Boolean = false)

    private val imageExt = Media.imageExt
    private val videoExt = Media.videoExt
    private val audioExt = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus")
    private val wordExt = setOf("doc", "docx", "odt", "rtf")
    private val sheetExt = setOf("xls", "xlsx", "ods", "csv", "tsv")
    private val slideExt = setOf("ppt", "pptx", "odp")
    private val htmlExt = setOf("html", "htm")
    private val textExt = setOf("txt", "md", "log", "json", "xml", "ini", "conf", "yml", "yaml", "properties",
        "css", "js", "kt", "java", "py", "sh", "gradle", "c", "cpp", "h", "sql")

    private fun colored(label: String, icon: Int) = Kind(label, icon, 0, 0, true)

    private fun kindOf(f: File): Kind {
        if (f.isDirectory) return Kind("Folder", R.drawable.ic_folder, 0xFFF5A800.toInt(), 0xFFFFF4D6.toInt())
        val e = f.extension.lowercase()
        val label = if (e.isEmpty()) "Berkas" else "Berkas " + e.uppercase()
        return when {
            e in wordExt -> colored("Dokumen Word", R.drawable.ic_word)
            e in sheetExt -> colored(if (e == "csv" || e == "tsv") "Berkas CSV" else "Lembar Excel", R.drawable.ic_excel)
            e in slideExt -> colored("Presentasi PowerPoint", R.drawable.ic_ppt)
            e == "pdf" -> colored("Dokumen PDF", R.drawable.ic_pdf)
            e in htmlExt -> colored("Halaman HTML", R.drawable.ic_html)
            e in textExt -> colored("Dokumen teks", R.drawable.ic_text)
            e in imageExt -> Kind(label, R.drawable.ic_image, 0xFF2E9E5B.toInt(), 0xFFE3F5EA.toInt())
            e in videoExt -> Kind(label, R.drawable.ic_video, 0xFFE4572E.toInt(), 0xFFFDE8E2.toInt())
            e in audioExt -> Kind(label, R.drawable.ic_audio, 0xFF8E44AD.toInt(), 0xFFF1E5F7.toInt())
            e == "apk" -> Kind("Aplikasi Android", R.drawable.ic_file, 0xFF2E7D32.toInt(), 0xFFE3F1E4.toInt())
            Archives.isArchive(f) -> Kind(label, R.drawable.ic_archive, 0xFF8D6E63.toInt(), 0xFFF0E8E4.toInt())
            else -> Kind(label, R.drawable.ic_file, 0xFF546E7A.toInt(), 0xFFE8EDF1.toInt())
        }
    }

    private fun isVideo(f: File) = f.extension.lowercase() in videoExt
    private fun isMedia(f: File): Boolean {
        val e = f.extension.lowercase()
        return f.isFile && ((e in imageExt && e != "svg") || e in videoExt)
    }

    class ListVH(v: View) : RecyclerView.ViewHolder(v) {
        val check: CheckBox = v.findViewById(R.id.check)
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val date: TextView = v.findViewById(R.id.date)
        val type: TextView = v.findViewById(R.id.type)
        val size: TextView = v.findViewById(R.id.size)
        val sub: TextView = v.findViewById(R.id.sub)
        val lock: ImageView = v.findViewById(R.id.lock)
    }

    class GridVH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.gThumb)
        val play: ImageView = v.findViewById(R.id.gPlay)
        val sel: View = v.findViewById(R.id.gSel)
        val check: CheckBox = v.findViewById(R.id.gCheck)
        val lock: ImageView = v.findViewById(R.id.gLock)
        val name: TextView = v.findViewById(R.id.gName)
    }

    fun submit(list: List<File>) {
        items = list; selected.clear(); notifyDataSetChanged(); onSelectionChanged(0)
    }

    fun selectAll() { selected.addAll(items); notifyDataSetChanged(); onSelectionChanged(selected.size) }
    fun clearSelection() { selected.clear(); notifyDataSetChanged(); onSelectionChanged(0) }
    fun snapshot(): List<File> = items

    private fun toggle(f: File) {
        val wasEmpty = selected.isEmpty()
        if (!selected.remove(f)) selected.add(f)
        // Masuk/keluar mode pilih -> checkbox muncul/hilang di semua item
        if (wasEmpty || selected.isEmpty()) notifyDataSetChanged() else notifyItemChanged(items.indexOf(f))
        onSelectionChanged(selected.size)
    }

    override fun getItemViewType(position: Int) = if (viewMode == 0) 0 else 1

    override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(p.context)
        return if (t == 0) ListVH(inf.inflate(R.layout.item_file, p, false))
        else GridVH(inf.inflate(R.layout.item_grid, p, false))
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
        val f = items[pos]
        if (h is ListVH) bindList(h, f) else if (h is GridVH) bindGrid(h, f)
    }

    // ---- ikon & thumbnail ----

    private fun showIconList(iv: ImageView, k: Kind, d: Float) {
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        if (k.colored) {
            iv.clearColorFilter()
            iv.background = null
            val p = (2 * d).toInt()
            iv.setPadding(p, p, p, p)
        } else {
            iv.setColorFilter(k.fg)
            iv.setBackgroundResource(R.drawable.bg_icon_tile)
            iv.backgroundTintList = ColorStateList.valueOf(k.bg)
            val p = (7 * d).toInt()
            iv.setPadding(p, p, p, p)
        }
        iv.setImageResource(k.icon)
    }

    private fun showIconGrid(iv: ImageView, k: Kind, d: Float) {
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        val p = (22 * d).toInt()
        iv.setPadding(p, p, p, p)
        if (k.colored) { iv.clearColorFilter(); iv.setBackgroundColor(0xFFF3F6FA.toInt()) }
        else { iv.setColorFilter(k.fg); iv.setBackgroundColor(k.bg) }
        iv.setImageResource(k.icon)
    }

    private fun showPhoto(iv: ImageView, b: Bitmap) {
        iv.clearColorFilter()
        iv.background = null
        iv.setPadding(0, 0, 0, 0)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setImageBitmap(b)
    }

    private fun loadThumb(iv: ImageView, f: File) {
        val px = thumbPx
        val cached = Thumbs.get(f, px)
        if (cached != null) { showPhoto(iv, cached); return }
        Thumbs.load(f, px, isVideo(f), { iv.tag == f.path }) { bmp ->
            if (bmp != null && iv.tag == f.path) showPhoto(iv, bmp)
        }
    }

    private fun setupClicks(v: View, f: File) {
        v.setOnClickListener { if (selected.isNotEmpty()) toggle(f) else onOpen(f) }
        v.setOnLongClickListener {
            when {
                // Tekan lama pertama: masuk mode pilih dan pilih item ini
                selected.isEmpty() -> { selected.add(f); notifyDataSetChanged(); onSelectionChanged(1) }
                // Dalam mode pilih: tekan lama item yang belum dipilih = ikut dipilih
                f !in selected -> toggle(f)
                // Tekan lama item yang sudah dipilih = seret semua yang dipilih
                else -> onDrag(v, selected.toList())
            }
            true
        }
    }

    // ---- mode daftar ----

    private fun bindList(h: ListVH, f: File) {
        val k = kindOf(f)
        val isSel = f in selected
        val d = h.itemView.resources.displayMetrics.density
        h.name.text = f.name
        h.icon.tag = f.path
        showIconList(h.icon, k, d)
        if (isMedia(f)) loadThumb(h.icon, f)
        h.lock.visibility = if (isLocked(f)) View.VISIBLE else View.GONE
        h.date.text = fmt.format(Date(f.lastModified()))
        h.type.text = k.label
        // Layar HP: kolom tanggal/jenis disembunyikan, tanggal tampil di bawah nama
        h.date.visibility = if (compact) View.GONE else View.VISIBLE
        h.type.visibility = if (compact) View.GONE else View.VISIBLE
        h.sub.visibility = if (compact || showPath) View.VISIBLE else View.GONE
        h.sub.text = if (showPath) (f.parent ?: "") else h.date.text
        h.size.text = if (f.isDirectory) "" else Formatter.formatShortFileSize(h.itemView.context, f.length())
        h.check.visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
        h.check.setOnCheckedChangeListener(null)
        h.check.isChecked = isSel
        h.check.setOnClickListener { toggle(f) }
        h.itemView.isActivated = isSel
        setupClicks(h.itemView, f)
    }

    // ---- mode kotak (thumbnail) ----

    private fun bindGrid(h: GridVH, f: File) {
        val k = kindOf(f)
        val isSel = f in selected
        val d = h.itemView.resources.displayMetrics.density
        h.thumb.tag = f.path
        showIconGrid(h.thumb, k, d)
        if (isMedia(f)) loadThumb(h.thumb, f)
        h.play.visibility = if (f.isFile && isVideo(f)) View.VISIBLE else View.GONE
        h.name.text = f.name
        // Kotak kecil: sembunyikan nama untuk foto/video agar bersih
        h.name.visibility = if (viewMode == 1 && isMedia(f)) View.GONE else View.VISIBLE
        h.lock.visibility = if (isLocked(f)) View.VISIBLE else View.GONE
        h.sel.visibility = if (isSel) View.VISIBLE else View.GONE
        h.check.visibility = if (selected.isNotEmpty()) View.VISIBLE else View.GONE
        h.check.setOnCheckedChangeListener(null)
        h.check.isChecked = isSel
        h.check.setOnClickListener { toggle(f) }
        h.itemView.isActivated = isSel
        setupClicks(h.itemView, f)
    }
}
