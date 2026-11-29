#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include <algorithm>
#include <mutex>
#include <string>
#include <vector>

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "DroidForgeLlama", __VA_ARGS__)

static llama_model *g_model = nullptr;
static llama_context *g_context = nullptr;
static std::mutex g_mutex;

static std::string from_jstring(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_droidforge_ai_OfflineQwenEngine_nativeLoadModel(
    JNIEnv *env, jobject, jstring model_path, jint context_size, jint threads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }

    llama_backend_init();
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    const std::string path = from_jstring(env, model_path);
    g_model = llama_model_load_from_file(path.c_str(), model_params);
    if (!g_model) {
        LOGE("Unable to load GGUF model: %s", path.c_str());
        return JNI_FALSE;
    }

    llama_context_params context_params = llama_context_default_params();
    context_params.n_ctx = static_cast<uint32_t>(std::max(512, context_size));
    context_params.n_batch = 512;
    context_params.n_threads = std::max(2, threads);
    context_params.n_threads_batch = std::max(2, threads);
    context_params.no_perf = true;
    g_context = llama_init_from_model(g_model, context_params);
    if (!g_context) {
        LOGE("Unable to create llama context");
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_droidforge_ai_OfflineQwenEngine_nativeGenerate(
    JNIEnv *env, jobject, jstring prompt_value, jint max_tokens) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_context) return env->NewStringUTF("Load a GGUF model first.");

    const std::string user_prompt = from_jstring(env, prompt_value);
    const std::string prompt =
        "<|im_start|>system\\nYou are Qwen, a helpful offline Android software engineering assistant. "
        "Give correct, concise answers and complete code when asked.\\n<|im_end|>\\n"
        "<|im_start|>user\\n" + user_prompt + "<|im_end|>\\n"
        "<|im_start|>assistant\\n";
    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    const int token_count = -llama_tokenize(vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
    if (token_count <= 0 || token_count > 3500) return env->NewStringUTF("Prompt is empty or exceeds the 3500-token limit.");

    std::vector<llama_token> tokens(token_count);
    if (llama_tokenize(vocab, prompt.c_str(), prompt.size(), tokens.data(), tokens.size(), true, true) < 0)
        return env->NewStringUTF("Prompt tokenization failed.");

    llama_memory_clear(llama_get_memory(g_context), true);
    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    sampler_params.no_perf = true;
    llama_sampler *sampler = llama_sampler_chain_init(sampler_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    llama_batch_ext *batch = llama_batch_ext_init(g_context);
    llama_batch_ext_clear(batch);
    for (int i = 0; i < token_count; ++i) {
        const int index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos position = i;
        llama_batch_ext_set_pos(batch, index, &position);
    }
    llama_batch_ext_set_output_logits(batch, token_count - 1, true);

    std::string output;
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        llama_batch_ext_free(batch);
        llama_sampler_free(sampler);
        return env->NewStringUTF("llama.cpp prompt evaluation failed.");
    }

    for (int step = 0; step < max_tokens; ++step) {
        const llama_token next = llama_sampler_sample(sampler, g_context, -1);
        if (llama_vocab_is_eog(vocab, next)) break;

        char piece[512];
        const int length = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, true);
        if (length > 0) output.append(piece, length);

        llama_batch_ext_clear(batch);
        const int index = llama_batch_ext_add_token(batch, 0, next);
        const llama_pos position = token_count + step;
        llama_batch_ext_set_pos(batch, index, &position);
        llama_batch_ext_set_output_logits(batch, index, true);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) break;
    }

    llama_batch_ext_free(batch);
    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_droidforge_ai_OfflineQwenEngine_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}
