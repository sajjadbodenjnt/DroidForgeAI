package com.droidforge.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val pickZip = 100
    private val pickModel = 101
    private val pickExport = 102
    private val pickApk = 103
    private var projectDirectory: File? = null
    private var builtApk: File? = null
    private var qwen: OfflineQwenEngine? = null
    private lateinit var workspace: OfflineWorkspace
    private lateinit var status: TextView
    private lateinit var projectInfo: TextView
    private lateinit var promptInput: EditText
    private lateinit var answerView: TextView
    private lateinit var buildInstructions: TextView
    private lateinit var actionButtons: MutableList<Button>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        workspace = OfflineWorkspace(this)
        actionButtons = mutableListOf()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
            setBackgroundColor(0xFF101827.toInt())
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_droidforge_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(64), dp(64)))
        val brandText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brandText.addView(label("DroidForgeAI", 27f, 0xFFFFFFFF.toInt()))
        brandText.addView(label("OFFLINE APP STUDIO", 11f, 0xFF66F0C8.toInt()))
        brand.addView(brandText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(brand)
        root.addView(label("On-device AI • Project workspace • APK tools", 13f, 0xFFB8C4D8.toInt()))

        root.addView(section("1. Project workspace"))
        root.addView(button("Create new Android project") { createProject() })
        root.addView(button("Import existing Android project ZIP") { openPicker("application/zip", pickZip) })
        projectInfo = label("No project selected", 13f, 0xFFE5EAF2.toInt())
        root.addView(projectInfo)

        root.addView(section("2. Offline AI code generation"))
        root.addView(button("Select local Qwen GGUF model") { openPicker("*/*", pickModel) })
        promptInput = EditText(this).apply {
            hint = "Describe the Android app you want to build…"
            minLines = 3
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AA8BD.toInt())
        }
        root.addView(promptInput, matchWrap())
        root.addView(button("Generate code offline") { runQwen() })
        root.addView(button("Test Qwen inference") { testQwenInference() })
        root.addView(button("Apply AI-generated files to project") { applyAiFiles() })
        answerView = label("Choose a compatible Qwen GGUF model to enable offline code generation.", 13f, 0xFFE5EAF2.toInt())
        root.addView(answerView)

        root.addView(section("3. Standalone APK build engine"))
        root.addView(label(
            "The self-contained Android build toolchain is not integrated yet. This version can manage projects and run local Qwen inference, but it cannot honestly claim to build APKs independently. The planned engine must bundle Android-compatible compiler tools, build libraries and cached dependencies inside app-private storage.",
            13f, 0xFFFFD28A.toInt()
        ))
        root.addView(button("Export project ZIP") { chooseExport() })
        buildInstructions = label(
            "Project export creates a portable ZIP. Standalone Build and Install will be enabled after the embedded build engine is implemented and verified.",
            12f, 0xFFB8C4D8.toInt()
        )
        root.addView(buildInstructions)
        root.addView(button("Select built APK to install") { openPicker("application/vnd.android.package-archive", pickApk) })
        root.addView(button("Install selected APK") { installApk() })

        root.addView(section("Status"))
        status = label("Ready. Create a project or import a ZIP.", 13f, 0xFF9FE3C1.toInt())
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun createProject() {
        try {
            val directory = workspace.createStarterProject()
            projectDirectory = directory
            workspace.useProject(directory)
            refreshProjectInfo()
            status.text = "Starter Android project created locally."
        } catch (error: Exception) {
            status.text = "Project creation failed: ${error.message}"
        }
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
            pickExport -> exportProject(uri)
            pickApk -> copyApk(uri)
        }
    }

    private fun importProject(uri: Uri) {
        status.text = "Extracting and validating project ZIP…"
        worker.execute {
            try {
                val imported = ProjectArchive.import(this, uri)
                projectDirectory = imported.directory
                workspace.useProject(imported.directory)
                runOnUiThread {
                    refreshProjectInfo()
                    status.text = "Project imported. Files: ${imported.fileCount}"
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "ZIP import failed: ${error.message}" }
            }
        }
    }

    private fun refreshProjectInfo() {
        val directory = projectDirectory
        projectInfo.text = if (directory == null) "No project selected"
        else "Project: ${directory.name}\nFiles: ${workspace.projectFileCount()}\nLocation: app-private offline workspace"
    }

    private fun loadModel(uri: Uri) {
        status.text = "Copying GGUF model into private app storage…"
        worker.execute {
            try {
                val engine = OfflineQwenEngine(this)
                val message = engine.load(uri)
                qwen?.close()
                qwen = engine
                runOnUiThread {
                    answerView.text = message
                    status.text = "Offline Qwen model loaded."
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Model load failed: ${error.message}" }
            }
        }
    }

    private fun runQwen() {
        val engine = qwen
        if (engine == null) {
            status.text = "Select and load a local Qwen GGUF model first."
            return
        }
        val userPrompt = promptInput.text.toString().trim()
        if (userPrompt.isBlank()) {
            status.text = "Describe the app you want to create."
            return
        }
        status.text = "Running local inference…"
        worker.execute {
            try {
                val prompt = """
                    You are an Android app project generator. Create complete, compilable Android project files.
                    Return every file in this exact format:
                    // FILE: relative/path/from/project/root
                    ```language
                    complete file content
                    ```
                    Include settings.gradle.kts, root build.gradle.kts, app/build.gradle.kts,
                    app/src/main/AndroidManifest.xml and all required Kotlin/resource files.
                    Use Android platform APIs and avoid external dependencies unless essential.
                    Do not omit imports or use placeholders. User request: $userPrompt
                """.trimIndent()
                val answer = engine.generate(prompt, 1800)
                runOnUiThread {
                    answerView.text = answer
                    status.text = "AI generation finished locally. Review output, then apply files."
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Offline generation failed: ${error.message}" }
            }
        }
    }


    private fun testQwenInference() {
        val engine = qwen
        if (engine == null) {
            status.text = "Load a local Qwen GGUF model before running the inference test."
            return
        }
        status.text = "Running Qwen inference self-test on this phone…"
        worker.execute {
            try {
                val started = System.currentTimeMillis()
                val output = engine.generate(
                    "Reply with exactly this text and nothing else: DROIDFORGE_QWEN_OK",
                    64
                ).trim()
                require(output.isNotBlank()) { "The model returned an empty response." }
                require(!output.startsWith("Load a GGUF model first")) { output }
                val elapsed = System.currentTimeMillis() - started
                runOnUiThread {
                    answerView.text = "Qwen inference test output:\\n$output"
                    status.text = "Inference test completed in ${elapsed} ms. Check the output above to confirm the expected marker."
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Qwen inference test failed: ${error.message}" }
            }
        }
    }

    private fun applyAiFiles() {
        if (projectDirectory == null) {
            status.text = "Create or import a project first."
            return
        }
        val response = answerView.text.toString()
        try {
            workspace.useProject(projectDirectory!!)
            val files = workspace.applyModelFiles(response)
            refreshProjectInfo()
            status.text = "Applied ${files.size} generated files: ${files.joinToString()}"
        } catch (error: Exception) {
            status.text = "Could not apply AI files: ${error.message}"
        }
    }

    private fun chooseExport() {
        if (projectDirectory == null) {
            status.text = "Create or import a project first."
            return
        }
        val name = "${projectDirectory!!.name}.zip"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        startActivityForResult(intent, pickExport)
    }

    private fun exportProject(uri: Uri) {
        val directory = projectDirectory ?: return
        status.text = "Creating project ZIP…"
        worker.execute {
            try {
                var count = 0
                val output = contentResolver.openOutputStream(uri) ?: error("Cannot write selected destination")
                ZipOutputStream(output.buffered()).use { zip ->
                    directory.walkTopDown().filter { it.isFile }.forEach { file ->
                        val relative = directory.toPath().relativize(file.toPath()).toString()
                            .replace(File.separatorChar, '/')
                        zip.putNextEntry(ZipEntry("${directory.name}/$relative"))
                        file.inputStream().buffered().use { it.copyTo(zip) }
                        zip.closeEntry()
                        count++
                    }
                }
                runOnUiThread { status.text = "Exported $count project files to ZIP." }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Export failed: ${error.message}" }
            }
        }
    }

    private fun copyApk(uri: Uri) {
        status.text = "Copying APK…"
        worker.execute {
            try {
                val target = File(cacheDir, "built-app.apk")
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Cannot read selected APK" }
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                require(target.length() > 0) { "Selected APK is empty" }
                builtApk = target
                runOnUiThread { status.text = "APK ready: ${target.length() / (1024 * 1024)} MiB. Tap Install selected APK." }
            } catch (error: Exception) {
                runOnUiThread { status.text = "APK import failed: ${error.message}" }
            }
        }
    }

    private fun installApk() {
        val apk = builtApk
        if (apk == null || !apk.isFile || apk.length() == 0L) {
            status.text = "Select a valid APK first."
            return
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                status.text = "Allow install unknown apps, then tap Install selected APK again."
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            status.text = "Android installer opened. Confirm installation."
        } catch (error: Exception) {
            status.text = "Installer error: ${error.message}"
        }
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        setOnClickListener { action() }
        actionButtons.add(this)
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setPadding(0, dp(8), 0, dp(8))
    }
    private fun section(value: String) = label(value, 18f, 0xFF79B8FF.toInt())
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun onDestroy() {
        qwen?.close()
        worker.shutdown()
        super.onDestroy()
    }
}