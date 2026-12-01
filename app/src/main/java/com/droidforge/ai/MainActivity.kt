package com.droidforge.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : Activity() {
    private lateinit var projects: ProjectRepository
    private lateinit var editor: EditText
    private lateinit var status: TextView
    private lateinit var currentFileLabel: TextView
    private lateinit var projectLabel: TextView
    private var currentFile: File? = null
    private var lastBuiltApk: File? = null
    private val buildEngine by lazy { EmbeddedBuildEngine(this) }
    private val qwen by lazy { OfflineQwenEngine(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projects = ProjectRepository(this)
        if (projects.activeProject == null) projects.createProject("MyFirstApp")
        render()
        openFile(projects.defaultEntryFile())
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(0xFF0D1420.toInt())
        }
        page.addView(TextView(this).apply {
            text = "DroidForgeAI"
            textSize = 27f
            setTextColor(0xFFF2F6FC.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        page.addView(TextView(this).apply {
            text = "OFFLINE ANDROID STUDIO • PROJECT WORKSPACE"
            textSize = 10f
            setTextColor(0xFF72DDB7.toInt())
            setPadding(0, 4, 0, 14)
        })
        projectLabel = TextView(this).apply {
            text = "Project: ${projects.activeProject?.name ?: "None"}"
            textSize = 15f
            setTextColor(0xFFE6EDF7.toInt())
        }
        page.addView(projectLabel)
        val projectActions = row()
        projectActions.addView(action("New project") { createProjectDialog() }, weight())
        projectActions.addView(action("Projects") { chooseProject() }, weight())
        projectActions.addView(action("Import ZIP") { pickZip() }, weight())
        projectActions.addView(action("Export ZIP") { exportZip() }, weight())
        page.addView(projectActions)

        page.addView(TextView(this).apply {
            text = "SOURCE EDITOR"
            textSize = 11f
            setTextColor(0xFF72DDB7.toInt())
            setPadding(0, 18, 0, 6)
        })
        currentFileLabel = TextView(this).apply {
            text = "No file selected"
            textSize = 13f
            setTextColor(0xFFC6D3E3.toInt())
            setPadding(0, 0, 0, 8)
        }
        page.addView(currentFileLabel)
        editor = EditText(this).apply {
            gravity = Gravity.TOP or Gravity.START
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFE6EDF7.toInt())
            setHintTextColor(0xFF7D899B.toInt())
            hint = "Choose a file or create one, then write code…"
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFF182334.toInt())
            minLines = 15
        }
        page.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val editActions = row()
        editActions.addView(action("Files") { showFiles() }, weight())
        editActions.addView(action("New file") { createFileDialog() }, weight())
        editActions.addView(action("Save") { saveCurrentFile() }, weight())
        page.addView(editActions)

        page.addView(TextView(this).apply {
            text = "OFFLINE AI CODER"
            textSize = 11f
            setTextColor(0xFF72DDB7.toInt())
            setPadding(0, 18, 0, 6)
        })
        page.addView(action("DOWNLOAD & LOAD QWEN 2.5-CODER 3B (Q4_K_M)") {
            updateStatus("Starting resumable Qwen model download…")
            Thread {
                val result = runCatching {
                    qwen.downloadAndLoad { downloaded, total ->
                        val percent = if (total > 0) (downloaded * 100 / total).toInt() else 0
                        runOnUiThread { updateStatus("Downloading Qwen model: $percent% • ${downloaded / (1024 * 1024)} MiB") }
                    }
                }
                runOnUiThread {
                    result.onSuccess { updateStatus(it); toast(it) }
                        .onFailure { updateStatus("Qwen download/load failed"); toast(it.message ?: "Model download failed") }
                }
            }.start()
        })
        page.addView(action("LOAD EXISTING GGUF MODEL") { pickModel() })
        page.addView(action("ASK OFFLINE AI") { askOfflineAi() }.apply {
            setBackgroundColor(0xFF4B3B82.toInt())
        })
        page.addView(TextView(this).apply {
            text = qwen.status()
            textSize = 11f
            setTextColor(0xFFFFD18A.toInt())
        })

        page.addView(TextView(this).apply {
            text = "BUILD & INSTALL"
            textSize = 11f
            setTextColor(0xFF72DDB7.toInt())
            setPadding(0, 18, 0, 6)
        })
        page.addView(action("BUILD IMPORTED PROJECT ON GITHUB (REMOTE)") { remoteBuildDialog() }.apply {
            textSize = 14f
            setBackgroundColor(0xFF245A9B.toInt())
        })
        page.addView(TextView(this).apply {\n            text = "Remote build uploads this project source ZIP to the configured GitHub repository. This repository is currently public, so uploaded source files may be visible publicly. Use a private repository for confidential code."\n            textSize = 11f\n            setTextColor(0xFFFFD18A.toInt())\n        })\n        page.addView(action("BUILD LOCALLY VIA TERMUX") { buildViaTermux() })\n        page.addView(action("CHECK OFFLINE BUILD ENGINE") { inspectBuildEngine() })
        page.addView(action("BUILD DEBUG APK") { buildViaTermux() }.apply {
            textSize = 15f
            setBackgroundColor(0xFF176B55.toInt())
        })
        val installRow = row()
        installRow.addView(action("Install built APK") { installApk(lastBuiltApk) }, weight())
        installRow.addView(action("Select APK to install") { pickApk() }, weight())
        page.addView(installRow)

        page.addView(TextView(this).apply {
            text = "OFFLINE AI CODER"
            textSize = 11f
            setTextColor(0xFF72DDB7.toInt())
            setPadding(0, 18, 0, 6)
        })
        page.addView(TextView(this).apply {
            text = "Qwen2.5-3B GGUF / llama.cpp ARM64 integration is not yet device-verified. The model is not bundled and AI generation is disabled until the native engine passes an on-device test."
            textSize = 12f
            setTextColor(0xFFFFD18A.toInt())
        })
        status = TextView(this).apply {
            text = "Ready • Project files are stored locally on this device"
            textSize = 11f
            setTextColor(0xFF9BAAC0.toInt())
            setPadding(0, 16, 0, 6)
        }
        page.addView(status)
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    private fun action(label: String, run: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 11f
        setOnClickListener { run() }
    }
    private fun updateStatus(message: String) { status.text = message }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun createProjectDialog() {
        val input = EditText(this).apply { hint = "Project name (e.g. WeatherApp)" }
        AlertDialog.Builder(this).setTitle("Create Android project").setView(input)
            .setPositiveButton("Create") { _, _ ->
                runCatching { projects.createProject(input.text.toString()) }
                    .onSuccess { projectLabel.text = "Project: ${it.name}"; openFile(projects.defaultEntryFile()); updateStatus("Created project ${it.name}") }
                    .onFailure { toast(it.message ?: "Could not create project") }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun chooseProject() {
        val list = projects.listProjects()
        if (list.isEmpty()) return toast("No projects found")
        AlertDialog.Builder(this).setTitle("Open project")
            .setItems(list.map { it.name }.toTypedArray()) { _, index ->
                projects.openProject(list[index])
                projectLabel.text = "Project: ${list[index].name}"
                openFile(projects.defaultEntryFile())
            }.show()
    }

    private fun showFiles() {
        val files = projects.listFiles()
        if (files.isEmpty()) return toast("Project is empty")
        AlertDialog.Builder(this).setTitle("Project files")
            .setItems(files.map { projects.relativePath(it) }.toTypedArray()) { _, index -> openFile(files[index]) }
            .show()
    }

    private fun createFileDialog() {
        val input = EditText(this).apply { hint = "src/main/Example.kt" }
        AlertDialog.Builder(this).setTitle("Create file (relative path)").setView(input)
            .setPositiveButton("Create") { _, _ ->
                runCatching {
                    val file = projects.createFile(input.text.toString())
                    openFile(file)
                    saveCurrentFile()
                }.onFailure { toast(it.message ?: "Invalid path") }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun openFile(file: File) {
        currentFile = file
        currentFileLabel.text = projects.relativePath(file)
        editor.setText(if (file.isFile) file.readText() else "")
        updateStatus("Opened ${projects.relativePath(file)}")
    }

    private fun saveCurrentFile() {
        val file = currentFile ?: return toast("Select a file first")
        runCatching {
            projects.writeFile(file, editor.text.toString())
            updateStatus("Saved ${projects.relativePath(file)} • ${file.length()} bytes")
        }.onFailure { toast(it.message ?: "Save failed") }
    }

    private fun pickZip() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        startActivityForResult(intent, REQUEST_IMPORT_ZIP)
    }

    private fun exportZip() {
        saveCurrentFile()
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "${projects.activeProject?.name ?: "DroidForgeProject"}.zip")
        }
        startActivityForResult(intent, REQUEST_EXPORT_ZIP)
    }

    private fun pickApk() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.android.package-archive"
        }
        startActivityForResult(intent, REQUEST_PICK_APK)
    }

    @Deprecated("Use Activity Result APIs in a future UI refactor")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_IMPORT_ZIP -> runCatching {
                val imported = ProjectArchive.import(this, uri)
                val target = projects.adoptImportedProject(imported.directory)
                projectLabel.text = "Project: ${target.name}"
                openFile(projects.defaultEntryFile())
                updateStatus("Imported ${imported.fileCount} files (${imported.bytesWritten / 1024} KiB)")
            }.onFailure { toast("ZIP import failed: ${it.message}") }
            REQUEST_EXPORT_ZIP -> runCatching {
                val count = projects.exportZip(uri)
                updateStatus("Exported $count project files")
                toast("Project ZIP exported")
            }.onFailure { toast("ZIP export failed: ${it.message}") }
            REQUEST_PICK_MODEL -> {
                updateStatus("Copying and loading GGUF model…")
                Thread {
                    val result = runCatching { qwen.load(uri) }
                    runOnUiThread {
                        result.onSuccess { updateStatus(it); toast(it) }
                            .onFailure { updateStatus("Offline AI not ready"); toast(it.message ?: "Model load failed") }
                    }
                }.start()
            }
            REQUEST_PICK_APK -> runCatching {
                val destination = File(cacheDir, "selected-install.apk")
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Cannot read selected APK" }
                    destination.outputStream().use { output -> input.copyTo(output) }
                }
                require(destination.length() > 0) { "Selected APK is empty" }
                installApk(destination)
            }.onFailure { toast("Could not open APK: ${it.message}") }
        }
    }

    private fun pickModel() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
        }
        startActivityForResult(intent, REQUEST_PICK_MODEL)
    }

    private fun askOfflineAi() {
        val prompt = EditText(this).apply { hint = "Describe the app or code change…"; minLines = 3 }
        AlertDialog.Builder(this).setTitle("Ask offline Qwen").setView(prompt)
            .setPositiveButton("Generate") { _, _ ->
                val userRequest = prompt.text.toString().trim()
                val request = if (userRequest.isBlank()) "" else """
                    You are DroidForgeAI, an autonomous Android application code generator.
                    User request: $userRequest

                    Generate a complete, buildable Android project update for the current project.
                    Return every changed or new file in this exact format, with no markdown fences:
                    // FILE: relative/path/from/project/root
                    complete file contents

                    Include required Gradle configuration, AndroidManifest.xml, Kotlin source,
                    resources and permissions. Use package com.example.offlineapp unless the user
                    explicitly requests another package. Do not omit imports or use placeholders.
                    If the task is too large, generate the smallest complete working version first.
                    Do not claim a build was run. Output only FILE blocks.
                """.trimIndent()
                if (request.isNotBlank()) {
                    updateStatus("Offline AI is generating…")
                    Thread {
                        val result = runCatching { qwen.generate(request) }
                        runOnUiThread {
                            result.onSuccess { answer ->
                                val output = TextView(this).apply { text = answer; textSize = 13f; setTextIsSelectable(true); setPadding(16, 12, 16, 12) }
                                AlertDialog.Builder(this).setTitle("Offline Qwen response")
                                    .setView(ScrollView(this).apply { addView(output) })
                                    .setPositiveButton("Apply files") { _, _ ->
                                        runCatching {
                                            val written = projects.applyGeneratedFiles(answer)
                                            updateStatus("Applied ${written.size} generated files to ${projects.activeProject?.name}")
                                            toast("Updated files:\\n" + written.joinToString("\\n"))
                                            openFile(projects.defaultEntryFile())
                                        }.onFailure { error ->
                                            updateStatus("Could not apply AI output")
                                            showLog(error.message ?: "AI output did not contain valid // FILE: blocks")
                                        }
                                    }
                                    .setNegativeButton("Close", null).show()
                                updateStatus("AI response ready. Review it, then apply files to the project.")
                            }.onFailure { updateStatus("Offline AI unavailable"); toast(it.message ?: "Inference failed") }
                        }
                    }.start()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun remoteBuildDialog() {
        val tokenInput = EditText(this).apply {
            hint = "GitHub fine-grained token (not shared in chat)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            singleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Build APK using GitHub Actions")
            .setMessage("Create a fine-grained token for sajjadbodenjnt/DroidForgeAI with Contents: Read and write, Actions: Read and write. The token is used only for this build and is not saved by this app. Do not use this on a public/shared phone.")
            .setView(tokenInput)
            .setPositiveButton("Upload & Build") { _, _ ->
                val token = tokenInput.text.toString().trim()
                val project = projects.activeProject ?: return@setPositiveButton toast("Open a project first")
                if (token.isBlank()) return@setPositiveButton toast("Enter a GitHub token")
                saveCurrentFile()
                updateStatus("Preparing project ZIP for GitHub Actions…")
                Thread {
                    val result = runCatching {
                        GitHubBuildClient(this, token).build(project, "assembleDebug") { message ->
                            runOnUiThread { updateStatus(message) }
                        }
                    }
                    runOnUiThread {
                        result.onSuccess { apk ->
                            lastBuiltApk = apk
                            updateStatus("REMOTE BUILD SUCCESS • " + apk.length() + " bytes")
                            AlertDialog.Builder(this).setTitle("Remote APK ready")
                                .setMessage("APK downloaded successfully. Size: " + apk.length() + " bytes")
                                .setPositiveButton("Install") { _, _ -> installApk(apk) }
                                .setNegativeButton("Close", null).show()
                        }.onFailure { error ->
                            updateStatus("REMOTE BUILD FAILED • " + error.message)
                            showLog(error.stackTraceToString())
                        }
                    }
                }.start()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun buildViaTermux() {
        val project = projects.activeProject ?: return toast("Open a project first")
        saveCurrentFile()
        AlertDialog.Builder(this).setTitle("Local build via Termux")
            .setMessage("Uses your installed Termux Java, Gradle and Android SDK. In Termux, run termux-setup-storage and set allow-external-apps=true in ~/.termux/termux.properties, then restart Termux. In Android Settings > Apps > DroidForgeAI > Permissions > Additional permissions, grant Run commands in Termux environment. Grant Termux storage access. Install unzip, Gradle, Java and Android SDK platform 35. Build runs offline; required Gradle dependencies must already be cached.")
            .setPositiveButton("Start build") { _, _ ->
                updateStatus("Preparing local Termux build…")
                Thread {
                    val result = runCatching {
                        TermuxBuildEngine(this).build(project) { message ->
                            runOnUiThread { updateStatus(message) }
                        }
                    }
                    runOnUiThread {
                        result.onSuccess {
                            updateStatus("Build dispatched to Termux. Check Downloads/DroidForgeAI/build.log")
                            toast("Termux build started")
                        }.onFailure { error ->
                            updateStatus("Termux build failed to start: " + error.message)
                            toast(error.message ?: "Termux build failed")
                        }
                    }
                }.start()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun inspectBuildEngine() {
        val result = buildEngine.inspect()
        if (result.ready) {
            updateStatus("Build engine files found. A device smoke test is still required.")
            toast("Runtime files found. Build will be attempted only after executable checks.")
        } else {
            val detail = result.missing.joinToString("\n• ", prefix = "Missing components:\n• ")
            updateStatus("Offline build engine is not ready • ${result.missing.size} components missing")
            AlertDialog.Builder(this).setTitle("Offline Build Engine not installed")
                .setMessage(detail + "\n\nThe standalone embedded engine is not bundled yet. Use BUILD DEBUG APK for the Termux-backed local build, or use the GitHub remote build option.")
                .setPositiveButton("OK", null).show()
        }
    }

    private fun buildDebugApk() {
        saveCurrentFile()
        val project = projects.activeProject ?: return toast("Create or open a project first")
        val readiness = buildEngine.inspect()
        if (!readiness.ready) {
            inspectBuildEngine()
            return
        }
        updateStatus("Building locally… do not close DroidForgeAI")
        Thread {
            val result = runCatching { buildEngine.build(project) }
            runOnUiThread {
                result.onSuccess { build ->
                    if (build.success && build.apk != null) {
                        lastBuiltApk = build.apk
                        updateStatus("BUILD SUCCESS • ${build.apk.name} • ${build.apk.length()} bytes")
                        AlertDialog.Builder(this).setTitle("APK build successful")
                            .setMessage("APK: ${build.apk.absolutePath}\nSize: ${build.apk.length()} bytes")
                            .setPositiveButton("Install") { _, _ -> installApk(build.apk) }
                            .setNegativeButton("Close", null).show()
                    } else {
                        updateStatus("BUILD FAILED • exit code ${build.exitCode}")
                        showLog(build.log)
                    }
                }.onFailure {
                    updateStatus("BUILD FAILED • ${it.message}")
                    toast(it.message ?: "Build failed")
                }
            }
        }.start()
    }

    private fun showLog(log: String) {
        val view = TextView(this).apply { text = log.takeLast(12000); textSize = 11f; setTextIsSelectable(true); setPadding(16, 12, 16, 12) }
        AlertDialog.Builder(this).setTitle("Build output").setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("Close", null).show()
    }

    private fun installApk(apk: File?) {
        if (apk == null || !apk.isFile || apk.length() == 0L) return toast("No valid APK selected")
        runCatching {
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        }.onFailure { toast("Cannot launch Android installer: ${it.message}") }
    }

    override fun onDestroy() {
        if (::projects.isInitialized) runCatching { qwen.close() }
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_PICK_MODEL = 204
        private const val REQUEST_IMPORT_ZIP = 201
        private const val REQUEST_EXPORT_ZIP = 202
        private const val REQUEST_PICK_APK = 203
    }
}
