package com.tabfiles

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

/** Pemutar video bawaan (ExoPlayer): MP4, MKV, WebM, 3GP, MOV, FLV, MPEG-TS/PS, Ogg, dll. */
class VideoActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var file: File
    private lateinit var holder: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var topBar: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var seek: SeekBar
    private lateinit var tCur: TextView
    private lateinit var tTotal: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var errorBox: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    private var dragging = false
    private var controlsVisible = true
    private var vw = 0
    private var vh = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val hideRunnable = Runnable { if (player?.isPlaying == true) setControls(false) }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player ?: return
            val dur = p.duration.coerceAtLeast(0L)
            val pos = p.currentPosition.coerceAtLeast(0L)
            if (!dragging) { seek.max = dur.toInt(); seek.progress = pos.toInt() }
            tCur.text = fmt(pos); tTotal.text = fmt(dur)
            ui.postDelayed(this, 500)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path")
        if (path == null) { finish(); return }
        file = File(path)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        holder = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isClickable = true }
        surface = SurfaceView(this)
        holder.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        holder.setOnClickListener { setControls(!controlsVisible); if (controlsVisible) scheduleHide() }
        holder.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitSurface() }

        // Bilah atas
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xAA000000.toInt()); setPadding(dp(4), 0, dp(8), 0)
        }
        val title = TextView(this).apply {
            text = file.name; setTextColor(Color.WHITE); textSize = 15f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        topBar.addView(iconBtn(R.drawable.ic_close) { finish() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        topBar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(iconBtn(R.drawable.ic_open_new) { openWith() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        holder.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.TOP))

        // Kontrol bawah
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xAA000000.toInt()); setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        tCur = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; text = "0:00" }
        tTotal = TextView(this).apply { setTextColor(Color.WHITE); textSize = 12f; text = "0:00" }
        seek = SeekBar(this)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) tCur.text = fmt(p.toLong()) }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true; ui.removeCallbacks(hideRunnable) }
            override fun onStopTrackingTouch(s: SeekBar) { dragging = false; player?.seekTo(s.progress.toLong()); scheduleHide() }
        })
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row1.addView(tCur)
        row1.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row1.addView(tTotal)
        btnPlay = iconBtn(R.drawable.ic_pause) { togglePlay() }
        val back10 = textBtn("-10 dtk") { seekBy(-10000) }
        val fwd10 = textBtn("+10 dtk") { seekBy(10000) }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        row2.addView(back10)
        row2.addView(btnPlay, LinearLayout.LayoutParams(dp(56), dp(56)))
        row2.addView(fwd10)
        controls.addView(row1)
        controls.addView(row2)
        holder.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        // Pesan galat
        errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE
            setPadding(dp(32), 0, dp(32), 0)
        }
        errorBox.addView(TextView(this).apply {
            text = "Video ini tidak bisa diputar di pemutar bawaan (format atau codec tidak didukung perangkat)."
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
        })
        errorBox.addView(Button(this).apply {
            text = "Buka dengan aplikasi lain"; setOnClickListener { openWith() }
        })
        holder.addView(errorBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        setContentView(holder)

        val p = ExoPlayer.Builder(this).build()
        player = p
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                if (isPlaying) scheduleHide()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) { setControls(true); btnPlay.setImageResource(R.drawable.ic_play) }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                vw = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                vh = videoSize.height
                fitSurface()
            }
            override fun onPlayerError(error: PlaybackException) {
                errorBox.visibility = View.VISIBLE
                setControls(false)
                topBar.visibility = View.VISIBLE
            }
        })
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        p.prepare()
        p.playWhenReady = true
        ui.post(ticker)
    }

    private fun iconBtn(res: Int, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { onClick() }
    }

    private fun textBtn(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 14f
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnClickListener { onClick(); scheduleHide() }
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause()
        else { if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() }
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val dur = p.duration.coerceAtLeast(0L)
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE))
    }

    private fun fitSurface() {
        val cw = holder.width
        val ch = holder.height
        if (vw <= 0 || vh <= 0 || cw <= 0 || ch <= 0) return
        val s = minOf(cw.toFloat() / vw, ch.toFloat() / vh)
        val w = (vw * s).toInt()
        val h = (vh * s).toInt()
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w; lp.height = h; lp.gravity = Gravity.CENTER
            surface.layoutParams = lp
        }
    }

    private fun setControls(show: Boolean) {
        controlsVisible = show
        controls.visibility = if (show) View.VISIBLE else View.GONE
        topBar.visibility = if (show) View.VISIBLE else View.GONE
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun scheduleHide() {
        ui.removeCallbacks(hideRunnable)
        ui.postDelayed(hideRunnable, 3500)
    }

    private fun openWith() {
        player?.pause()
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, Media.mime(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, "Buka dengan")) }
        catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi yang bisa memutar video ini", Toast.LENGTH_LONG).show()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        holder.post { fitSurface() }
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
