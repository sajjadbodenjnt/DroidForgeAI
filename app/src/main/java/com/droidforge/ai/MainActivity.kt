package com.droidforge.ai

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {
    private lateinit var projectRoot: File
    private lateinit var editor: EditText
    private lateinit var status: TextView
    private lateinit var fileLabel: TextView
    private var currentFile = "MainActivity.kt"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectRoot = File(filesDir, "projects/FirstProject").apply { mkdirs() }
        showEditor()
        openFile(currentFile)
    }

    private fun showEditor() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(0xFF10151F.toInt())
        }
        page.addView(TextView(this).apply {
            text = "DroidForgeAI"
            textSize = 25f
            setTextColor(0xFFFFFFFF.toInt())
        })
        page.addView(TextView(this).apply {
            text = "Android project workspace • Local editor"
            textSize = 12f
            setTextColor(0xFF9BAAC0.toInt())
        })
        fileLabel = TextView(this).apply {
            text = currentFile
            textSize = 14f
            setTextColor(0xFF65D6AD.toInt())
            setPadding(0, 18, 0, 8)
        }
        page.addView(fileLabel)
        editor = EditText(this).apply {
            gravity = Gravity.TOP or Gravity.START
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFE6EDF7.toInt())
            setHintTextColor(0xFF7D899B.toInt())
            hint = "Write or paste source code here…"
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFF1A2230.toInt())
            minLines = 16
        }
        page.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(action("New file") { newFile() }, weight())
        row1.addView(action("Open file") { openFileDialog() }, weight())
        row1.addView(action("Save") { saveFile() }, weight())
        page.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(action("Projects") { showProjects() }, weight())
        row2.addView(action("Import ZIP") { toast("ZIP import is not implemented in this build.") }, weight())
        row2.addView(action("Export ZIP") { toast("ZIP export is not implemented in this build.") }, weight())
        page.addView(row2)
        page.addView(action("BUILD APK") {
            saveFile()
            status.text = "Build unavailable: no verified Android ARM64 JDK/Gradle/SDK runtime is installed."
            toast("No APK was created. Build backend is not configured.")
        }.apply {
            setBackgroundColor(0xFF176B55.toInt())
            textSize = 16f
        })
        status = TextView(this).apply {
            text = "Ready • Saved files stay in app-private storage"
            textSize = 11f
            setTextColor(0xFF9BAAC0.toInt())
            setPadding(0, 8, 0, 4)
        }
        page.addView(status)
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    private fun action(label: String, run: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        setOnClickListener { run() }
    }

    private fun newFile() {
        val name = EditText(this).apply { hint = "Example.kt" }
        android.app.AlertDialog.Builder(this).setTitle("Create source file").setView(name)
            .setPositiveButton("Create") { _, _ ->
                val safe = name.text.toString().trim()
                if (!safe.matches(Regex("[A-Za-z0-9_.-]{1,80}"))) toast("Invalid file name.")
                else { currentFile = safe; openFile(safe); saveFile() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun openFileDialog() {
        val files = projectRoot.listFiles()?.filter { it.isFile }?.map { it.name }?.toTypedArray().orEmpty()
        if (files.isEmpty()) return toast("No files in this project yet.")
        android.app.AlertDialog.Builder(this).setTitle("Open file")
            .setItems(files) { _, which -> openFile(files[which]) }.show()
    }

    private fun openFile(name: String) {
        currentFile = name
        val file = File(projectRoot, name)
        fileLabel.text = name
        editor.setText(if (file.isFile) file.readText() else starterCode(name))
    }

    private fun saveFile() {
        val target = File(projectRoot, currentFile)
        target.parentFile?.mkdirs()
        target.writeText(editor.text.toString())
        status.text = "Saved " + target.name + " • " + target.length() + " bytes"
    }

    private fun showProjects() {
        val root = File(filesDir, "projects").apply { mkdirs() }
        val projects = root.listFiles()?.filter { it.isDirectory }?.map { it.name }?.toTypedArray().orEmpty()
        android.app.AlertDialog.Builder(this).setTitle("Projects").setItems(projects) { _, which ->
            saveFile()
            projectRoot = File(root, projects[which])
            openFile("MainActivity.kt")
        }.setPositiveButton("Close", null).show()
    }

    private fun starterCode(name: String) = if (name.endsWith(".kt")) {
        "package com.example.app\n\nclass MainActivity {\n    // Start writing your Android app here\n}\n"
    } else ""
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
