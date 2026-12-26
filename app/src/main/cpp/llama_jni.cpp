#include <jni.h>
#include <string>
#include <mutex>
#include <algorithm>
#include <thread>
#include <vector>
#include "llama.h"

namespace {
std::once_flag backendInit;
std::mutex modelMutex;
llama_model * model = nullptr;
llama_context * context = nullptr;
llama_sampler * sampler = nullptr;

void ensureBackend() {
    std::call_once(backendInit, []() {
        llama_backend_init();
    });
}

void unloadModelLocked() {
    if (sampler) {
        llama_sampler_free(sampler);
        sampler = nullptr;
    }
    if (context) {
        llama_free(context);
        context = nullptr;
    }
    if (model) {
        llama_model_free(model);
        model = nullptr;
    }
}
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_dogtale_agent_llm_LlamaNative_getBackendInfo(JNIEnv *env, jclass) {
    ensureBackend();
    const char *info = llama_print_system_info();
    return env->NewStringUTF(info != nullptr ? info : "llama.cpp loaded; system information unavailable");
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_dogtale_agent_llm_LlamaNative_loadModel(JNIEnv *env, jclass, jstring jModelPath) {
    if (jModelPath == nullptr) return JNI_FALSE;
    const char *path = env->GetStringUTFChars(jModelPath, nullptr);
    if (path == nullptr) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(modelMutex);
    if (model != nullptr && context != nullptr) {
        env->ReleaseStringUTFChars(jModelPath, path);
        return JNI_TRUE;
    }

    ensureBackend();
    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;
    model = llama_model_load_from_file(path, modelParams);
    env->ReleaseStringUTFChars(jModelPath, path);
    if (model == nullptr) return JNI_FALSE;

    llama_context_params contextParams = llama_context_default_params();
    contextParams.n_ctx = 1024;
    contextParams.n_batch = 128;
    contextParams.n_threads = std::max(2, std::min(4, (int) std::thread::hardware_concurrency()));
    contextParams.n_threads_batch = contextParams.n_threads;
    context = llama_init_from_model(model, contextParams);
    if (context == nullptr) {
        unloadModelLocked();
        return JNI_FALSE;
    }

    llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
    sampler = llama_sampler_chain_init(samplerParams);
    if (sampler == nullptr) {
        unloadModelLocked();
        return JNI_FALSE;
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    return JNI_TRUE;
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_dogtale_agent_llm_LlamaNative_isModelLoaded(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(modelMutex);
    return model != nullptr && context != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_dogtale_agent_llm_LlamaNative_generate(JNIEnv *env, jclass, jstring jPrompt, jint maxTokens) {
    if (jPrompt == nullptr) return env->NewStringUTF("Prompt is empty.");
    const char *promptChars = env->GetStringUTFChars(jPrompt, nullptr);
    if (promptChars == nullptr) return env->NewStringUTF("Could not read prompt.");
    std::string prompt(promptChars);
    env->ReleaseStringUTFChars(jPrompt, promptChars);

    std::lock_guard<std::mutex> lock(modelMutex);
    if (model == nullptr || context == nullptr || sampler == nullptr) {
        return env->NewStringUTF("Model is not loaded.");
    }

    const llama_vocab *vocab = llama_model_get_vocab(model);
    int32_t tokenCount = llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(),
                                        nullptr, 0, true, true);
    if (tokenCount >= 0) return env->NewStringUTF("Prompt tokenization failed.");
    std::vector<llama_token> tokens((size_t) -tokenCount);
    tokenCount = llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(),
                                tokens.data(), (int32_t) tokens.size(), true, true);
    if (tokenCount < 0) return env->NewStringUTF("Prompt tokenization failed.");
    tokens.resize((size_t) tokenCount);

    llama_memory_clear(llama_get_memory(context), true);
    llama_sampler_reset(sampler);

    llama_batch batch = llama_batch_init((int32_t) tokens.size(), 0, 1);
    for (int32_t i = 0; i < tokenCount; ++i) {
        batch.token[i] = tokens[(size_t) i];
        batch.pos[i] = i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == tokenCount - 1) ? 1 : 0;
    }
    batch.n_tokens = tokenCount;

    if (llama_decode(context, batch) != 0) {
        llama_batch_free(batch);
        return env->NewStringUTF("Prompt evaluation failed.");
    }
    llama_batch_free(batch);

    std::string output;
    const int limit = std::max(1, std::min((int) maxTokens, 160));
    for (int i = 0; i < limit; ++i) {
        llama_token next = llama_sampler_sample(sampler, context, -1);
        if (llama_vocab_is_eog(vocab, next)) break;

        char piece[256];
        int32_t pieceLength = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, true);
        if (pieceLength < 0) {
            std::vector<char> larger((size_t) -pieceLength);
            pieceLength = llama_token_to_piece(vocab, next, larger.data(),
                                               (int32_t) larger.size(), 0, true);
            if (pieceLength > 0) output.append(larger.data(), (size_t) pieceLength);
        } else if (pieceLength > 0) {
            output.append(piece, (size_t) pieceLength);
        }

        llama_sampler_accept(sampler, next);
        llama_token generated = next;
        llama_batch nextBatch = llama_batch_get_one(&generated, 1);
        if (llama_decode(context, nextBatch) != 0) break;
    }
    return env->NewStringUTF(output.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_dogtale_agent_llm_LlamaNative_unloadModel(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(modelMutex);
    unloadModelLocked();
}
