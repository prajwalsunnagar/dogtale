package com.dogtale.agent.llm;

import android.content.Context;
import android.os.Environment;

import java.io.File;

/**
 * Single source of truth for the active local GGUF model.
 * Change this profile to select another llama.cpp-compatible GGUF model.
 */
public final class LocalModelConfig {
    public static final String DISPLAY_NAME = "Qwen2.5 0.5B Instruct (Q4_K_M)";
    public static final String FILE_NAME = "qwen2.5-0.5b-instruct-q4_k_m.gguf";
    public static final String DOWNLOAD_URL =
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true";
    public static final long MIN_FILE_BYTES = 400_000_000L;
    public static final int ANSWER_MAX_TOKENS = 48;
    public static final int TEST_MAX_TOKENS = 48;

    private LocalModelConfig() {
    }

    public static File getModelFile(Context context) {
        File directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (directory == null) directory = context.getFilesDir();
        if (!directory.exists()) directory.mkdirs();
        return new File(directory, FILE_NAME);
    }

    /** Current default uses Qwen's ChatML prompt format. */
    public static String formatPrompt(String system, String user) {
        return "<|im_start|>system\n" + system + "\n<|im_end|>\n"
                + "<|im_start|>user\n" + user + "\n<|im_end|>\n"
                + "<|im_start|>assistant\n";
    }
}
