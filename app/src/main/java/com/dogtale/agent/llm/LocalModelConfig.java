package com.dogtale.agent.llm;

import android.content.Context;
import android.os.Environment;

import java.io.File;

/**
 * Active on-device model profile.
 * The model and runtime can be changed here without changing Dogtale's RAG/data layers.
 */
public final class LocalModelConfig {
    public static final String DISPLAY_NAME = "Qwen3.5 4B Instruct (Q4_K_M)";
    public static final String FILE_NAME = "qwen3.5-4b-q4_k_m.gguf";
    public static final String DOWNLOAD_URL =
            "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf?download=true";
    // Q4_K_M is approximately 2.74 GB; reject incomplete downloads.
    public static final long MIN_FILE_BYTES = 2_500_000_000L;
    public static final int ANSWER_MAX_TOKENS = 192;
    public static final int TEST_MAX_TOKENS = 96;

    private LocalModelConfig() {
    }

    public static File getModelFile(Context context) {
        File directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (directory == null) directory = context.getFilesDir();
        if (!directory.exists()) directory.mkdirs();
        return new File(directory, FILE_NAME);
    }

    /** Qwen-family ChatML prompt; native generation currently uses the model's default thinking behavior. */
    public static String formatPrompt(String system, String user) {
        return "<|im_start|>system\n" + system + "\n<|im_end|>\n"
                + "<|im_start|>user\n" + user + "\n<|im_end|>\n"
                + "<|im_start|>assistant\n";
    }
}
