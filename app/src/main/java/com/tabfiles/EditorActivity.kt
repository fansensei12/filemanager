package com.tabfiles

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

/** Editor teks sederhana (mirip Notepad). */
class EditorActivity : AppCompatActivity() {
    private lateinit var file: File
    private lateinit var edit: EditText
    private var original = ""
    private var readOnly = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path")
        if (path == null) { finish(); return }
        file = File(path)
        readOnly = intent.getBooleanExtra("readonly", false)

        if (file.length() > 2L * 1024 * 1024) {
            Toast.makeText(this, "File terlalu besar untuk editor (maks. 2 MB)", Toast.LENGTH_LONG).show()
            finish(); return
        }
        original = try { file.readText() } catch (e: Exception) {
            Toast.makeText(this, "Gagal membaca file: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
            finish(); return
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1F3A5F.toInt())
            setPadding(dp(16), 0, dp(12), 0)
            elevation = dp(4).toFloat()
        }
        val title = TextView(this).apply {
            text = file.name + if (readOnly) "  (hanya-baca)" else ""
            setTextColor(0xFFFFFFFF.toInt()); textSize = 18f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val btnSave = TextView(this).apply {
            text = "Simpan"
            setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(18), 0, dp(18), 0)
            background = GradientDrawable().apply { setColor(0xFF2F80ED.toInt()); cornerRadius = dp(8).toFloat() }
            setOnClickListener { saveFile() }
            visibility = if (readOnly) android.view.View.GONE else android.view.View.VISIBLE
        }
        bar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        val isHtml = file.extension.lowercase() in setOf("html", "htm")
        val btnView = TextView(this).apply {
            text = "Browser"
            setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(8).toFloat() }
            setOnClickListener { if (!readOnly) saveFile(); openInBrowser() }
            visibility = if (isHtml) android.view.View.VISIBLE else android.view.View.GONE
        }
        val lpView = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36))
        lpView.marginEnd = dp(8)
        bar.addView(btnView, lpView)
        bar.addView(btnSave, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))

        edit = EditText(this).apply {
            setText(original)
            background = null
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(16), dp(12), dp(16), dp(12))
            typeface = Typeface.MONOSPACE
            textSize = 14f
            setTextColor(0xFF1B2430.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (readOnly) { keyListener = null; setTextIsSelectable(true) }
        }

        val rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        rootView.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        rootView.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootView)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (readOnly || edit.text.toString() == original) { finish(); return }
                AlertDialog.Builder(this@EditorActivity).setTitle("Simpan perubahan?")
                    .setPositiveButton("Simpan") { _, _ -> if (saveFile()) finish() }
                    .setNegativeButton("Buang") { _, _ -> finish() }
                    .setNeutralButton("Batal", null).show()
            }
        })
    }

    /** Pratinjau HTML: tampilkan pilihan browser. */
    private fun openInBrowser() {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/html")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(i, "Buka dengan browser")) }
        catch (e: Exception) { Toast.makeText(this, "Tidak ada browser terpasang", Toast.LENGTH_LONG).show() }
    }

    private fun saveFile(): Boolean = try {
        val text = edit.text.toString()
        file.writeText(text)
        original = text
        Toast.makeText(this, "Tersimpan", Toast.LENGTH_SHORT).show()
        true
    } catch (e: Exception) {
        Toast.makeText(this, "Gagal menyimpan: " + (e.message ?: ""), Toast.LENGTH_LONG).show()
        false
    }
}
