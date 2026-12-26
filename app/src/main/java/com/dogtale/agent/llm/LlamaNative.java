package com.dogtale.agent.llm;

/** JNI entry point for Dogtale's on-device llama.cpp runtime. */
public final class LlamaNative {
    static {
        System.loadLibrary("dogtale_llama");
    }

    private LlamaNative() {
    }

    public static native String getBackendInfo();
    public static native boolean loadModel(String modelPath);
    public static native boolean isModelLoaded();
    public static native String generate(String prompt, int maxTokens);
    public static native void unloadModel();
}
