package com.droidforge.ai

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class GitHubBuildClient(private val context: Context, private val token: String) {
    private val owner = "sajjadbodenjnt"
    private val repository = "DroidForgeAI"
    private val branch = "main"

    fun build(projectDirectory: File, buildTask: String, onStatus: (String) -> Unit): File {
        require(token.startsWith("github_pat_") || token.startsWith("ghp_")) {
            "Enter a GitHub fine-grained token with Contents: Read and write and Actions: Read and write permissions."
        }
        val repositoryInfo = jsonRequest("GET", "")
        require(repositoryInfo.optBoolean("private")) {
            "Security block: make this GitHub repository Private before uploading a project ZIP. Public repositories expose uploaded source archives."
        }
        val archive = File(context.cacheDir, "project-upload.zip")
        zipDirectory(projectDirectory, archive)
        require(archive.length() <= 80L * 1024L * 1024L) {
            "Project ZIP is larger than the GitHub Contents API 80 MiB safety limit. Use a smaller archive."
        }
        val archivePath = "incoming/project-${System.currentTimeMillis()}.zip"
        onStatus("Uploading project archive to repository build input…")
        val payload = JSONObject()
            .put("message", "Queue DroidForgeAI remote APK build")
            .put("content", Base64.encodeToString(archive.readBytes(), Base64.NO_WRAP))
            .put("branch", branch)
        request("PUT", "/contents/$archivePath", payload.toString())

        val startedAt = System.currentTimeMillis()
        onStatus("Starting GitHub Actions Gradle build…")
        request("POST", "/actions/workflows/android-ci.yml/dispatches",
            JSONObject().put("ref", branch).put("inputs",
                JSONObject().put("archive_path", archivePath).put("build_task", buildTask)).toString())

        val run = waitForRun(startedAt, onStatus)
        val runId = run.getLong("id")
        if (run.optString("conclusion") != "success") {
            error("Remote Gradle build failed: ${run.optString("conclusion")}. Open GitHub Actions for logs.")
        }
        onStatus("Build succeeded. Downloading APK artifact…")
        val artifacts = jsonRequest("GET", "/actions/runs/$runId/artifacts")
            .getJSONArray("artifacts")
        require(artifacts.length() > 0) { "Build succeeded but no APK artifact was uploaded." }
        val artifact = artifacts.getJSONObject(0)
        require(!artifact.optBoolean("expired")) { "Build artifact has expired." }
        val download = URL(artifact.getString("archive_download_url"))
        val artifactZip = File(context.cacheDir, "build-artifact.zip")
        downloadArtifact(download, artifactZip)
        val apk = File(context.filesDir, "built-app.apk")
        ZipInputStream(artifactZip.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name.endsWith(".apk", ignoreCase = true)) {
                    apk.outputStream().use { output -> zip.copyTo(output) }
                    break
                }
            }
        }
        artifactZip.delete()
        require(apk.isFile && apk.length() > 0) { "Artifact ZIP did not contain an APK." }
        try {
            val metadata = jsonRequest("GET", "/contents/$archivePath?ref=$branch")
            request("DELETE", "/contents/$archivePath", JSONObject()
                .put("message", "Remove temporary DroidForgeAI build input")
                .put("sha", metadata.getString("sha"))
                .put("branch", branch).toString())
        } catch (_: Exception) {
            // A failed cleanup does not invalidate the downloaded APK; remove the input manually if needed.
        }
        archive.delete()
        return apk
    }

    private fun waitForRun(startedAt: Long, onStatus: (String) -> Unit): JSONObject {
        val deadline = System.currentTimeMillis() + 25 * 60 * 1000L
        while (System.currentTimeMillis() < deadline) {
            val runs = jsonRequest("GET",
                "/actions/workflows/android-ci.yml/runs?event=workflow_dispatch&branch=$branch&per_page=10")
                .getJSONArray("workflow_runs")
            var candidate: JSONObject? = null
            for (index in 0 until runs.length()) {
                val item = runs.getJSONObject(index)
                val created = item.optString("created_at")
                if (created.isNotBlank() && runCatching {
                    java.time.Instant.parse(created).toEpochMilli() >= startedAt - 60_000
                }.getOrDefault(false)) {
                    candidate = item
                    break
                }
            }
            if (candidate != null) {
                val status = candidate.getString("status")
                if (status == "completed") return candidate
                onStatus("GitHub Actions: $status…")
            } else {
                onStatus("Waiting for GitHub Actions to register the build…")
            }
            Thread.sleep(8_000)
        }
        error("Timed out waiting for GitHub Actions. Check the Actions tab.")
    }

    private fun zipDirectory(directory: File, destination: File) {
        java.util.zip.ZipOutputStream(destination.outputStream().buffered()).use { zip ->
            val base = directory.toPath()
            directory.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = base.relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                zip.putNextEntry(java.util.zip.ZipEntry(relative))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun request(method: String, path: String, body: String): String {
        val connection = URL("https://api.github.com/repos/$owner/$repository$path")
            .openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.connectTimeout = 30_000
        connection.readTimeout = 120_000
        if (method in setOf("POST", "PUT", "PATCH", "DELETE") && body.isNotEmpty()) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (code !in 200..299) error("GitHub API $code: $response")
        return response
    }

    private fun jsonRequest(method: String, path: String): JSONObject =
        JSONObject(request(method, path, "{}"))

    private fun downloadArtifact(url: URL, destination: File) {
        val connection = url.openConnection() as HttpURLConnection
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.connectTimeout = 30_000
        connection.readTimeout = 180_000
        val code = connection.responseCode
        require(code in 200..299) { "Artifact download failed: HTTP $code" }
        connection.inputStream.use { input ->
            destination.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        connection.disconnect()
    }
}
