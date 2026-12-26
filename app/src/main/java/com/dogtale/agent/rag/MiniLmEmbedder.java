package com.dogtale.agent.rag;

import android.content.Context;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fully on-device MiniLM sentence embeddings.
 * Model files are downloaded once, verified, and kept in app-private storage.
 */
public final class MiniLmEmbedder implements Closeable {
    private static final String MODEL_URL =
            "https://huggingface.co/Arhenniuss/all-MiniLM-L6-v2/resolve/main/onnx/model_quantized.onnx";
    private static final String VOCAB_URL =
            "https://huggingface.co/Arhenniuss/all-MiniLM-L6-v2/resolve/main/vocab.txt";
    private static final String MODEL_SHA256 =
            "afdb6f1a0e45b715d0bb9b11772f032c399babd23bfc31fed1c170afc848bdb1";
    private static final int MAX_TOKENS = 128;
    private static final int EMBEDDING_SIZE = 384;

    private final Context context;
    private OrtEnvironment environment;
    private OrtSession session;
    private WordPieceTokenizer tokenizer;

    public MiniLmEmbedder(Context context) {
        this.context = context.getApplicationContext();
    }

    public synchronized void initialize() throws Exception {
        if (session != null && tokenizer != null) return;

        File modelDirectory = new File(context.getFilesDir(), "models/minilm");
        if (!modelDirectory.exists() && !modelDirectory.mkdirs()) {
            throw new IllegalStateException("Could not create local model directory.");
        }

        File modelFile = new File(modelDirectory, "model_quantized.onnx");
        File vocabFile = new File(modelDirectory, "vocab.txt");

        if (!modelFile.isFile() || !MODEL_SHA256.equals(sha256(modelFile))) {
            if (modelFile.exists() && !modelFile.delete()) {
                throw new IllegalStateException("Could not replace invalid model file.");
            }
            download(MODEL_URL, modelFile);
            if (!MODEL_SHA256.equals(sha256(modelFile))) {
                modelFile.delete();
                throw new IllegalStateException("Downloaded embedding model failed SHA-256 verification.");
            }
        }

        if (!vocabFile.isFile() || vocabFile.length() < 100_000L) {
            if (vocabFile.exists()) vocabFile.delete();
            download(VOCAB_URL, vocabFile);
        }

        tokenizer = new WordPieceTokenizer(vocabFile);
        environment = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(2);
        options.setInterOpNumThreads(1);
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        try {
            session = environment.createSession(modelFile.getAbsolutePath(), options);
        } finally {
            options.close();
        }

        Set<String> inputNames = session.getInputNames();
        if (!inputNames.contains("input_ids") || !inputNames.contains("attention_mask")) {
            close();
            throw new IllegalStateException("Embedding model has an unexpected input signature: " + inputNames);
        }
    }

    public synchronized float[] embed(String text) throws Exception {
        initialize();
        int[] tokenIds = tokenizer.encode(text == null ? "" : text, MAX_TOKENS);
        long[] ids = new long[tokenIds.length];
        long[] mask = new long[tokenIds.length];
        long[] typeIds = new long[tokenIds.length];
        for (int i = 0; i < tokenIds.length; i++) {
            ids[i] = tokenIds[i];
            mask[i] = 1L;
        }

        long[] shape = new long[]{1L, tokenIds.length};
        Map<String, OnnxTensor> inputs = new HashMap<>();
        try {
            inputs.put("input_ids", OnnxTensor.createTensor(
                    environment, LongBuffer.wrap(ids), shape));
            inputs.put("attention_mask", OnnxTensor.createTensor(
                    environment, LongBuffer.wrap(mask), shape));
            if (session.getInputNames().contains("token_type_ids")) {
                inputs.put("token_type_ids", OnnxTensor.createTensor(
                        environment, LongBuffer.wrap(typeIds), shape));
            }

            try (OrtSession.Result result = session.run(inputs)) {
                Object output = result.get(0).getValue();
                float[] embedding;
                if (output instanceof float[][][]) {
                    float[][][] batches = (float[][][]) output;
                    embedding = meanPool(batches[0], tokenIds.length);
                } else if (output instanceof float[][]) {
                    float[][] batches = (float[][]) output;
                    embedding = batches[0].clone();
                } else {
                    throw new IllegalStateException(
                            "Unexpected embedding model output: " + output.getClass().getName());
                }
                if (embedding.length != EMBEDDING_SIZE) {
                    throw new IllegalStateException(
                            "Expected 384 embedding values, got " + embedding.length);
                }
                normalize(embedding);
                return embedding;
            }
        } finally {
            for (OnnxTensor tensor : inputs.values()) {
                tensor.close();
            }
        }
    }

    private static float[] meanPool(float[][] tokenVectors, int tokenCount) {
        float[] pooled = new float[EMBEDDING_SIZE];
        int count = Math.min(tokenCount, tokenVectors.length);
        for (int token = 0; token < count; token++) {
            float[] vector = tokenVectors[token];
            for (int dimension = 0; dimension < EMBEDDING_SIZE; dimension++) {
                pooled[dimension] += vector[dimension];
            }
        }
        if (count > 0) {
            for (int dimension = 0; dimension < EMBEDDING_SIZE; dimension++) {
                pooled[dimension] /= count;
            }
        }
        return pooled;
    }

    private static void normalize(float[] vector) {
        double squared = 0.0;
        for (float value : vector) squared += value * value;
        double norm = Math.sqrt(squared);
        if (norm == 0.0) return;
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
    }

    private static void download(String address, File destination) throws Exception {
        File temporary = new File(destination.getParentFile(), destination.getName() + ".part");
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(20_000);
            connection.setReadTimeout(60_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Dogtale-Android/1.0");
            connection.connect();

            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("Model download failed (HTTP " + status + ").");
            }

            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
                output.getFD().sync();
            }

            if (temporary.length() == 0L) {
                throw new IllegalStateException("Downloaded model file is empty.");
            }
            if (destination.exists() && !destination.delete()) {
                throw new IllegalStateException("Could not replace model file.");
            }
            if (!temporary.renameTo(destination)) {
                throw new IllegalStateException("Could not save downloaded model file.");
            }
        } finally {
            if (connection != null) connection.disconnect();
            if (temporary.exists()) temporary.delete();
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest()) {
            result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return result.toString();
    }

    @Override
    public synchronized void close() {
        if (session != null) {
            try { session.close(); } catch (Exception ignored) {}
            session = null;
        }
        tokenizer = null;
    }

    /** Small BERT uncased WordPiece tokenizer backed by the model's vocab.txt. */
    private static final class WordPieceTokenizer {
        private final Map<String, Integer> vocabulary = new HashMap<>();
        private final int unknownId;
        private final int clsId;
        private final int sepId;

        WordPieceTokenizer(File vocabularyFile) throws Exception {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(vocabularyFile), StandardCharsets.UTF_8))) {
                String line;
                int index = 0;
                while ((line = reader.readLine()) != null) {
                    vocabulary.put(line.trim(), index++);
                }
            }
            if (vocabulary.isEmpty() || !vocabulary.containsKey("[PAD]")) {
                throw new IllegalStateException("The downloaded tokenizer vocabulary is invalid.");
            }
            unknownId = requiredId("[UNK]");
            clsId = requiredId("[CLS]");
            sepId = requiredId("[SEP]");
        }

        int[] encode(String text, int maximumLength) {
            List<Integer> ids = new ArrayList<>();
            ids.add(clsId);
            String normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "")
                    .toLowerCase(Locale.ROOT);

            List<String> basicTokens = splitBasicTokens(normalized);
            for (String token : basicTokens) {
                for (String piece : wordPieces(token)) {
                    if (ids.size() >= maximumLength - 1) break;
                    Integer id = vocabulary.get(piece);
                    ids.add(id == null ? unknownId : id);
                }
                if (ids.size() >= maximumLength - 1) break;
            }
            ids.add(sepId);

            int[] result = new int[ids.size()];
            for (int i = 0; i < ids.size(); i++) result[i] = ids.get(i);
            return result;
        }

        private int requiredId(String token) {
            Integer id = vocabulary.get(token);
            if (id == null) throw new IllegalStateException("Tokenizer is missing " + token);
            return id;
        }

        private static List<String> splitBasicTokens(String text) {
            List<String> tokens = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            for (int offset = 0; offset < text.length();) {
                int codePoint = text.codePointAt(offset);
                offset += Character.charCount(codePoint);
                int type = Character.getType(codePoint);
                if (Character.isWhitespace(codePoint) || type == Character.CONTROL
                        || type == Character.FORMAT) {
                    flush(current, tokens);
                } else if (isPunctuation(codePoint)) {
                    flush(current, tokens);
                    tokens.add(new String(Character.toChars(codePoint)));
                } else {
                    current.appendCodePoint(codePoint);
                }
            }
            flush(current, tokens);
            return tokens;
        }

        private static boolean isPunctuation(int codePoint) {
            int type = Character.getType(codePoint);
            return type == Character.CONNECTOR_PUNCTUATION
                    || type == Character.DASH_PUNCTUATION
                    || type == Character.START_PUNCTUATION
                    || type == Character.END_PUNCTUATION
                    || type == Character.INITIAL_QUOTE_PUNCTUATION
                    || type == Character.FINAL_QUOTE_PUNCTUATION
                    || type == Character.OTHER_PUNCTUATION
                    || type == Character.MATH_SYMBOL
                    || type == Character.CURRENCY_SYMBOL;
        }

        private static void flush(StringBuilder current, List<String> tokens) {
            if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
            }
        }

        private List<String> wordPieces(String token) {
            List<String> pieces = new ArrayList<>();
            if (token.length() > 100) {
                pieces.add("[UNK]");
                return pieces;
            }

            int start = 0;
            while (start < token.length()) {
                int end = token.length();
                String match = null;
                while (start < end) {
                    String candidate = token.substring(start, end);
                    if (start > 0) candidate = "##" + candidate;
                    if (vocabulary.containsKey(candidate)) {
                        match = candidate;
                        break;
                    }
                    end--;
                }
                if (match == null) {
                    pieces.clear();
                    pieces.add("[UNK]");
                    return pieces;
                }
                pieces.add(match);
                start = end;
            }
            return pieces;
        }
    }
}
