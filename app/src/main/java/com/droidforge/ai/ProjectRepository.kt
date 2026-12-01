package com.droidforge.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectRepository(context: Context) {
    private val appContext = context.applicationContext
    private val workspace = OfflineWorkspace(appContext)
    private val root: File get() = workspace.root
    private val prefs = appContext.getSharedPreferences("workspace", Context.MODE_PRIVATE)

    val activeProject: File?
        get() {
            val name = prefs.getString("active_project", null) ?: return null
            val candidate = File(root, name).canonicalFile
            return candidate.takeIf { it.isDirectory && it.parentFile == root.canonicalFile }
        }

    fun listProjects(): List<File> = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
        ?.sortedBy { it.name.lowercase() }.orEmpty()

    fun createProject(rawName: String): File {
        val name = rawName.trim()
        require(name.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,39}"))) {
            "Use 1–40 letters, numbers, underscore or hyphen; start with a letter."
        }
        val directory = File(root, name)
        require(!directory.exists()) { "A project with this name already exists." }
        check(directory.mkdirs()) { "Could not create project folder." }
        workspace.useProject(directory)
        workspace.createStarterProject()
        prefs.edit().putString("active_project", name).apply()
        return directory
    }

    fun openProject(directory: File) {
        val safe = directory.canonicalFile
        require(safe.parentFile == root.canonicalFile && safe.isDirectory) { "Invalid project folder." }
        workspace.useProject(safe)
        prefs.edit().putString("active_project", safe.name).apply()
    }

    fun adoptImportedProject(imported: File): File {
        val target = File(root, "ImportedProject")
        target.deleteRecursively()
        imported.copyRecursively(target, overwrite = true)
        imported.deleteRecursively()
        openProject(target)
        return target
    }

    fun defaultEntryFile(): File {
        val project = activeProject ?: createProject("MyFirstApp")
        val candidates = listOf(
            "app/src/main/java/com/example/offlineapp/MainActivity.kt",
            "app/src/main/java/com/example/app/MainActivity.kt",
            "app/src/main/java/com/example/app/MainActivity.java"
        )
        return candidates.map { File(project, it) }.firstOrNull { it.isFile }
            ?: project.walkTopDown().firstOrNull { it.isFile && it.extension in setOf("kt", "java", "xml", "gradle", "kts") }
            ?: createFile("app/src/main/java/com/example/app/MainActivity.kt")
    }

    fun listFiles(): List<File> {
        val project = activeProject ?: return emptyList()
        return project.walkTopDown().filter { it.isFile }
            .sortedBy { it.relativeTo(project).path.lowercase() }.toList()
    }

    fun createFile(rawPath: String): File {
        val project = activeProject ?: error("No active project")
        val relative = validateRelative(rawPath)
        val file = File(project, relative).canonicalFile
        require(file.toPath().startsWith(project.canonicalFile.toPath())) { "File path escapes project." }
        require(!file.exists()) { "File already exists." }
        file.parentFile?.mkdirs()
        check(file.createNewFile()) { "Could not create file." }
        return file
    }

    fun writeFile(file: File, content: String) {
        val project = activeProject ?: error("No active project")
        val safe = file.canonicalFile
        require(safe.toPath().startsWith(project.canonicalFile.toPath())) { "File is outside the active project." }
        safe.parentFile?.mkdirs()
        safe.writeText(content)
    }

    fun relativePath(file: File): String {
        val project = activeProject ?: return file.name
        return runCatching { project.toPath().relativize(file.toPath()).toString() }.getOrDefault(file.name)
    }

    fun applyGeneratedFiles(response: String): List<String> {
        check(activeProject != null) { "Create or open a project first." }
        return workspace.applyModelFiles(response)
    }

    fun exportZip(destination: Uri): Int {
        val project = activeProject ?: error("No active project")
        val output = appContext.contentResolver.openOutputStream(destination)
            ?: error("Cannot open selected export destination.")
        var count = 0
        ZipOutputStream(output.buffered()).use { zip ->
            project.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = project.toPath().relativize(file.toPath()).toString()
                    .replace(File.separatorChar, '/')
                zip.putNextEntry(ZipEntry("${project.name}/$relative"))
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    private fun validateRelative(path: String): String {
        val normalized = path.trim().replace('\\', '/')
        require(normalized.isNotBlank() && !normalized.startsWith("/") &&
            normalized.split('/').none { it.isBlank() || it == "." || it == ".." }) {
            "Invalid relative file path."
        }
        return normalized
    }
}
