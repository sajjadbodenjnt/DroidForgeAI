package com.droidforge.ai

import android.app.Activity
import android.content.Intent
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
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
        root.addView(label("DroidForgeAI Offline", 28f, 0xFFFFFFFF.toInt()))
        root.addView(label("On-device AI • Project workspace • Local APK workflow", 13f, 0xFFB8C4D8.toInt()))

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
        root.addView(button("Apply AI-generated files to project") { applyAiFiles() })
        answerView = label("Choose a compatible Qwen GGUF model to enable offline code generation.", 13f, 0xFFE5EAF2.toInt())
        root.addView(answerView)

        root.addView(section("3. Offline APK build"))
        root.addView(label(
            "No GitHub or cloud build is used. Export the project ZIP, then build it in Termux with your locally installed JDK, Gradle and Android SDK. This avoids pretending an Android app sandbox can execute Gradle by itself.",
            13f, 0xFFB8C4D8.toInt()
        ))
        root.addView(button("Build APK offline in Termux") { buildOfflineWithTermux() })
        root.addView(button("Export project ZIP for offline build") { chooseExport() })
        buildInstructions = label(
            "After exporting: in Termux run:\ntermux-setup-storage\ncd ~/storage/downloads\nunzip -o MyOfflineApp.zip -d DroidForgeBuild\ncd DroidForgeBuild/MyOfflineApp\ngradle --offline assembleDebug\n\nAPK: app/build/outputs/apk/debug/app-debug.apk",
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
        if (directory != null && ::buildInstructions.isInitialized) {
            buildInstructions.text = "After exporting the ZIP, run in Termux:\ntermux-setup-storage\ncd ~/storage/downloads\nmkdir -p ~/DroidForgeBuild && cd ~/DroidForgeBuild\nunzip -o ${directory.name}.zip\ncd ${directory.name}\ngradle --offline assembleDebug\n\nAPK: app/build/outputs/apk/debug/app-debug.apk"
        }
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

    private fun buildOfflineWithTermux() {
        val directory = projectDirectory
        if (directory == null) {
            status.text = "Create or import a project first."
            return
        }
        status.text = "Preparing project ZIP in Downloads for local Termux build…"
        worker.execute {
            try {
                val zipName = "${directory.name}.zip"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, zipName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("Cannot create ZIP in Downloads")
                val output = contentResolver.openOutputStream(uri) ?: error("Cannot write project ZIP")
                ZipOutputStream(output.buffered()).use { zip ->
                    directory.walkTopDown().filter { it.isFile }.forEach { file ->
                        val relative = directory.toPath().relativize(file.toPath()).toString()
                            .replace(File.separatorChar, '/')
                        zip.putNextEntry(ZipEntry("${directory.name}/$relative"))
                        file.inputStream().buffered().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
                val projectName = directory.name
                val shell = """
                    set -e
                    mkdir -p ~/DroidForgeBuild
                    cd ~/DroidForgeBuild
                    unzip -o ~/storage/downloads/$zipName
                    cd $projectName
                    export ANDROID_HOME=${'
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
                runOnUiThread {
                    status.text = "Exported $count files. Use the Termux commands shown above for offline Gradle build."
                }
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
            status.text = "Select the APK produced by your offline Gradle build first."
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
}{ANDROID_HOME:-${'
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
                runOnUiThread {
                    status.text = "Exported $count files. Use the Termux commands shown above for offline Gradle build."
                }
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
            status.text = "Select the APK produced by your offline Gradle build first."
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
}HOME/android-sdk}
                    test -d "${'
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
                runOnUiThread {
                    status.text = "Exported $count files. Use the Termux commands shown above for offline Gradle build."
                }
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
            status.text = "Select the APK produced by your offline Gradle build first."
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
}ANDROID_HOME/platforms" || { echo "ANDROID_HOME is wrong or Android SDK is missing"; exit 20; }
                    printf 'sdk.dir=%s\\n' "${'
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
                runOnUiThread {
                    status.text = "Exported $count files. Use the Termux commands shown above for offline Gradle build."
                }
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
            status.text = "Select the APK produced by your offline Gradle build first."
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
}ANDROID_HOME" > local.properties
                    gradle --offline --no-daemon assembleDebug
                    cp app/build/outputs/apk/debug/app-debug.apk ~/storage/downloads/$projectName-debug.apk
                    echo "BUILD_SUCCESS: ~/storage/downloads/$projectName-debug.apk"
                """.trimIndent()
                runOnUiThread {
                    try {
                        val intent = Intent("com.termux.RUN_COMMAND").apply {
                            setClassName("com.termux", "com.termux.app.RunCommandService")
                            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", shell))
                            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                        }
                        startService(intent)
                        status.text = "Termux build command sent. When it finishes, choose the APK from Downloads and tap Install. Termux must allow external app commands."
                    } catch (error: Exception) {
                        status.text = "Could not start Termux: ${error.message}. Install Termux, enable allow-external-apps, then retry."
                    }
                }
            } catch (error: Exception) {
                runOnUiThread { status.text = "Offline build preparation failed: ${error.message}" }
            }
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
                runOnUiThread {
                    status.text = "Exported $count files. Use the Termux commands shown above for offline Gradle build."
                }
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
            status.text = "Select the APK produced by your offline Gradle build first."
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
