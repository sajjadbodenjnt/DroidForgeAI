package com.droidforge.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * App-private offline project workspace.
 * Model output format:
 * // FILE: app/src/main/java/com/example/app/MainActivity.kt
 * ```kotlin
 * ...
 * ```
 */
class OfflineWorkspace(private val context: Context) {
    val root: File = File(context.filesDir, "offline-workspace").apply { mkdirs() }
    var project: File = File(root, "MyOfflineApp")
        private set

    fun useProject(directory: File) {
        require(directory.isDirectory) { "Project directory does not exist" }
        project = directory.canonicalFile
    }

    fun createStarterProject(): File {
        project.mkdirs()
        write("settings.gradle.kts", """
            pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories { google(); mavenCentral() }
            }
            rootProject.name = "MyOfflineApp"
            include(":app")
        """.trimIndent())
        write("build.gradle.kts", """
            plugins {
                id("com.android.application") version "8.7.3" apply false
                id("org.jetbrains.kotlin.android") version "2.0.21" apply false
            }
        """.trimIndent())
        write("gradle.properties", """
            org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
            android.useAndroidX=true
            kotlin.code.style=official
        """.trimIndent())
        write("app/build.gradle.kts", """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
            }
            android {
                namespace = "com.example.offlineapp"
                compileSdk = 35
                defaultConfig {
                    applicationId = "com.example.offlineapp"
                    minSdk = 26
                    targetSdk = 35
                    versionCode = 1
                    versionName = "1.0"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                kotlinOptions { jvmTarget = "17" }
            }
        """.trimIndent())
        write("app/src/main/AndroidManifest.xml", """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application android:theme="@android:style/Theme.Material.Light.NoActionBar"
                    android:label="My Offline App" android:allowBackup="false">
                    <activity android:name=".MainActivity" android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
        """.trimIndent())
        write("app/src/main/java/com/example/offlineapp/MainActivity.kt", """
            package com.example.offlineapp

            import android.app.Activity
            import android.os.Bundle
            import android.widget.TextView

            class MainActivity : Activity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContentView(TextView(this).apply {
                        text = "Hello from your offline-built app!"
                        textSize = 22f
                        setPadding(32, 48, 32, 48)
                    })
                }
            }
        """.trimIndent())
        return project
    }

    fun applyModelFiles(response: String): List<String> {
        val marker = Regex("""(?m)^\s*//\s*FILE:\s*([^\r\n]+)\s*$""")
        val matches = marker.findAll(response).toList()
        require(matches.isNotEmpty()) {
            "AI output must contain file headers like // FILE: app/src/main/..."
        }
        val written = mutableListOf<String>()
        for (index in matches.indices) {
            val relative = matches[index].groupValues[1].trim().replace('\\', '/')
            require(relative.isNotBlank() && !relative.startsWith("/") &&
                relative.split('/').none { it == ".." }) { "Unsafe generated path: $relative" }
            val start = matches[index].range.last + 1
            val end = if (index + 1 < matches.size) matches[index + 1].range.first else response.length
            var body = response.substring(start, end).trim()
            body = body.removePrefix("```kotlin").removePrefix("```java")
                .removePrefix("```xml").removePrefix("```gradle")
                .removePrefix("```").trim()
            body = body.removeSuffix("```").trim()
            require(body.isNotBlank()) { "Empty generated file: $relative" }
            write(relative, body)
            written += relative
        }
        return written
    }

    fun write(relativePath: String, content: String) {
        val normalized = relativePath.replace('\\', '/')
        require(normalized.isNotBlank() && !normalized.startsWith("/") &&
            normalized.split('/').none { it == ".." }) { "Invalid project path" }
        val destination = File(project, normalized)
        require(destination.canonicalFile.toPath().startsWith(project.canonicalFile.toPath())) {
            "Path escapes project workspace"
        }
        destination.parentFile?.mkdirs()
        destination.writeText(content)
    }

    fun exportZip(destination: Uri): Int {
        require(project.isDirectory) { "Create or import a project first" }
        var count = 0
        val output = context.contentResolver.openOutputStream(destination)
            ?: error("Cannot open destination file")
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

    fun projectFileCount(): Int = if (project.exists()) project.walkTopDown().count { it.isFile } else 0
}
