package com.droidforge.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/** Optional Qwen runtime: the app must still open when JNI is absent. */
class OfflineQwenEngine(private val context: Context) {
    companion object { private const val MODEL_NAME = "qwen-model.gguf" }

    private val nativeAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("droidforge_llama"); true }.getOrDefault(false)
    }
    private var modelLoaded = false
    private val modelFile = File(context.filesDir, MODEL_NAME)

    fun status(): String = when {
        !nativeAvailable -> "llama.cpp ARM64 library is not installed in this APK."
        modelLoaded -> "Offline Qwen model is loaded and ready."
        modelFile.isFile -> "GGUF model is present. Load it to start inference."
        else -> "No GGUF model selected."
    }

    private external fun nativeLoadModel(modelPath: String, contextSize: Int, threads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeRelease()

    @Synchronized
    fun load(uri: Uri): String {
        check(nativeAvailable) {
            "Offline AI is not enabled in this APK: the ARM64 llama.cpp library is missing. Project editing remains available."
        }
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (size > 0 && context.filesDir.usableSpace < size + 256L * 1024L * 1024L) {
            error("Not enough free storage for this model plus working memory.")
        }
        val temp = File(context.filesDir, "$MODEL_NAME.part")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot read selected GGUF model." }
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            require(temp.length() >= 512L * 1024L * 1024L) {
                "The selected file is too small for the configured Qwen2.5-3B model."
            }
            if (modelFile.exists()) check(modelFile.delete()) { "Cannot replace previous model file." }
            check(temp.renameTo(modelFile)) { "Could not finalize model file." }
            if (modelLoaded) runCatching { nativeRelease() }
            modelLoaded = nativeLoadModel(
                modelFile.absolutePath, 4096,
                Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            )
            check(modelLoaded) { "llama.cpp could not load this GGUF. Check format and available RAM." }
            return "Qwen GGUF loaded (${modelFile.length() / (1024 * 1024)} MiB)."
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    @Synchronized
    fun downloadAndLoad(onProgress: (Long, Long) -> Unit = { _, _ -> }): String {
        check(nativeAvailable) { "The ARM64 llama.cpp runtime is missing from this APK." }
        val downloaded = QwenModelDownloader(context).download(onProgress)
        if (modelLoaded) runCatching { nativeRelease() }
        modelLoaded = nativeLoadModel(
            downloaded.absolutePath, 4096,
            Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        )
        check(modelLoaded) { "The downloaded GGUF could not be loaded. Check available RAM." }
        return "Qwen2.5-Coder-3B Q4_K_M loaded (${downloaded.length() / (1024 * 1024)} MiB)."
    }

    @Synchronized
    fun generate(prompt: String, maxTokens: Int = 1024): String {
        require(modelLoaded) { "Load a compatible Qwen GGUF model first." }
        require(prompt.isNotBlank()) { "Prompt cannot be empty." }
        return nativeGenerate(prompt, maxTokens.coerceIn(32, 1024))
    }

    @Synchronized
    fun close() {
        if (modelLoaded && nativeAvailable) runCatching { nativeRelease() }
        modelLoaded = false
    }
}