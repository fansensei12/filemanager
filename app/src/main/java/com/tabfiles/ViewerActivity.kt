package com.tabfiles

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import java.io.File

/** Penampil foto bawaan: geser antar foto, cubit-zoom, ketuk dua kali; video diputar lewat VideoActivity. */
class ViewerActivity : AppCompatActivity() {
    private lateinit var pager: RecyclerView
    private lateinit var lm: LinearLayoutManager
    private lateinit var snap: PagerSnapHelper
    private lateinit var bar: LinearLayout
    private lateinit var titleView: TextView
    private var current = 0
    private var barsVisible = true
    private val items: List<File> get() = MediaSession.items

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (items.isEmpty()) { finish(); return }
        current = intent.getIntExtra("index", 0).coerceIn(0, items.size - 1)

        val rootView = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        lm = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        pager = RecyclerView(this).apply {
            layoutManager = lm
            adapter = PageAdapter()
        }
        snap = PagerSnapHelper()
        snap.attachToRecyclerView(pager)
        pager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val v = snap.findSnapView(lm) ?: return
                    val p = lm.getPosition(v)
                    if (p != current) { current = p; updateTitle() }
                }
            }
        })
        rootView.addView(pager, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xAA000000.toInt())
            setPadding(dp(4), 0, dp(8), 0)
        }
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        bar.addView(iconBtn(R.drawable.ic_close) { finish() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        bar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(iconBtn(R.drawable.ic_share) { shareCurrent() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        bar.addView(iconBtn(R.drawable.ic_open_new) { openWith() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        rootView.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.TOP))

        setContentView(rootView)
        lm.scrollToPosition(current)
        updateTitle()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pager.post { lm.scrollToPosition(current) }
    }

    private fun iconBtn(res: Int, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { onClick() }
    }

    private fun updateTitle() {
        titleView.text = "${current + 1} / ${items.size}   ${items[current].name}"
    }

    private fun toggleBars() {
        barsVisible = !barsVisible
        bar.visibility = if (barsVisible) View.VISIBLE else View.GONE
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (barsVisible) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun shareCurrent() {
        val f = items[current]
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        val i = Intent(Intent.ACTION_SEND).setType(Media.mime(f))
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, "Bagikan")) }
        catch (e: ActivityNotFoundException) { toast("Tidak ada aplikasi untuk membagikan") }
    }

    private fun openWith() {
        val f = items[current]
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, Media.mime(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, "Buka dengan")) }
        catch (e: ActivityNotFoundException) { toast("Tidak ada aplikasi yang bisa membuka file ini") }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun playVideo(f: File) {
        startActivity(Intent(this, VideoActivity::class.java).putExtra("path", f.path))
    }

    // ---------------- Halaman ----------------

    private inner class PageVH(val root: FrameLayout) : RecyclerView.ViewHolder(root) {
        val zoom = ZoomImageView(root.context)
        val play = ImageView(root.context)
        val msg = TextView(root.context)
        var web: WebView? = null

        init {
            root.addView(zoom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            play.setImageResource(R.drawable.ic_play)
            play.imageTintList = ColorStateList.valueOf(Color.WHITE)
            play.setBackgroundResource(R.drawable.bg_play)
            play.setPadding(dp(22), dp(22), dp(22), dp(22))
            root.addView(play, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
            msg.setTextColor(Color.WHITE); msg.textSize = 15f; msg.gravity = Gravity.CENTER
            msg.setPadding(dp(32), 0, dp(32), 0)
            root.addView(msg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageVH>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(p: ViewGroup, t: Int): PageVH {
            val r = FrameLayout(p.context)
            r.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            return PageVH(r)
        }

        override fun onBindViewHolder(h: PageVH, pos: Int) = bind(h, items[pos])

        override fun onViewRecycled(h: PageVH) {
            val d = h.zoom.drawable
            if (Build.VERSION.SDK_INT >= 28 && d is AnimatedImageDrawable) d.stop()
            h.zoom.setImageDrawable(null)
            h.web?.loadUrl("about:blank")
        }
    }

    private fun bind(h: PageVH, f: File) {
        h.root.tag = f.path
        h.msg.visibility = View.GONE
        h.play.visibility = View.GONE
        h.web?.visibility = View.GONE
        h.zoom.visibility = View.VISIBLE
        h.zoom.setImageDrawable(null)
        h.zoom.onSingleTap = { toggleBars() }
        val wanted = { h.root.tag == f.path }
        when {
            Media.isVideo(f) -> {
                h.play.visibility = View.VISIBLE
                h.play.setOnClickListener { playVideo(f) }
                ImageLoader.loadVideoFrame(f, 1280, wanted) { d ->
                    if (wanted() && d != null) h.zoom.setImageDrawable(d)
                }
            }
            f.extension.equals("svg", ignoreCase = true) -> showSvg(h, f)
            else -> ImageLoader.loadImage(f, 4096, wanted) { d ->
                if (wanted()) {
                    if (d == null) {
                        h.msg.text = "Format gambar ini tidak bisa ditampilkan di perangkat ini.\n\n" +
                            "Ketuk ikon \"buka dengan\" di atas untuk memakai aplikasi lain."
                        h.msg.visibility = View.VISIBLE
                    } else {
                        h.zoom.setImageDrawable(d)
                        startAnim(d)
                    }
                }
            }
        }
    }

    private fun startAnim(d: Drawable) {
        if (Build.VERSION.SDK_INT >= 28 && d is AnimatedImageDrawable) d.start()
    }

    private fun showSvg(h: PageVH, f: File) {
        val w = h.web ?: WebView(this).also { wv ->
            wv.setBackgroundColor(Color.BLACK)
            wv.settings.allowFileAccess = true
            wv.settings.builtInZoomControls = true
            wv.settings.displayZoomControls = false
            wv.settings.useWideViewPort = true
            wv.settings.loadWithOverviewMode = true
            h.root.addView(wv, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            h.web = wv
        }
        w.visibility = View.VISIBLE
        h.zoom.visibility = View.GONE
        w.loadUrl(Uri.fromFile(f).toString())
    }
}
