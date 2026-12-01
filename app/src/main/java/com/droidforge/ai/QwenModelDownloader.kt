package com.droidforge.ai

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Resumable official Hugging Face Qwen2.5-Coder-3B-Instruct Q4_K_M downloader. */
class QwenModelDownloader(context: Context) {
    private val model = File(context.filesDir, "qwen-model.gguf")
    private val partial = File(context.filesDir, "qwen-model.gguf.part")

    companion object {
        private const val MODEL_URL =
            "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf"
        private const val MIN_MODEL_BYTES = 1_800_000_000L
        private const val REQUIRED_FREE_BYTES = 2_600_000_000L
    }

    fun download(onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }): File {
        require((model.parentFile?.usableSpace ?: 0L) >= REQUIRED_FREE_BYTES) {
            "At least 2.6 GB free storage is required to download Qwen Q4_K_M."
        }
        var offset = partial.length()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "DroidForgeAI/1.0")
            if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
        }
        try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                "Model server returned HTTP $code."
            }
            val append = code == HttpURLConnection.HTTP_PARTIAL && offset > 0
            if (!append) {
                offset = 0L
                partial.delete()
            }
            val responseLength = connection.contentLengthLong.coerceAtLeast(0L)
            val total = if (append) offset + responseLength else responseLength
            FileOutputStream(partial, append).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    var downloaded = offset
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        onProgress(downloaded, total)
                    }
                    output.fd.sync()
                }
            }
            require(partial.length() >= MIN_MODEL_BYTES) {
                "Download is incomplete (${partial.length()} bytes). Retry to resume."
            }
            val magic = ByteArray(4)
            FileInputStream(partial).use { input ->
                require(input.read(magic) == 4 && String(magic, Charsets.US_ASCII) == "GGUF") {
                    "Downloaded file is not a valid GGUF model."
                }
            }
            if (model.exists()) check(model.delete()) { "Cannot replace old model." }
            check(partial.renameTo(model)) { "Cannot finalize downloaded model." }
            return model
        } finally {
            connection.disconnect()
        }
    }
}
