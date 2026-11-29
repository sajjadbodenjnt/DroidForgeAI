package com.droidforge.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class ImportedProject(val directory: File, val fileCount: Int, val bytesWritten: Long)

object ProjectArchive {
    private const val MAX_FILES = 20_000
    private const val MAX_UNCOMPRESSED_BYTES = 2L * 1024L * 1024L * 1024L

    fun import(context: Context, uri: Uri): ImportedProject {
        val root = File(context.filesDir, "projects").apply { mkdirs() }
        val target = File(root, "active")
        val staging = File(root, "active_importing")
        staging.deleteRecursively()
        staging.mkdirs()

        var files = 0
        var bytes = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Cannot open selected ZIP archive")
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    require(name.isNotBlank() && !name.startsWith("/") && !name.split('/').contains("..")) {
                        "Unsafe ZIP entry path: $name"
                    }
                    val output = File(staging, name)
                    val canonicalRoot = staging.canonicalFile
                    val canonicalOutput = output.canonicalFile
                    require(canonicalOutput.toPath().startsWith(canonicalRoot.toPath())) {
                        "ZIP path escapes project directory"
                    }
                    if (entry.isDirectory) {
                        output.mkdirs()
                    } else {
                        files++
                        require(files <= MAX_FILES) { "ZIP contains too many files" }
                        output.parentFile?.mkdirs()
                        FileOutputStream(output).use { stream ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                bytes += count
                                require(bytes <= MAX_UNCOMPRESSED_BYTES) { "Uncompressed ZIP exceeds 2 GiB limit" }
                                stream.write(buffer, 0, count)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val projectRoot = locateProjectRoot(staging)
                ?: error("ZIP does not contain settings.gradle(.kts) or build.gradle(.kts)")
            val normalized = File(root, "active_ready")
            normalized.deleteRecursively()
            if (projectRoot == staging) {
                check(staging.renameTo(normalized)) { "Could not finalize imported project" }
            } else {
                check(projectRoot.copyRecursively(normalized, overwrite = true).isSuccess) {
                    "Could not prepare project folder"
                }
                staging.deleteRecursively()
            }
            target.deleteRecursively()
            check(normalized.renameTo(target)) { "Could not activate imported project" }
            return ImportedProject(target, files, bytes)
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun locateProjectRoot(directory: File): File? {
        if (File(directory, "settings.gradle").isFile ||
            File(directory, "settings.gradle.kts").isFile ||
            (File(directory, "build.gradle").isFile || File(directory, "build.gradle.kts").isFile)
        ) return directory
        val children = directory.listFiles()?.filter { it.isDirectory } ?: return null
        if (children.size == 1) return locateProjectRoot(children.first())
        return children.asSequence().mapNotNull { locateProjectRoot(it) }.firstOrNull()
    }
}
