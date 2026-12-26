package com.dogtale.agent.llm;

/** JNI entry point for Dogtale's on-device llama.cpp runtime. */
public final class LlamaNative {
    static {
        System.loadLibrary("dogtale_llama");
    }

    private LlamaNative() {
    }

    public static native String getBackendInfo();
}
