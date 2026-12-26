#include <jni.h>
#include <string>
#include <mutex>
#include "llama.h"

extern "C"
JNIEXPORT jstring JNICALL
Java_com_dogtale_agent_llm_LlamaNative_getBackendInfo(JNIEnv *env, jclass) {
    static std::once_flag backendInit;
    std::call_once(backendInit, []() {
        llama_backend_init();
    });

    const char *info = llama_print_system_info();
    return env->NewStringUTF(info != nullptr ? info : "llama.cpp loaded; system information unavailable");
}
