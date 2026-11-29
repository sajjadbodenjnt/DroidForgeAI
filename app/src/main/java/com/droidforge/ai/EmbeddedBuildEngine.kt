package com.droidforge.ai

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * On-device build-engine adapter.
 *
 * This validates the expected runtime layout, but cannot prove that native
 * Android ARM64 tools execute correctly until a real on-device build succeeds.
 */
class EmbeddedBuildEngine(context: Context) {
    private val root = File(context.filesDir, "engine")
    private val javaHome = File(root, "runtime/jdk")
    private val java = File(javaHome, "bin/java")
    private val gradle = File(root, "gradle/bin/gradle")
    private val sdk = File(root, "sdk")
    private val androidJar = File(sdk, "platforms/android-35/android.jar")
    private val buildTools = File(sdk, "build-tools/35.0.0")
    private val aapt2 = File(buildTools, "aapt2")
    private val d8 = File(buildTools, "d8")
    private val zipalign = File(buildTools, "zipalign")
    private val apksigner = File(buildTools, "apksigner")
    private val repository = File(root, "offline-maven")

    data class Status(val ready: Boolean, val missing: List<String>, val rootPath: String)
    data class BuildResult(val success: Boolean, val apk: File?, val log: String, val exitCode: Int?)

    fun inspect(): Status {
        val requiredFiles = listOf(
            "Android-compatible Java runtime" to java,
            "Gradle launcher" to gradle,
            "Android SDK platform android-35/android.jar" to androidJar,
            "Build Tools AAPT2" to aapt2,
            "Build Tools D8" to d8,
            "Build Tools zipalign" to zipalign,
            "Build Tools apksigner" to apksigner
        )
        val missing = requiredFiles.filterNot { it.second.isFile }.map { it.first }.toMutableList()
        if (!repository.isDirectory || repository.walkTopDown().none {
                it.isFile && (it.extension == "pom" || it.extension == "jar" || it.extension == "aar")
            }) {
            missing += "Populated offline Maven repository (POM/JAR/AAR files)"
        }
        val binaries = listOf(java, gradle, aapt2, d8, zipalign, apksigner)
        if (binaries.any { it.isFile && !it.canExecute() }) {
            missing += "One or more Android ARM64 build binaries are not executable"
        }
        return Status(missing.isEmpty(), missing, root.absolutePath)
    }

    fun build(project: File, onLog: (String) -> Unit = {}): BuildResult {
        require(project.isDirectory) { "Select or create a project first." }
        val state = inspect()
        check(state.ready) {
            "Embedded Build Engine is incomplete. Missing: ${state.missing.joinToString()}. " +
                "Install verified Android ARM64 runtime packages before building."
        }
        val settings = File(project, "settings.gradle")
        val settingsKts = File(project, "settings.gradle.kts")
        require(settings.isFile || settingsKts.isFile) {
            "This folder is not an Android Gradle project (settings.gradle[.kts] missing)."
        }

        val outputDir = File(project, "app/build/outputs/apk")
        // Prevent an old APK from being reported as the result of a failed/new build.
        if (outputDir.exists() && !outputDir.deleteRecursively()) {
            error("Cannot clear previous APK output directory: ${outputDir.absolutePath}")
        }
        val buildStartedAt = System.currentTimeMillis()
        val command = listOf(
            "/system/bin/sh", gradle.absolutePath,
            "--offline", "--no-daemon", "--no-configuration-cache",
            "--max-workers=2", "assembleDebug"
        )
        val process = ProcessBuilder(command)
            .directory(project)
            .redirectErrorStream(true)
            .apply {
                environment()["JAVA_HOME"] = javaHome.absolutePath
                environment()["ANDROID_HOME"] = sdk.absolutePath
                environment()["ANDROID_SDK_ROOT"] = sdk.absolutePath
                environment()["GRADLE_USER_HOME"] = File(root, "gradle-user-home").absolutePath
                environment()["PATH"] = "${javaHome.absolutePath}/bin:/system/bin:/system/xbin"
                environment()["ORG_GRADLE_PROJECT_offline"] = "true"
            }
            .start()

        val log = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    synchronized(log) {
                        if (log.length < 1_000_000) log.append(line).append('\\n')
                    }
                    onLog(line)
                }
            }
        }.apply { name = "DroidForge-Gradle-Log"; isDaemon = true; start() }

        val finished = process.waitFor(45, TimeUnit.MINUTES)
        if (!finished) {
            process.destroyForcibly()
            reader.join(5_000)
            val timedOutLog = synchronized(log) { log.toString() } + "\\nBuild timed out after 45 minutes."
            return BuildResult(false, null, timedOutLog, null)
        }
        reader.join(10_000)
        val exit = process.exitValue()
        val candidate = if (exit == 0 && outputDir.isDirectory) {
            outputDir.walkTopDown().firstOrNull {
                it.isFile && it.extension.equals("apk", true) &&
                    it.length() > 0 && it.lastModified() >= buildStartedAt - 2_000
            }
        } else null
        val validApk = candidate?.let { apk ->
            runCatching {
                ZipFile(apk).use { zip ->
                    zip.getEntry("AndroidManifest.xml") != null
                }
            }.getOrDefault(false)
        } ?: false
        val apk = candidate.takeIf { validApk }
        val finalLog = synchronized(log) { log.toString() } +
            if (exit == 0 && apk == null) "\\nGradle exited successfully, but no fresh, valid APK was found." else ""
        return BuildResult(exit == 0 && apk != null, apk, finalLog, exit)
    }
}
