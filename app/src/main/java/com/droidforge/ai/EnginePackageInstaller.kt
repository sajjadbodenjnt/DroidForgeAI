package com.droidforge.ai

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Installs a user-supplied, checksum-verified Android ARM64 toolchain bundle.
 *
 * ZIP layout:
 *   engine-package.json
 *   engine/runtime/jdk/bin/java
 *   engine/gradle/bin/gradle
 *   engine/sdk/platforms/android-35/android.jar
 *   engine/sdk/build-tools/35.0.0/{aapt2,d8,zipalign,apksigner}
 *   engine/offline-maven/**/*
 *
 * engine-package.json:
 *   {"schemaVersion":1,"files":{"engine/runtime/jdk/bin/java":"<sha256>", ...}}
 *
 * Checksums protect against corruption; they do not establish publisher identity.
 */
class EnginePackageInstaller(private val context: Context) {
    data class Result(val installed: Boolean, val files: Int, val bytes: Long, val message: String)

    companion object {
        private const val MANIFEST = "engine-package.json"
        private const val MAX_ENTRIES = 250_000
        private const val MAX_UNPACKED_BYTES = 8L * 1024L * 1024L * 1024L
        private val REQUIRED = listOf(
            "engine/runtime/jdk/bin/java",
            "engine/gradle/bin/gradle",
            "engine/sdk/platforms/android-35/android.jar",
            "engine/sdk/build-tools/35.0.0/aapt2",
            "engine/sdk/build-tools/35.0.0/d8",
            "engine/sdk/build-tools/35.0.0/zipalign",
            "engine/sdk/build-tools/35.0.0/apksigner"
        )
    }

    fun install(input: java.io.InputStream): Result {
        val base = context.filesDir
        val staging = File(base, "engine-staging")
        val destination = File(base, "engine")
        val backup = File(base, "engine-backup")
        deleteTree(staging)
        if (!staging.mkdirs()) return Result(false, 0, 0, "Cannot create staging directory")

        var entries = 0
        var totalBytes = 0L
        try {
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= MAX_ENTRIES) { "Package contains too many entries" }
                    val name = entry.name.replace('\\\\', '/')
                    val normalized = name.removeSuffix("/")
                    require(normalized.isNotBlank() && !normalized.startsWith("/") &&
                        !normalized.split('/').any { it == ".." || it.isBlank() }) {
                        "Unsafe ZIP path: $name"
                    }
                    require(normalized == MANIFEST || normalized.startsWith("engine/")) {
                        "Unexpected package entry: $name"
                    }
                    val target = File(staging, normalized).canonicalFile
                    require(target.path.startsWith(staging.canonicalPath + File.separator)) {
                        "ZIP path escapes staging directory"
                    }
                    if (entry.isDirectory) {
                        require(target.mkdirs() || target.isDirectory) { "Cannot create $name" }
                    } else {
                        require(target.parentFile?.let { it.mkdirs() || it.isDirectory } == true) {
                            "Cannot create parent for $name"
                        }
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                totalBytes += count
                                require(totalBytes <= MAX_UNPACKED_BYTES) { "Unpacked package exceeds 8 GiB limit" }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                    }
                    zip.closeEntry()
                }
            }

            val manifestFile = File(staging, MANIFEST)
            require(manifestFile.isFile) { "Package manifest is missing" }
            val manifest = JSONObject(manifestFile.readText())
            require(manifest.optInt("schemaVersion", -1) == 1) { "Unsupported engine package schema" }
            val hashes = manifest.optJSONObject("files") ?: error("Manifest files map is missing")
            REQUIRED.forEach { path ->
                require(hashes.has(path)) { "Manifest does not declare required file: $path" }
                val file = File(staging, path)
                require(file.isFile && file.length() > 0L) { "Required toolchain file is missing: $path" }
            }

            var verified = 0
            val iterator = hashes.keys()
            while (iterator.hasNext()) {
                val path = iterator.next()
                require(path.startsWith("engine/") && !path.split('/').any { it == ".." }) {
                    "Invalid manifest path: $path"
                }
                val file = File(staging, path).canonicalFile
                require(file.path.startsWith(staging.canonicalPath + File.separator) && file.isFile) {
                    "Manifest references missing or unsafe file: $path"
                }
                val expected = hashes.getString(path).lowercase()
                require(expected.matches(Regex("[0-9a-f]{64}"))) { "Invalid SHA-256 for $path" }
                require(sha256(file) == expected) { "SHA-256 mismatch: $path" }
                verified++
            }
            REQUIRED.forEach { path ->
                val file = File(staging, path)
                if (path.endsWith("/java") || path.endsWith("/gradle") ||
                    path.endsWith("/aapt2") || path.endsWith("/d8") ||
                    path.endsWith("/zipalign") || path.endsWith("/apksigner")) {
                    check(file.setExecutable(true, true)) { "Cannot mark executable: $path" }
                }
            }

            deleteTree(backup)
            if (destination.exists()) {
                check(destination.renameTo(backup)) { "Cannot back up existing engine installation" }
            }
            val stagedEngine = File(staging, "engine")
            if (!stagedEngine.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                error("Cannot activate verified engine package")
            }
            deleteTree(backup)
            deleteTree(staging)
            return Result(true, verified, totalBytes, "Verified and installed $verified files")
        } catch (error: Exception) {
            deleteTree(staging)
            return Result(false, 0, totalBytes, error.message ?: "Engine package installation failed")
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun deleteTree(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteTree)
        if (file.exists()) file.delete()
    }
}
