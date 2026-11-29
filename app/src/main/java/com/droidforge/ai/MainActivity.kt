package com.droidforge.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var projectInfo: TextView
    private val pickZipRequest = 4101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
            setBackgroundColor(0xFF101827.toInt())
        }

        val title = TextView(this).apply {
            text = "DroidForgeAI"
            textSize = 28f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "Android project workspace"
            textSize = 14f
            setTextColor(0xFFB8C4D8.toInt())
            setPadding(0, dp(4), 0, dp(20))
        }
        root.addView(subtitle, matchWrap())

        val importButton = Button(this).apply {
            text = "Import Android project ZIP"
            setOnClickListener { openZipPicker() }
        }
        root.addView(importButton, matchWrap())

        projectInfo = TextView(this).apply {
            text = "No project imported yet."
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, dp(18), 0, dp(12))
        }
        root.addView(projectInfo, matchWrap())

        val buildButton = Button(this).apply {
            text = "Build APK"
            isEnabled = false
            contentDescription = "APK build will be enabled after the build engine is implemented"
        }
        root.addView(buildButton, matchWrap())

        status = TextView(this).apply {
            text = "Status: Ready. ZIP import is available."
            textSize = 13f
            setTextColor(0xFF9FE3C1.toInt())
            setPadding(0, dp(18), 0, 0)
        }
        root.addView(status, matchWrap())

        val note = TextView(this).apply {
            text = "Build APK is intentionally disabled in this starter milestone. A real Gradle build backend, build logs, and APK installation flow must be implemented and tested before enabling it."
            textSize = 12f
            setTextColor(0xFFB8C4D8.toInt())
            setPadding(0, dp(20), 0, 0)
        }
        root.addView(note, matchWrap())

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun openZipPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        startActivityForResult(intent, pickZipRequest)
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility in this starter")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickZipRequest || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            val target = File(filesDir, "imported-project.zip")
            contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Could not open selected ZIP file" }
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            projectInfo.text = "Imported archive: ${target.name}\nSize: ${target.length()} bytes\nSaved in app-private storage."
            status.text = "Status: ZIP copied successfully. Extraction and project validation are next."
        } catch (error: Exception) {
            status.text = "Import failed: ${error.message ?: "Unknown error"}"
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}
