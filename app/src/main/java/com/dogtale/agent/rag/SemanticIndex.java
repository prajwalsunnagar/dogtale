package com.dogtale.agent.rag;

import android.content.Context;
import android.database.Cursor;

import com.dogtale.agent.storage.Event;
import com.dogtale.agent.storage.EventRepository;
import com.dogtale.agent.storage.LocalDatabase;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Indexes local events as vectors and retrieves them by cosine similarity. */
public final class SemanticIndex {
    private static final int EMBEDDING_SIZE = 384;
    private static final int MAX_INDEXED_EVENTS = 1000;
    // Exclude weakly related records instead of returning every stored event.
    private static final double MIN_SIMILARITY = 0.30;
    private static volatile MiniLmEmbedder sharedEmbedder;

    private final LocalDatabase database;
    private final EventRepository repository;
    private final Context appContext;

    public SemanticIndex(Context context, LocalDatabase database) {
        this.database = database;
        this.repository = new EventRepository(database);
        this.appContext = context.getApplicationContext();
        getEmbedder(this.appContext);
    }

    private static synchronized MiniLmEmbedder getEmbedder(Context context) {
        if (sharedEmbedder == null) {
            sharedEmbedder = new MiniLmEmbedder(context.getApplicationContext());
        }
        return sharedEmbedder;
    }

    /**
     * Builds missing vectors locally, then ranks events against the query vector.
     * No event text or embeddings are sent to a server.
     */
    public List<Event> retrieve(String query, Event.Type type, int limit) throws Exception {
        if (query == null || query.trim().isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }

        MiniLmEmbedder embedder = getEmbedder(appContext);
        embedder.initialize();

        List<Event> events = repository.getRecentEvents(MAX_INDEXED_EVENTS);
        Map<String, Event> eventsById = new HashMap<>();
        for (Event event : events) eventsById.put(event.getEventId(), event);

        Set<String> indexedIds = new HashSet<>();
        try (Cursor cursor = database.getEventEmbeddings()) {
            while (cursor != null && cursor.moveToNext()) {
                indexedIds.add(cursor.getString(0));
            }
        }

        // Batch new records so the first index does not invoke the model once per event.
        List<Event> pending = new ArrayList<>();
        for (Event event : events) {
            if (!indexedIds.contains(event.getEventId())) pending.add(event);
        }
        final int batchSize = 16;
        // Keep an individual question responsive. Remaining events are indexed
        // in small batches on later semantic searches instead of blocking one query.
        int end = Math.min(batchSize, pending.size());
        if (end > 0) {
            List<Event> batchEvents = pending.subList(0, end);
            List<String> batchText = new ArrayList<>();
            for (Event event : batchEvents) batchText.add(buildEventText(event));
            List<float[]> vectors = embedder.embedBatch(batchText);
            for (int i = 0; i < batchEvents.size(); i++) {
                database.saveEventEmbedding(
                        batchEvents.get(i).getEventId(), toBytes(vectors.get(i)));
            }
        }

        float[] queryVector = embedder.embed(query);
        List<ScoredEvent> ranked = new ArrayList<>();
        try (Cursor cursor = database.getEventEmbeddings()) {
            while (cursor != null && cursor.moveToNext()) {
                Event event = eventsById.get(cursor.getString(0));
                if (event == null || (type != null && event.getType() != type)) continue;

                float[] vector = fromBytes(cursor.getBlob(1));
                if (vector.length != EMBEDDING_SIZE) continue;
                ranked.add(new ScoredEvent(event, cosine(queryVector, vector)));
            }
        }

        ranked.sort(Comparator.comparingDouble(
                (ScoredEvent item) -> item.score).reversed());

        List<Event> results = new ArrayList<>();
        for (int i = 0; i < ranked.size() && i < limit; i++) {
            ScoredEvent candidate = ranked.get(i);
            if (candidate.score < MIN_SIMILARITY) break;
            results.add(candidate.event);
        }
        return results;
    }

    private static String buildEventText(Event event) {
        StringBuilder text = new StringBuilder();
        append(text, event.getType() == null ? "" : event.getType().getLabel());
        append(text, event.getTitle());
        append(text, event.getDetails());
        append(text, event.getSource());
        append(text, event.getContactIdentifier());
        String value = text.toString();
        return value.length() > 2000 ? value.substring(0, 2000) : value;
    }

    private static void append(StringBuilder target, String value) {
        if (value != null && !value.trim().isEmpty()) {
            if (target.length() > 0) target.append(". ");
            target.append(value.trim());
        }
    }

    private static byte[] toBytes(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * 4)
                .order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) buffer.putFloat(value);
        return buffer.array();
    }

    private static float[] fromBytes(byte[] bytes) {
        if (bytes == null || bytes.length % 4 != 0) return new float[0];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] values = new float[bytes.length / 4];
        for (int i = 0; i < values.length; i++) values[i] = buffer.getFloat();
        return values;
    }

    private static double cosine(float[] left, float[] right) {
        double score = 0.0;
        for (int i = 0; i < left.length; i++) score += left[i] * right[i];
        return score;
    }

    private static final class ScoredEvent {
        final Event event;
        final double score;

        ScoredEvent(Event event, double score) {
            this.event = event;
            this.score = score;
        }
    }
}
