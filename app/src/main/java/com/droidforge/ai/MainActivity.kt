package com.droidforge.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val pickZip = 100
    private val pickModel = 101
    private var projectDirectory: File? = null
    private var builtApk: File? = null
    private var qwen: OfflineQwenEngine? = null
    private lateinit var status: TextView
    private lateinit var projectInfo: TextView
    private lateinit var tokenInput: EditText
    private lateinit var promptInput: EditText
    private lateinit var answerView: TextView
    private lateinit var buildButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(0xFF101827.toInt())
        }
        root.addView(label("DroidForgeAI", 28f, 0xFFFFFFFF.toInt()))
        root.addView(label("ZIP → Gradle → APK • Offline Qwen", 14f, 0xFFB8C4D8.toInt()))
        root.addView(section("1. Android project"))
        root.addView(button("Import Android project ZIP") { openPicker("application/zip", pickZip) })
        projectInfo = label("No project imported", 13f, 0xFFE5EAF2.toInt())
        root.addView(projectInfo)

        root.addView(section("2. Real Gradle APK build (GitHub Actions)"))
        tokenInput = EditText(this).apply {
            hint = "GitHub fine-grained token (not stored)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA8BD.toInt())
        }
        root.addView(tokenInput, matchWrap())
        root.addView(label("Token permissions: Contents read/write and Actions read/write. Token is used only in memory for this build.", 12f, 0xFFB8C4D8.toInt()))
        buildButton = button("Build APK") { startRemoteBuild() }
        buildButton.isEnabled = false
        root.addView(buildButton)
        root.addView(button("Install latest APK") { installApk() })

        root.addView(section("3. Offline Qwen2.5-3B"))
        root.addView(button("Select local Qwen GGUF model") { openPicker("*/*", pickModel) })
        promptInput = EditText(this).apply {
            hint = "Ask Qwen to generate or explain code…"
            minLines = 3
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA8BD.toInt())
        }
        root.addView(promptInput, matchWrap())
        root.addView(button("Generate offline") { runQwen() })
        answerView = label("Model not loaded. Choose a compatible Qwen2.5-3B GGUF file.", 13f, 0xFFE5EAF2.toInt())
        root.addView(answerView)

        root.addView(section("Build status"))
        status = label("Ready. Import a project ZIP to begin.", 13f, 0xFF9FE3C1.toInt())
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun openPicker(type: String, request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            this.type = type
            if (request == pickModel) putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/x-gguf"))
        }
        startActivityForResult(intent, request)
    }

    @Deprecated("Handled for compatibility with API 26+")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            pickZip -> importProject(uri)
            pickModel -> loadModel(uri)
        }
    }

    private fun importProject(uri: Uri) {
        setBusy(true, "Extracting ZIP and validating Android Gradle project…")
        worker.execute {
            try {
                val imported = ProjectArchive.import(this, uri)
                projectDirectory = imported.directory
                runOnUiThread {
                    projectInfo.text = "Imported: ${imported.directory.name}\nFiles: ${imported.fileCount} • Extracted: ${imported.bytesWritten / (1024 * 1024)} MiB"
                    setBusy(false, "Project extracted and Gradle project files detected.")
                }
            } catch (error: Exception) {
                runOnUiThread { setBusy(false, "ZIP import failed: ${error.message}") }
            }
        }
    }

    private fun startRemoteBuild() {
        val directory = projectDirectory ?: return
        val token = tokenInput.text.toString().trim()
        if (token.isBlank()) {
            status.text = "Enter your GitHub token to start a remote build."
            return
        }
        setBusy(true, "Preparing remote Gradle build…")
        worker.execute {
            try {
                val apk = GitHubBuildClient(this, token).build(directory, "assembleDebug") { message ->
                    runOnUiThread { status.text = message }
                }
                builtApk = apk
                runOnUiThread { setBusy(false, "APK downloaded: ${apk.length() / (1024 * 1024)} MiB. Tap Install latest APK.") }
            } catch (error: Exception) {
                runOnUiThread { setBusy(false, "Build failed: ${error.message}") }
            } finally {
                runOnUiThread { tokenInput.text.clear() }
            }
        }
    }

    private fun installApk() {
        val apk = builtApk ?: File(filesDir, "built-app.apk")
        if (!apk.isFile || apk.length() == 0L) {
            status.text = "No built APK found. Build the project first."
            return
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                val settings = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"))
                startActivity(settings)
                status.text = "Allow DroidForgeAI to install unknown apps, then tap Install latest APK again."
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
            status.text = "Android package installer opened. Confirm installation in the system dialog."
        } catch (error: Exception) {
            status.text = "Could not open installer: ${error.message}"
        }
    }

    private fun loadModel(uri: Uri) {
        setBusy(true, "Copying GGUF model into app storage…")
        worker.execute {
            try {
                val engine = OfflineQwenEngine(this)
                val message = engine.load(uri)
                qwen = engine
                runOnUiThread {
                    answerView.text = message
                    setBusy(false, "Offline Qwen model loaded. Inference is ready.")
                }
            } catch (error: Exception) {
                runOnUiThread { setBusy(false, "Model load failed: ${error.message}") }
            }
        }
    }

    private fun runQwen() {
        val engine = qwen
        if (engine == null) {
            status.text = "Load a Qwen GGUF model first."
            return
        }
        val prompt = promptInput.text.toString()
        setBusy(true, "Running offline inference on this device…")
        worker.execute {
            try {
                val answer = engine.generate(prompt)
                runOnUiThread {
                    answerView.text = answer
                    setBusy(false, "Offline inference finished.")
                }
            } catch (error: Exception) {
                runOnUiThread { setBusy(false, "Inference failed: ${error.message}") }
            }
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        status.text = message
        buildButton.isEnabled = !busy && projectDirectory != null
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setPadding(0, dp(8), 0, dp(8))
    }
    private fun section(value: String) = label(value, 18f, 0xFF79B8FF.toInt())
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        setOnClickListener { action() }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun onDestroy() {
        qwen?.close()
        worker.shutdown()
        super.onDestroy()
    }
}
