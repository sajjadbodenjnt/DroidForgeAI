package com.droidforge.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipOutputStream

/**
 * Local build adapter using the user's installed Termux toolchain.
 * This is not a bundled, standalone JDK/SDK.
 */
class TermuxBuildEngine(private val context: Context) {
    fun isInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo("com.termux", 0)
    }.isSuccess

    fun build(project: File, onStatus: (String) -> Unit) {
        require(isInstalled()) { "Termux is not installed. Install Termux first." }
        val base = "/storage/emulated/0/Download/DroidForgeAI"
        val inputName = "project-input.zip"
        val scriptName = "build-project.sh"
        val logName = "build.log"
        val resultName = "build-result.txt"
        val apkName = "DroidForgeAI-built.apk"
        val inputUri = createDownload(inputName, "application/zip")
        val scriptUri = createDownload(scriptName, "text/x-shellscript")
        createDownload(logName, "text/plain")
        createDownload(resultName, "text/plain")
        createDownload(apkName, "application/vnd.android.package-archive")

        context.contentResolver.openOutputStream(inputUri, "wt").use { raw ->
            requireNotNull(raw) { "Cannot create project ZIP in Downloads." }
            ZipOutputStream(raw.buffered()).use { zip ->
                val root = project.toPath()
                project.walkTopDown()
                    .filter { it.isFile && !it.path.contains("/.gradle/") && !it.path.contains("/build/") }
                    .forEach { file ->
                        val relative = root.relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                        zip.putNextEntry(java.util.zip.ZipEntry(relative))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
        }

        val script = """
            #!/data/data/com.termux/files/usr/bin/bash
            set -u
            BASE="$base"
            WORK="${'$'}HOME/.droidforge/build-work"
            mkdir -p "${'$'}WORK"
            : > "$base/$logName"
            echo "RUNNING" > "$base/$resultName"
            exec > >(tee -a "$base/$logName") 2>&1
            fail() { echo "FAILED: $*" > "$base/$resultName"; exit 1; }
            command -v unzip >/dev/null 2>&1 || fail "Run: pkg install unzip"
            command -v java >/dev/null 2>&1 || fail "Install an Android-compatible JDK in Termux"

            rm -rf "${'$'}WORK/project"
            mkdir -p "${'$'}WORK/project"
            unzip -q "$base/$inputName" -d "${'$'}WORK/project" || fail "Project ZIP extraction failed"
            ROOT="$(find "${'$'}WORK/project" -type f \( -name settings.gradle -o -name settings.gradle.kts \) -print | head -n1)"
            [ -n "${'$'}ROOT" ] || fail "settings.gradle(.kts) not found"
            ROOT="$(dirname "${'$'}ROOT")"
            [ -f "${'$'}ROOT/app/build.gradle" ] || [ -f "${'$'}ROOT/app/build.gradle.kts" ] || fail "Android app module not found"
            SDK=""
            for CANDIDATE in "${'$'}{ANDROID_HOME:-}" "${'$'}HOME/android-sdk" "${'$'}HOME/Android/Sdk" "${'$'}PREFIX/opt/android-sdk"; do
              if [ -n "${'$'}CANDIDATE" ] && [ -f "${'$'}CANDIDATE/platforms/android-35/android.jar" ]; then SDK="${'$'}CANDIDATE"; break; fi
            done
            [ -n "${'$'}SDK" ] || fail "Android SDK android-35 not found. Set ANDROID_HOME and install platform/build-tools."
            export ANDROID_HOME="${'$'}SDK" ANDROID_SDK_ROOT="${'$'}SDK"
            cd "${'$'}ROOT" || fail "Cannot enter project directory"
            rm -rf app/build/outputs/apk/debug
            if [ -f ./gradlew ]; then
              chmod +x ./gradlew
              if ! ./gradlew --offline --no-daemon --max-workers=2 assembleDebug; then
                echo "Offline cache incomplete; retrying once online to download missing Gradle dependencies."
                ./gradlew --no-daemon --max-workers=2 assembleDebug || fail "Gradle build failed even with network access."
              fi
            else
              GRADLE_HOME="${'$'}HOME/.droidforge/gradle-8.9"
              if [ ! -x "${'$'}GRADLE_HOME/bin/gradle" ]; then
                command -v curl >/dev/null 2>&1 || fail "Install curl first: pkg install curl"
                command -v unzip >/dev/null 2>&1 || fail "Install unzip first: pkg install unzip"
                mkdir -p "${'$'}HOME/.droidforge"
                curl -fL --retry 3 "https://services.gradle.org/distributions/gradle-8.9-bin.zip" -o "${'$'}HOME/.droidforge/gradle-8.9-bin.zip" || fail "Could not download the pinned Gradle 8.9 runtime"
                unzip -q "${'$'}HOME/.droidforge/gradle-8.9-bin.zip" -d "${'$'}HOME/.droidforge" || fail "Gradle 8.9 archive extraction failed"
              fi
              if ! "${'$'}GRADLE_HOME/bin/gradle" --offline --no-daemon --max-workers=2 assembleDebug; then
                echo "Offline cache incomplete; retrying once online to download missing Gradle dependencies."
                "${'$'}GRADLE_HOME/bin/gradle" --no-daemon --max-workers=2 assembleDebug || fail "Gradle build failed even with network access."
              fi
            fi
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9"
              if [ ! -x "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" ]; then
                command -v curl >/dev/null 2>&1 || fail "Install curl first: pkg install curl"
                command -v unzip >/dev/null 2>&1 || fail "Install unzip first: pkg install unzip"
                mkdir -p "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge"
                curl -fL --retry 3 "https://services.gradle.org/distributions/gradle-8.9-bin.zip" -o "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" || fail "Could not download the pinned Gradle 8.9 runtime"
                unzip -q "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" -d "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge" || fail "Gradle 8.9 archive extraction failed"
              fi
              "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" --offline --no-daemon --max-workers=2 assembleDebug
            fi || fail "Gradle build failed. Missing cached plugins/dependencies must be downloaded once before offline builds."
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" --offline --no-daemon --max-workers=2 assembleDebug; then\n                echo "Offline dependency cache incomplete; retrying once with network to prepare the cache."\n                "${'
            fi || fail "Gradle build failed. Missing cached plugins/dependencies must be downloaded once before offline builds."
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9"
              if [ ! -x "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" ]; then
                command -v curl >/dev/null 2>&1 || fail "Install curl first: pkg install curl"
                command -v unzip >/dev/null 2>&1 || fail "Install unzip first: pkg install unzip"
                mkdir -p "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge"
                curl -fL --retry 3 "https://services.gradle.org/distributions/gradle-8.9-bin.zip" -o "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" || fail "Could not download the pinned Gradle 8.9 runtime"
                unzip -q "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" -d "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge" || fail "Gradle 8.9 archive extraction failed"
              fi
              "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" --offline --no-daemon --max-workers=2 assembleDebug
            fi || fail "Gradle build failed. Missing cached plugins/dependencies must be downloaded once before offline builds."
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" --no-daemon --max-workers=2 assembleDebug || fail "Gradle build failed even with network access."\n              fi
            fi || fail "Gradle build failed. Missing cached plugins/dependencies must be downloaded once before offline builds."
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9"
              if [ ! -x "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" ]; then
                command -v curl >/dev/null 2>&1 || fail "Install curl first: pkg install curl"
                command -v unzip >/dev/null 2>&1 || fail "Install unzip first: pkg install unzip"
                mkdir -p "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge"
                curl -fL --retry 3 "https://services.gradle.org/distributions/gradle-8.9-bin.zip" -o "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" || fail "Could not download the pinned Gradle 8.9 runtime"
                unzip -q "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge/gradle-8.9-bin.zip" -d "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}HOME/.droidforge" || fail "Gradle 8.9 archive extraction failed"
              fi
              "${'
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
}GRADLE_HOME/bin/gradle" --offline --no-daemon --max-workers=2 assembleDebug
            fi || fail "Gradle build failed. Missing cached plugins/dependencies must be downloaded once before offline builds."
            APK="$(find . -type f -path '*/build/outputs/apk/debug/*.apk' -size +0c -print | head -n1)"
            [ -n "${'$'}APK" ] || fail "No non-empty Debug APK was produced"
            cp "${'$'}APK" "$base/$apkName" || fail "Could not copy APK to Downloads"
            echo "SUCCESS:$base/$apkName" > "$base/$resultName"
            echo "BUILD SUCCESS: $base/$apkName"
        """.trimIndent()
        context.contentResolver.openOutputStream(scriptUri, "wt").use { out ->
            requireNotNull(out) { "Cannot write Termux build script." }
            out.write(script.toByteArray())
        }

        onStatus("Exported project. Launching Termux build worker…")
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("$base/$scriptName"))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", base)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        onStatus("Build command sent to Termux. Check Downloads/DroidForgeAI/build.log and build-result.txt. APK output: Downloads/DroidForgeAI/$apkName")
    }

    private fun createDownload(name: String, mime: String): Uri {\n        check(android.os.Build.VERSION.SDK_INT >= 29) { "Termux bridge requires Android 10 or newer for shared Downloads access." }
        context.contentResolver.delete(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(name)
        )
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DroidForgeAI")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create Downloads/$name")
    }
}
