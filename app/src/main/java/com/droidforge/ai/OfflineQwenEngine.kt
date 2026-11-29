package com.droidforge.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

class OfflineQwenEngine(private val context: Context) {
    companion object {
        init {
            System.loadLibrary("droidforge_llama")
        }
    }

    private external fun nativeLoadModel(modelPath: String, contextSize: Int, threads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeRelease()

    fun load(uri: Uri): String {
        val model = File(context.filesDir, "qwen-model.gguf")
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot read selected GGUF model" }
            FileOutputStream(model).use { output -> input.copyTo(output) }
        }
        require(model.length() > 100L * 1024L * 1024L) { "Selected file is too small to be a Qwen 3B GGUF model." }
        check(nativeLoadModel(model.absolutePath, 4096, Runtime.getRuntime().availableProcessors().coerceIn(2, 6))) {
            "llama.cpp could not load this GGUF model. Check model compatibility and available RAM."
        }
        return "Qwen GGUF loaded (${model.length() / (1024 * 1024)} MiB)"
    }

    fun generate(prompt: String, maxTokens: Int = 512): String {
        require(prompt.isNotBlank()) { "Prompt cannot be empty." }
        return nativeGenerate(prompt, maxTokens.coerceIn(32, 2048))
    }

    fun close() = nativeRelease()
}
