package com.droidforge.ai

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * On-device build-engine adapter.
 *
 * The runtime layout is deliberately explicit. The engine is considered ready
 * only when an Android-host-compatible JDK, Gradle distribution, SDK platform,
 * AAPT2 and offline dependency repository are present in app-private storage.
 * Merely bundling desktop Linux binaries does not satisfy these checks.
 */
class EmbeddedBuildEngine(context: Context) {
    private val root = File(context.filesDir, "engine")
    private val javaHome = File(root, "runtime/jdk")
    private val java = File(javaHome, "bin/java")
    private val gradle = File(root, "gradle/bin/gradle")
    private val sdk = File(root, "sdk")
    private val androidJar = File(sdk, "platforms/android-35/android.jar")
    private val aapt2 = File(sdk, "build-tools/35.0.0/aapt2")
    private val repository = File(root, "offline-maven")

    data class Status(val ready: Boolean, val missing: List<String>, val rootPath: String)
    data class BuildResult(val success: Boolean, val apk: File?, val log: String, val exitCode: Int?)

    fun inspect(): Status {
        val required = listOf(
            "Android-compatible Java runtime" to java,
            "Gradle launcher" to gradle,
            "Android SDK platform android-35" to androidJar,
            "Android Build Tools AAPT2" to aapt2,
            "Offline Maven repository" to repository
        )
        val missing = required.filterNot { it.second.exists() }.map { it.first }.toMutableList()
        val executableMissing = listOf(java, gradle, aapt2)
            .filter { it.exists() && !it.canExecute() }
        if (executableMissing.isNotEmpty()) {
            missing += "One or more required binaries are not executable in Android ARM64"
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
        require(settings.exists() || settingsKts.exists()) {
            "This folder is not an Android Gradle project (settings.gradle[.kts] missing)."
        }
        val outputDir = File(project, "app/build/outputs/apk")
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
                        if (log.length < 1_000_000) log.append(line).append('\n')
                    }
                    onLog(line)
                }
            }
        }.apply { name = "DroidForge-Gradle-Log"; isDaemon = true; start() }

        // Wait concurrently with output consumption so the timeout is effective.
        val finished = process.waitFor(45, TimeUnit.MINUTES)
        if (!finished) {
            process.destroyForcibly()
            reader.join(5_000)
            val timedOutLog = synchronized(log) { log.toString() } + "\nBuild timed out after 45 minutes."
            return BuildResult(false, null, timedOutLog, null)
        }
        reader.join(10_000)
        val exit = process.exitValue()
        val apk = if (exit == 0 && outputDir.isDirectory) {
            outputDir.walkTopDown().firstOrNull {
                it.isFile && it.extension.equals("apk", true)
            }
        } else null
        return BuildResult(exit == 0 && apk != null, apk, synchronized(log) { log.toString() }, exit)
    }
}
